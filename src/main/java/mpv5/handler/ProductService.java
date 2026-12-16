/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.handler;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseSearch;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryCriteria;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.ProductGroup;
import mpv5.db.objects.ProductPrice;
import mpv5.db.objects.ProductsToSuppliers;
import mpv5.db.objects.Tax;
import mpv5.globals.Headers;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.panels.DataPanel;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.models.MPTableModel;

/**
 * The non-visual logic of a product view: prices, suppliers, staggered
 * prices, files and the documents the product was used in.
 * <p>
 * Contains no Swing code, so every product view (classic or modern) can use
 * it and it can be tested without a GUI.
 */
public final class ProductService {

    private ProductService() {
    }

    // <editor-fold defaultstate="collapsed" desc="Prices">
    /**
     * @param cost purchase price (net)
     * @param markupPercent e.g. 25 for +25%
     * @return the sale price (net): cost + markup
     */
    public static BigDecimal salePrice(BigDecimal cost, BigDecimal markupPercent) {
        BigDecimal c = cost == null ? BigDecimal.ZERO : cost;
        BigDecimal m = markupPercent == null ? BigDecimal.ZERO : markupPercent;
        return c.multiply(BigDecimal.ONE.add(m.divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP)));
    }

    /**
     * @param cost purchase price (net)
     * @param sale sale price (net)
     * @return the markup in percent, null if there is no cost
     */
    public static BigDecimal markup(BigDecimal cost, BigDecimal sale) {
        if (cost == null || sale == null || cost.signum() == 0) {
            return null;
        }
        return sale.subtract(cost).multiply(BigDecimal.valueOf(100)).divide(cost, 2, RoundingMode.HALF_UP);
    }

    /**
     * @param net
     * @param taxid
     * @return the gross price with the tax rate of the given tax
     */
    public static BigDecimal gross(BigDecimal net, int taxid) {
        return gross(net, Tax.getCalculationValue(taxid));
    }

    /**
     * @param net
     * @param calculationValue the factor of the tax, e.g. 1.19
     * @return net * factor
     */
    public static BigDecimal gross(BigDecimal net, BigDecimal calculationValue) {
        BigDecimal n = net == null ? BigDecimal.ZERO : net;
        return calculationValue == null ? n : n.multiply(calculationValue);
    }

    /**
     * @param gross
     * @param calculationValue the factor of the tax, e.g. 1.19
     * @return gross / factor with 4 decimals (so the gross price comes back
     * exactly, e.g. 9,99 / 1,19 = 8,3950 -&gt; 9,99)
     */
    public static BigDecimal net(BigDecimal gross, BigDecimal calculationValue) {
        BigDecimal g = gross == null ? BigDecimal.ZERO : gross;
        if (calculationValue == null || calculationValue.signum() == 0) {
            return g.setScale(4, RoundingMode.HALF_UP);
        }
        return g.divide(calculationValue, 4, RoundingMode.HALF_UP);
    }

    /**
     * Rounding of the gross (shelf) price: none, to whole euros or to the
     * given cents (x,99 / x,95 / x,90)
     */
    public static final String[] PRICE_ROUNDINGS = {"", "1.00", "0.99", "0.95", "0.90"};

    /**
     * @param gross
     * @param rounding one of {@link #PRICE_ROUNDINGS}
     * @return the nearest price with the rounding (a tie goes up), the price
     * itself if not rounded or not positive
     */
    public static BigDecimal roundPrice(BigDecimal gross, String rounding) {
        if (gross == null || rounding == null || rounding.isEmpty() || gross.signum() <= 0) {
            return gross;
        }
        if ("1.00".equals(rounding)) {
            BigDecimal r = gross.setScale(0, RoundingMode.HALF_UP);
            return (r.signum() > 0 ? r : BigDecimal.ONE).setScale(2);
        }
        BigDecimal ending = new BigDecimal(rounding);
        BigDecimal up = gross.subtract(ending).setScale(0, RoundingMode.CEILING).add(ending);
        BigDecimal down = up.subtract(BigDecimal.ONE);
        if (down.signum() > 0 && gross.subtract(down).compareTo(up.subtract(gross)) < 0) {
            return down;
        }
        return up;
    }
    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Staggered prices">
    /**
     * A staggered price: the price from a minimum quantity on
     */
    public static final class Tier {

        public final BigDecimal minimum;
        public final BigDecimal price;

        public Tier(BigDecimal minimum, BigDecimal price) {
            this.minimum = minimum == null ? BigDecimal.ZERO : minimum;
            this.price = price == null ? BigDecimal.ZERO : price;
        }
    }

    /**
     * @param product
     * @return the staggered prices of the product
     */
    public static List<Tier> loadTiers(Product product) {
        List<Tier> tiers = new ArrayList<Tier>();
        if (product == null || !product.isExisting()) {
            return tiers;
        }
        for (ProductPrice p : product.findProductPrices()) {
            tiers.add(new Tier(p.getMincountvalue(), p.getExternalnetvalue()));
        }
        return tiers;
    }

    /**
     * Stores the staggered prices of a saved product: existing ones are
     * updated, new ones created, missing ones deleted. Tiers with minimum 0
     * are ignored.
     *
     * @param product
     * @param tiers
     */
    public static void saveTiers(Product product, List<Tier> tiers) {
        if (product == null || !product.isExisting()) {
            return;
        }
        try {
            Map<BigDecimal, ProductPrice> existing = new HashMap<BigDecimal, ProductPrice>();
            for (ProductPrice p : product.findProductPrices()) {
                existing.put(p.getMincountvalue(), p);
            }
            for (Tier t : tiers) {
                if (t.minimum.intValue() == 0) {
                    continue;
                }
                ProductPrice p = existing.remove(t.minimum);
                if (p == null) {
                    //the map is keyed by BigDecimal: 5 and 5.0 are different keys
                    for (BigDecimal k : new ArrayList<BigDecimal>(existing.keySet())) {
                        if (k.compareTo(t.minimum) == 0) {
                            p = existing.remove(k);
                            break;
                        }
                    }
                }
                if (p != null) {
                    p.setExternalnetvalue(t.price);
                    p.save(true);
                } else {
                    ProductPrice n = new ProductPrice();
                    n.setProduct(product);
                    n.setMincountvalue(t.minimum);
                    n.setExternalnetvalue(t.price);
                    n.setInternalnetvalue(t.price);
                    n.save(true);
                }
            }
            for (ProductPrice p : existing.values()) {
                p.delete();
            }
        } catch (Exception e) {
            Log.Debug(ProductService.class, e);
        }
    }

    /**
     * Deletes all staggered prices of the product
     *
     * @param product
     */
    public static void deleteTiers(Product product) {
        if (product == null || !product.isExisting()) {
            return;
        }
        for (ProductPrice p : product.findProductPrices()) {
            p.delete();
        }
    }
    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Suppliers, groups">
    /**
     * @param id
     * @return the contact, null if not found or id &lt;= 0
     */
    public static Contact getContact(int id) {
        if (id <= 0) {
            return null;
        }
        try {
            return (Contact) DatabaseObject.getObject(Context.getContact(), id);
        } catch (NodataFoundException e) {
            return null;
        }
    }

    /**
     * @param product
     * @return the further suppliers (not the default supplier, which is
     * stored in the product)
     */
    public static List<Contact> loadFurtherSuppliers(Product product) {
        List<Contact> list = new ArrayList<Contact>();
        if (product == null || !product.isExisting()) {
            return list;
        }
        try {
            for (ProductsToSuppliers p : DatabaseObject.getReferencedObjects(product, Context.getProductsToSuppliers(), new ProductsToSuppliers())) {
                Contact c = getContact(p.__getContactsids());
                if (c != null) {
                    list.add(c);
                }
            }
        } catch (NodataFoundException e) {
            Log.Debug(ProductService.class, e.getMessage());
        }
        return list;
    }

    /**
     * Replaces the further suppliers of a saved product
     *
     * @param product
     * @param suppliers without the default supplier
     */
    public static void saveFurtherSuppliers(Product product, List<Contact> suppliers) {
        if (product == null || !product.isExisting()) {
            return;
        }
        QueryHandler.instanceOf().clone(Context.getProductsToSuppliers()).delete(new QueryCriteria("productsids", product.__getIDS()));
        for (Contact c : suppliers) {
            if (c != null && c.__getIDS() != product.__getSuppliersids()) {
                ProductsToSuppliers p = new ProductsToSuppliers();
                p.setProductsids(product.__getIDS());
                p.setContactsids(c.__getIDS());
                p.save(true);
            }
        }
    }

    /**
     * Property: the datasheet of a product (web address or file)
     */
    public static final String DATASHEET = "product.datasheet";
    /**
     * Property: HS / Combined Nomenclature (CN) customs tariff code (BT-158, 6-11 digits)
     */
    public static final String HS_CODE = "hscode";
    /**
     * Property: country of origin of the product (BT-159, ISO 3166 alpha-2 code)
     */
    public static final String ORIGIN_COUNTRY = "origincountry";
    /**
     * Property: net weight per unit in kg (e.g. "1.25")
     */
    public static final String NET_WEIGHT = "netweight";
    /**
     * Property per supplier: link to the product at the supplier
     */
    public static final String SUPPLIER_URL = "url";
    /**
     * Property per supplier: purchase price at the supplier
     */
    public static final String SUPPLIER_PRICE = "price";

    /**
     * Normalize an HS / CN customs tariff code (removes spaces and dots).
     *
     * @param hsCode
     * @return digits only, or trimmed string
     */
    public static String normalizeHsCode(String hsCode) {
        if (hsCode == null) {
            return "";
        }
        return hsCode.replaceAll("[\\s.\\-]", "").trim();
    }

    /**
     * Check whether an HS / Combined Nomenclature (CN) / TARIC code is well
     * formed (4 to 11 digits, typically 6-digit HS or 8-digit CN).
     *
     * @param hsCode
     * @return
     */
    public static boolean isValidHsCode(String hsCode) {
        String norm = normalizeHsCode(hsCode);
        return norm.matches("[0-9]{4,11}");
    }

    /**
     * Check whether a country of origin value is a valid country (2-letter ISO
     * 3166 alpha-2 code or country name convertible by
     * {@link mpv5.utils.export.ZugpferdFile#toCountryCode(String)}).
     *
     * @param country
     * @return
     */
    public static boolean isValidOriginCountry(String country) {
        if (country == null || country.trim().isEmpty()) {
            return false;
        }
        return !mpv5.utils.export.ZugpferdFile.toCountryCode(country).isEmpty();
    }

    /**
     * Parse a weight in kg (accepts dot or comma decimal separator).
     *
     * @param weight
     * @return the non-negative weight, or {@code null} if empty or invalid
     */
    public static BigDecimal parseWeightKg(String weight) {
        if (weight == null || weight.trim().isEmpty()) {
            return null;
        }
        String cleaned = weight.trim().replaceAll("(?i)\\s*kg$", "").trim().replace(',', '.');
        try {
            BigDecimal bd = new BigDecimal(cleaned);
            return bd.signum() < 0 ? null : bd;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * @param weight
     * @return true if {@code weight} is a valid non-negative weight in kg
     */
    public static boolean isValidWeightKg(String weight) {
        return parseWeightKg(weight) != null;
    }

    /**
     * Check whether an EAN / GTIN / UPC barcode is valid (8, 12, 13, or 14
     * digits with a valid GS1 Modulo-10 check digit; spaces and hyphens are
     * ignored).
     *
     * @param ean
     * @return true if valid
     */
    public static boolean isValidEan(String ean) {
        if (ean == null) {
            return false;
        }
        String digits = ean.replaceAll("[\\s\\-]", "").trim();
        int len = digits.length();
        if (len != 8 && len != 12 && len != 13 && len != 14) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            char ch = digits.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        int sum = 0;
        for (int i = len - 2, pos = 0; i >= 0; i--, pos++) {
            int d = digits.charAt(i) - '0';
            sum += d * (pos % 2 == 0 ? 3 : 1);
        }
        int expected = (10 - (sum % 10)) % 10;
        return (digits.charAt(len - 1) - '0') == expected;
    }

    /**
     * Check whether a product web URL is syntactically valid (accepts
     * {@code http://}, {@code https://}, {@code ftp://}, or a bare domain such
     * as {@code www.example.com/item}).
     *
     * @param url
     * @return true if valid
     */
    public static boolean isValidUrl(String url) {
        if (url == null) {
            return false;
        }
        String s = url.trim();
        if (s.isEmpty() || s.matches(".*\\s.*")) {
            return false;
        }
        String candidate;
        int schemeIdx = s.indexOf("://");
        if (schemeIdx >= 0) {
            String scheme = s.substring(0, schemeIdx).toLowerCase(java.util.Locale.ROOT);
            if (!("http".equals(scheme) || "https".equals(scheme) || "ftp".equals(scheme))) {
                return false;
            }
            candidate = s;
        } else {
            int colon = s.indexOf(':');
            int slash = s.indexOf('/');
            if (colon >= 0 && (slash < 0 || colon < slash)) {
                // Only allow host:port, reject unknown schemes like "htp:foo"
                String after = slash < 0 ? s.substring(colon + 1) : s.substring(colon + 1, slash);
                if (!after.matches("[0-9]{1,5}")) {
                    return false;
                }
            }
            candidate = "https://" + s;
        }
        try {
            java.net.URI uri = new java.net.URI(candidate);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return false;
            }
            if ("localhost".equalsIgnoreCase(host)) {
                return true;
            }
            if (!host.contains(".") || host.startsWith(".") || host.endsWith(".") || host.contains("..")) {
                return false;
            }
            String tld = host.substring(host.lastIndexOf('.') + 1);
            return tld.matches("[A-Za-z]{2,}") || host.matches("([0-9]{1,3}\\.){3}[0-9]{1,3}");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * One entry in the nullable country-of-origin dropdown (first entry is
     * empty / {@code "–"}).
     */
    public static final class OriginCountryOption {

        public final String code;
        public final String label;

        public OriginCountryOption(String code, String label) {
            this.code = code == null ? "" : code;
            this.label = label == null ? "" : label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * @param currentValue optional currently stored origin country; if
     * non-empty and not resolvable to an ISO alpha-2 code, appended so it is
     * not lost
     * @return selectable origin countries with a leading empty ({@code "–"}) option
     */
    public static List<OriginCountryOption> originCountryOptions(String currentValue) {
        List<OriginCountryOption> countries = new ArrayList<OriginCountryOption>();
        java.util.Locale displayLocale = java.util.Locale.getDefault();
        for (String iso : java.util.Locale.getISOCountries()) {
            String name = new java.util.Locale("", iso).getDisplayCountry(displayLocale);
            if (name == null || name.trim().isEmpty()) {
                name = iso;
            }
            countries.add(new OriginCountryOption(iso, name + " (" + iso + ")"));
        }
        java.text.Collator collator = java.text.Collator.getInstance(displayLocale);
        countries.sort((a, b) -> collator.compare(a.label, b.label));

        List<OriginCountryOption> list = new ArrayList<OriginCountryOption>(countries.size() + 2);
        list.add(new OriginCountryOption("", "\u2013"));
        list.addAll(countries);

        String raw = currentValue == null ? "" : currentValue.trim();
        if (!raw.isEmpty()) {
            String iso = mpv5.utils.export.ZugpferdFile.toCountryCode(raw);
            if (iso.isEmpty()) {
                list.add(new OriginCountryOption(raw, raw));
            }
        }
        return list;
    }

    /**
     * @param options from {@link #originCountryOptions(String)}
     * @param stored stored ISO alpha-2 code or country name
     * @return the matching option, or the first (empty) option if none matches
     */
    public static OriginCountryOption originCountryOption(List<OriginCountryOption> options, String stored) {
        if (options == null || options.isEmpty()) {
            return new OriginCountryOption("", "\u2013");
        }
        String raw = stored == null ? "" : stored.trim();
        if (raw.isEmpty()) {
            return options.get(0);
        }
        String iso = mpv5.utils.export.ZugpferdFile.toCountryCode(raw);
        for (OriginCountryOption o : options) {
            if ((!iso.isEmpty() && o.code.equalsIgnoreCase(iso)) || o.code.equalsIgnoreCase(raw)) {
                return o;
            }
        }
        return options.get(0);
    }

    /**
     * @param product
     * @param key
     * @return the stored value (product property), "" if none
     */
    public static String value(Product product, String key) {
        if (product == null || !product.isExisting()) {
            return "";
        }
        try {
            Object v = mpv5.db.objects.ValueProperty.getProperty(product, key).getValue();
            return v == null ? "" : String.valueOf(v);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Stores a value as product property, removes it if empty
     *
     * @param product
     * @param key
     * @param value
     */
    public static void setValue(Product product, String key, String value) {
        if (product == null || !product.isExisting()) {
            return;
        }
        if (value == null || value.trim().isEmpty()) {
            if (mpv5.db.objects.ValueProperty.hasProperty(product, key)) {
                mpv5.db.objects.ValueProperty.deleteProperty(product, key);
            }
        } else if (!value.trim().equals(value(product, key))) {
            mpv5.db.objects.ValueProperty.addOrUpdateProperty(key, value.trim(), product);
        }
    }

    private static String supplierKey(Contact supplier, String what) {
        return "supplier." + supplier.__getIDS() + "." + what;
    }

    /**
     * @param product
     * @param supplier
     * @param what {@link #SUPPLIER_URL} or {@link #SUPPLIER_PRICE}
     * @return the link or price of the product at the supplier, "" if none
     */
    public static String supplierValue(Product product, Contact supplier, String what) {
        return supplier == null ? "" : value(product, supplierKey(supplier, what));
    }

    /**
     * @param product
     * @param supplier
     * @param what {@link #SUPPLIER_URL} or {@link #SUPPLIER_PRICE}
     * @param value empty removes it
     */
    public static void setSupplierValue(Product product, Contact supplier, String what, String value) {
        if (supplier != null) {
            setValue(product, supplierKey(supplier, what), value);
        }
    }

    /**
     * @return all tax rates: id, name
     */
    public static Object[][] loadTaxes() {
        try {
            Object[][] data = new DatabaseSearch(Context.getTaxes(), 200).getValuesFor("ids, cname", "cname", "", true);
            return data == null ? new Object[0][] : data;
        } catch (Exception e) {
            Log.Debug(ProductService.class, e);
            return new Object[0][];
        }
    }

    /**
     * @param id
     * @return the product group, null if not found
     */
    public static ProductGroup getProductGroup(int id) {
        try {
            return (ProductGroup) DatabaseObject.getObject(Context.getProductGroup(), id);
        } catch (NodataFoundException e) {
            Log.Debug(ProductService.class, e.getMessage());
            return null;
        }
    }
    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Files">
    /**
     * @param product
     * @return the files: column 0 the file name in the database, then
     * {@link Headers#FILE_REFERENCES}
     */
    public static MPTableModel loadFiles(Product product) {
        Context c = Context.getFilesToProducts();
        c.addReference(Context.getFiles().getDbIdentity(), "cname", "filename");
        Object[][] data = new DatabaseSearch(c).getValuesFor(Context.DETAILS_FILES_TO_PRODUCTS, "productsids", product.__getIDS());
        return new MPTableModel(data, Headers.FILE_REFERENCES.getValue());
    }

    /**
     * @param product must be saved
     * @param file
     * @param description
     * @param viewToBeNotified may be null
     * @return true if stored
     */
    public static boolean addFile(Product product, File file, String description, DataPanel viewToBeNotified) {
        if (product == null || !product.isExisting() || file == null) {
            return false;
        }
        QueryHandler q = viewToBeNotified == null
                ? QueryHandler.instanceOf().clone(Context.getFiles())
                : QueryHandler.instanceOf().clone(Context.getFiles(), viewToBeNotified);
        return q.insertFile(file, product, QueryCriteria.getSaveStringFor(description == null ? "" : description));
    }

    /**
     * @param filename the file name in the database
     */
    public static void deleteFile(String filename) {
        try {
            DatabaseObject.getObject(Context.getFilesToProducts(), "filename", filename).delete();
        } catch (Exception e) {
            Log.Debug(ProductService.class, e.getMessage());
        }
    }

    /**
     * @param filename the file name in the database
     * @param target where to copy it
     * @return the copy or null
     */
    public static File retrieveFile(String filename, File target) {
        return QueryHandler.instanceOf().clone(Context.getFiles()).retrieveFile(filename, target);
    }

    /**
     * @param filename the file name in the database, e.g. the default image
     * @return a temporary copy, null if there is none
     */
    public static File retrieveImage(String filename) {
        if (filename == null || filename.isEmpty()) {
            return null;
        }
        return retrieveFile(filename, FileDirectoryHandler.getTempFile("image"));
    }
    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Documents with the product">
    /**
     * Documents in which a product can be used
     */
    public enum Usage {

        OFFERS(Item.TYPE_OFFER), ORDERS(Item.TYPE_ORDER), INVOICES(Item.TYPE_INVOICE), CREDITS(Item.TYPE_CREDIT);
        private final int itemType;

        Usage(int itemType) {
            this.itemType = itemType;
        }

        /**
         * @return Item.TYPE_*
         */
        public int getItemType() {
            return itemType;
        }
    }

    /**
     * Columns of quantity and net value in {@link #loadUsage(Product, Usage)}
     */
    public static final int USAGE_QUANTITY = 4;
    public static final int USAGE_NET = 5;

    /**
     * The positions with this product in offers, orders, invoices or credit
     * notes, newest first. Columns: item id (hidden), number, date, contact,
     * quantity, net value of the position, details (the text of the
     * position).
     *
     * @param product
     * @param usage
     * @return the model, empty for unsaved products
     */
    public static MPTableModel loadUsage(Product product, Usage usage) {
        List<Object[]> rows = new ArrayList<Object[]>();
        if (product != null && product.isExisting()) {
            try {
                Object[][] data = QueryHandler.instanceOf().clone(Context.getSubItem()).freeSelectQuery(
                        "SELECT items.ids, items.cnumber, items.dateadded, contacts.cname, contacts.company,"
                        + " subitems.quantityvalue, subitems.measure, subitems.totalnetvalue, subitems.description, subitems.cname,"
                        + " subitems.externalvalue, subitems.discount"
                        + " FROM subitems INNER JOIN items ON subitems.itemsids = items.ids"
                        + " LEFT OUTER JOIN contacts ON items.contactsids = contacts.ids"
                        + " WHERE subitems.originalproductsids = " + product.__getIDS()
                        + " AND items.inttype = " + usage.getItemType()
                        + " AND items.invisible = 0 AND subitems.invisible = 0"
                        + " ORDER BY items.dateadded DESC, items.ids DESC",
                        mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
                for (Object[] d : data == null ? new Object[0][] : data) {
                    rows.add(usageRow(d));
                }
            } catch (Exception e) {
                Log.Debug(ProductService.class, e);
            }
        }
        MPTableModel m = new MPTableModel(rows.toArray(new Object[0][]), new String[]{
            "Internal ID", Headers.ITEM_DEFAULT.getValue()[1], Headers.ITEM_DEFAULT.getValue()[2],
            Messages.PRODUCT_USAGE_CONTACT.toString(), Messages.PRODUCT_USAGE_QUANTITY.toString(),
            Messages.PRODUCT_USAGE_NET.toString(), Messages.CONTACT_DETAILS.toString()});
        m.setTypes(new Class[]{Integer.class, Object.class, Date.class, String.class, BigDecimal.class, BigDecimal.class, String.class});
        return m;
    }

    /**
     * @param d ids, cnumber, date, contact name, company, quantity, measure,
     * net, description, name[, price, discount %]
     * @return the table row; with price and discount the net value is that
     * after discount (as on the document)
     */
    static Object[] usageRow(Object[] d) {
        String name = ContactService.plain(d[3]);
        String company = ContactService.plain(d[4]);
        String contact = company.isEmpty() || company.equals(name) ? name
                : name.isEmpty() ? company : company + " (" + name + ")";
        String text = ContactService.plain(d[8]);
        if (text.isEmpty()) {
            text = ContactService.plain(d[9]);
        }
        BigDecimal quantity = toDecimal(d[5]);
        BigDecimal net = toDecimal(d[7]);
        if (d.length > 11 && d[10] != null) {
            net = mpv5.utils.numberformat.InvoiceMath.lineNet(quantity, toDecimal(d[10]), toDecimal(d[11]));
        }
        return new Object[]{toInt(d[0]), d[1], d[2], contact, quantity, net, text};
    }

    private static Integer toInt(Object o) {
        try {
            return Integer.valueOf(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal toDecimal(Object o) {
        try {
            //the decimal as stored/shown (0.1), never the binary double
            return new BigDecimal(String.valueOf(o).trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    /**
     * @param model from {@link #loadUsage(Product, Usage)}
     * @return {number of documents, total quantity, total net value}
     */
    public static BigDecimal[] usageTotals(javax.swing.table.TableModel model) {
        java.util.Set<Object> documents = new java.util.HashSet<Object>();
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        for (int i = 0; i < model.getRowCount(); i++) {
            documents.add(model.getValueAt(i, 0));
            quantity = quantity.add(toDecimal(model.getValueAt(i, USAGE_QUANTITY)));
            net = net.add(toDecimal(model.getValueAt(i, USAGE_NET)));
        }
        return new BigDecimal[]{BigDecimal.valueOf(documents.size()), quantity, net};
    }
    // </editor-fold>
}
