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
package org.openyabs.pricelist;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.NodataFoundException;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.ProductGroup;
import mpv5.db.objects.ProductPrice;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.Tax;
import mpv5.globals.Constants;
import mpv5.logging.Log;
import org.openyabs.pricelist.PriceListStore.Sent;
import org.openyabs.pricelist.PriceRules.Article;
import org.openyabs.pricelist.PriceRules.Entry;
import org.openyabs.pricelist.PriceRules.PriceList;
import org.openyabs.pricelist.PriceRules.Resolver;

/**
 * What can be done with price lists: find the price of a customer, build the
 * lines of the document, publish, renew, record the shipping.
 */
final class PriceListService {

    private PriceListService() {
    }

    /**
     * All products and product groups
     */
    static final class Catalog {

        final List<Article> articles = new ArrayList<Article>();
        final Map<Integer, Article> byId = new HashMap<Integer, Article>();
        final Map<Integer, String> groups = new LinkedHashMap<Integer, String>();
        final Map<Integer, Integer> parents = new HashMap<Integer, Integer>();

        void add(Article a) {
            articles.add(a);
            byId.put(a.id, a);
        }
    }

    static Catalog catalog() {
        Catalog c = new Catalog();
        loadGroups(c);
        try {
            for (DatabaseObject o : DatabaseObject.getObjects(Context.getProduct())) {
                Article a = article((Product) o, false);
                a.group = c.groups.getOrDefault(a.groupId, "");
                c.add(a);
            }
        } catch (NodataFoundException e) {
            Log.Debug(PriceListService.class, e.getMessage());
        }
        //all staggered prices at once instead of one query per product
        try (Statement st = PriceListStore.connection().createStatement();
                ResultSet rs = st.executeQuery("SELECT productsids, mincountvalue, externalnetvalue FROM "
                        + Context.getProductPrice().getDbIdentity() + " WHERE invisible = 0 ORDER BY mincountvalue")) {
            while (rs.next()) {
                Article a = c.byId.get(rs.getInt(1));
                BigDecimal min = rs.getBigDecimal(2);
                BigDecimal price = rs.getBigDecimal(3);
                if (a != null && min != null && price != null) {
                    a.tiers.add(new BigDecimal[]{PriceListStore.plain(min), PriceListStore.plain(price)});
                }
            }
        } catch (SQLException e) {
            Log.Debug(PriceListService.class, e);
        }
        c.articles.sort((a, b) -> {
            int g = a.group.compareToIgnoreCase(b.group);
            return g != 0 ? g : a.number.equals(b.number) ? a.name.compareToIgnoreCase(b.name) : a.number.compareToIgnoreCase(b.number);
        });
        return c;
    }

    private static void loadGroups(Catalog c) {
        try {
            List<ProductGroup> l = new ArrayList<ProductGroup>();
            for (DatabaseObject o : DatabaseObject.getObjects(Context.getProductGroup())) {
                l.add((ProductGroup) o);
            }
            l.sort((a, b) -> String.valueOf(a.__getCname()).compareToIgnoreCase(String.valueOf(b.__getCname())));
            for (ProductGroup g : l) {
                c.groups.put(g.__getIDS(), nn(g.__getCname()));
                c.parents.put(g.__getIDS(), g.__getProductgroupsids());
            }
        } catch (NodataFoundException e) {
            Log.Debug(PriceListService.class, e.getMessage());
        }
    }

    static Article article(Product p, boolean withTiers) {
        Article a = new Article();
        a.id = p.__getIDS();
        a.groupId = p.__getProductgroupsids();
        a.number = nn(p.__getCnumber());
        a.name = nn(p.__getCname());
        a.unit = nn(p.__getMeasure());
        a.net = nn(p.__getExternalnetvalue());
        a.cost = nn(p.__getInternalnetvalue());
        try {
            a.tax = nn(Tax.getTaxValue(p.__getTaxids()));
        } catch (Exception e) {
            Log.Debug(PriceListService.class, e);
        }
        if (withTiers) {
            for (ProductPrice t : p.findProductPrices()) {
                a.tiers.add(new BigDecimal[]{t.getMincountvalue(), t.getExternalnetvalue()});
            }
        }
        return a;
    }

    // ------------------------------------------------------------- the price of a customer
    /**
     * For the positions of documents, see {@link mpv5.plugin.api.PriceProvider}
     */
    static Map<BigDecimal, BigDecimal> pricesFor(Product product, int contactId, Date date) {
        if (product == null || product.__getIDS() <= 0 || !PriceListStore.hasDatabase()) {
            return null;
        }
        try {
            Connection c = PriceListStore.connection();
            LocalDate day = local(date);
            List<PriceList> lists = valid(PriceListStore.ofCustomer(c, contactId), day);
            if (lists.isEmpty()) {
                return null;
            }
            Map<Integer, Map<Integer, List<Entry>>> entries = new HashMap<Integer, Map<Integer, List<Entry>>>();
            boolean groups = false;
            for (PriceList l : lists) {
                entries.put(l.id, PriceListStore.entries(c, l.id, product.__getIDS()));
                groups |= !l.groups.isEmpty();
            }
            Catalog parents = new Catalog();
            if (groups) {
                loadGroups(parents);
            }
            return new Resolver(lists, entries, parents.parents).prices(article(product, true));
        } catch (SQLException e) {
            Log.Debug(PriceListService.class, e);
            return null;
        }
    }

    /**
     * @return the released lists valid on that day, in the same order
     */
    static List<PriceList> valid(List<PriceList> lists, LocalDate day) {
        List<PriceList> l = new ArrayList<PriceList>();
        for (PriceList p : lists) {
            if (p.isActive() && p.isValid(day)) {
                l.add(p);
            }
        }
        return l;
    }

    static LocalDate local(Date d) {
        return d == null ? LocalDate.now() : new Date(d.getTime()).toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }

    static Date date(LocalDate d) {
        return d == null ? null : Date.from(d.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    // ------------------------------------------------------------- price lists of one product
    /**
     * A non-archived price list that defines a price or discount for one product
     */
    static final class ProductOffer {

        final PriceList list;
        final PriceRules.Source source;
        final NavigableMap<BigDecimal, BigDecimal> prices;
        final int customers;

        ProductOffer(PriceList list, PriceRules.Source source, NavigableMap<BigDecimal, BigDecimal> prices, int customers) {
            this.list = list;
            this.source = source;
            this.prices = prices;
            this.customers = customers;
        }
    }

    /**
     * Finds all non-archived price lists that apply to the given product,
     * active lists first.
     */
    static List<ProductOffer> listsForProduct(Connection c, Product product) throws SQLException {
        List<PriceList> all = PriceListStore.all(c);
        boolean needGroups = false;
        for (PriceList l : all) {
            if (!PriceRules.ARCHIVED.equals(l.status) && !l.groups.isEmpty()) {
                needGroups = true;
                break;
            }
        }
        Catalog groups = new Catalog();
        if (needGroups) {
            loadGroups(groups);
        }
        return listsForProduct(c, all, article(product, true), groups.parents);
    }

    /**
     * Pure DB/rule variant for tests and callers that already have the article
     * and group parent map.
     */
    static List<ProductOffer> listsForProduct(Connection c, List<PriceList> all, Article article,
            Map<Integer, Integer> parents) throws SQLException {
        Map<Integer, int[]> counts = PriceListStore.counts(c);
        List<ProductOffer> result = new ArrayList<ProductOffer>();
        for (PriceList l : all) {
            if (PriceRules.ARCHIVED.equals(l.status)) {
                continue;
            }
            List<Entry> own = PriceListStore.entries(c, l.id, article.id).getOrDefault(article.id, java.util.Collections.<Entry>emptyList());
            NavigableMap<BigDecimal, BigDecimal> p = PriceRules.prices(l, own, article, parents);
            if (!p.isEmpty()) {
                PriceRules.Source s = PriceRules.source(l, own, article, parents);
                int[] n = counts.getOrDefault(l.id, new int[3]);
                result.add(new ProductOffer(l, s, p, n[1]));
            }
        }
        LocalDate today = LocalDate.now();
        result.sort((a, b) -> {
            int rankA = a.list.isActive() && a.list.isValid(today) ? 0 : a.list.isActive() ? 1 : 2;
            int rankB = b.list.isActive() && b.list.isValid(today) ? 0 : b.list.isActive() ? 1 : 2;
            if (rankA != rankB) {
                return Integer.compare(rankA, rankB);
            }
            return a.list.name.compareToIgnoreCase(b.list.name);
        });
        return result;
    }

    // ------------------------------------------------------------- the lines of the document
    static final class Line {

        final Article article;
        final NavigableMap<BigDecimal, BigDecimal> prices;

        Line(Article article, NavigableMap<BigDecimal, BigDecimal> prices) {
            this.article = article;
            this.prices = prices;
        }
    }

    /**
     * The products of the list with the prices the customer really pays: if
     * another list of the customer has priority for a product, its price is
     * shown, so the document never differs from the invoice.
     *
     * @param contactId 0: the list itself, without customer
     */
    static List<Line> lines(Connection c, PriceList list, int contactId, Catalog catalog) throws SQLException {
        return lines(c, list, contactId, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
    }

    /**
     * @param cache list id to its entries, for several customers in a row
     */
    static List<Line> lines(Connection c, PriceList list, int contactId, Catalog catalog,
            Map<Integer, Map<Integer, List<Entry>>> cache) throws SQLException {
        LocalDate day = list.validFrom != null && list.validFrom.isAfter(LocalDate.now()) ? list.validFrom : LocalDate.now();
        List<PriceList> lists = new ArrayList<PriceList>();
        if (contactId > 0) {
            for (PriceList l : PriceListStore.ofCustomer(c, contactId)) {
                //the list itself also as draft (preview) - the version it replaces no longer counts
                if (l.id == list.id || l.isActive() && l.isValid(day) && l.id != list.replacesId) {
                    lists.add(l.id == list.id ? list : l);
                }
            }
        }
        if (!lists.contains(list)) {
            lists.add(list);
        }
        for (PriceList l : lists) {
            if (!cache.containsKey(l.id)) {
                cache.put(l.id, PriceListStore.entries(c, l.id, 0));
            }
        }
        Resolver all = new Resolver(lists, cache, catalog.parents);
        List<Line> result = new ArrayList<Line>();
        for (Article a : catalog.articles) {
            if (!PriceRules.prices(list, all.entries(list.id, a.id), a, catalog.parents).isEmpty()) {
                result.add(new Line(a, all.prices(a)));
            }
        }
        return result;
    }

    /**
     * Identifies the content of a sent list, to notice later that prices or
     * the validity changed - also the standard prices behind discounts
     */
    static String digest(PriceList list, List<Line> lines) {
        StringBuilder b = new StringBuilder().append(list.validFrom).append('|').append(list.validTo).append('|').append(list.gross).append('\n');
        List<Line> sorted = new ArrayList<Line>(lines);
        sorted.sort((x, y) -> Integer.compare(x.article.id, y.article.id));
        for (Line l : sorted) {
            b.append(l.article.id);
            for (Map.Entry<BigDecimal, BigDecimal> e : l.prices.entrySet()) {
                b.append(';').append(PriceListStore.plain(e.getKey()).toPlainString()).append('=').append(PriceListStore.plain(e.getValue()).toPlainString());
            }
            b.append('\n');
        }
        try {
            StringBuilder hex = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", x));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------- workflow
    /**
     * Releases a list: from now on its prices are used in documents. The list
     * it replaces ends the day before.
     */
    static void release(Connection c, PriceList list) throws SQLException {
        if (list.validFrom == null) {
            list.validFrom = LocalDate.now();
        }
        list.status = PriceRules.ACTIVE;
        PriceListStore.save(c, list);
        PriceList old = list.replacesId > 0 ? PriceListStore.load(c, list.replacesId) : null;
        if (old != null && (old.validTo == null || !old.validTo.isBefore(list.validFrom))) {
            old.validTo = list.validFrom.minusDays(1);
            PriceListStore.save(c, old);
        }
    }

    /**
     * A new version of a list as draft: same customers, fixed prices changed
     * by a percentage, discounts as they are (they follow the standard price)
     *
     * @param change e.g. 3.5 for prices 3.5 % higher
     */
    static PriceList renew(Connection c, PriceList from, String name, LocalDate validFrom, LocalDate validTo, BigDecimal change) throws SQLException {
        PriceList l = copy(c, from, name, validFrom, validTo, change, true);
        l.replacesId = from.id;
        PriceListStore.save(c, l);
        return l;
    }

    /**
     * A copy of a list as draft
     */
    static PriceList copy(Connection c, PriceList from, String name, LocalDate validFrom, LocalDate validTo, BigDecimal change, boolean customers) throws SQLException {
        PriceList l = new PriceList();
        l.name = name;
        l.validFrom = validFrom;
        l.validTo = validTo;
        l.discount = from.discount;
        l.decimals = from.decimals;
        l.gross = from.gross;
        l.showStandard = from.showStandard;
        l.note = from.note;
        l.groups.putAll(from.groups);
        PriceListStore.save(c, l);
        PriceListStore.copyInto(c, from.id, l.id, customers);
        if (change != null && change.signum() != 0) {
            for (List<Entry> es : PriceListStore.entries(c, l.id, 0).values()) {
                for (Entry e : es) {
                    if (e.price != null) {
                        e.price = PriceRules.discounted(e.price, change.negate(), l.decimals);
                        PriceListStore.put(c, l.id, e);
                    }
                }
            }
        }
        return l;
    }

    /**
     * Adds the products the customer ordered so far with the price paid last
     * (after the discount of the position)
     *
     * @return the number of products added
     */
    static int addLastPrices(Connection c, PriceList list, int contactId, Catalog catalog) throws SQLException {
        Map<Integer, BigDecimal> last = new LinkedHashMap<Integer, BigDecimal>();
        try (PreparedStatement ps = c.prepareStatement("SELECT s.originalproductsids, s.externalvalue, s.discount FROM "
                + Context.getSubItem().getDbIdentity() + " s INNER JOIN " + Context.getInvoice().getDbIdentity() + " i ON s.itemsids = i.ids "
                + "WHERE i.contactsids = ? AND i.inttype IN (" + Constants.TYPE_INVOICE + ", " + Constants.TYPE_ORDER + ") AND i.invisible = 0 "
                + "AND i.intstatus <> " + Item.STATUS_CANCELLED + " AND s.originalproductsids > 0 ORDER BY i.dateadded, i.ids, s.ids")) {
            ps.setInt(1, contactId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BigDecimal price = rs.getBigDecimal(2);
                    BigDecimal discount = rs.getBigDecimal(3);
                    if (price != null && price.signum() > 0) {
                        last.put(rs.getInt(1), PriceRules.discounted(price, nn(discount), list.decimals));
                    }
                }
            }
        }
        Map<Integer, List<Entry>> existing = PriceListStore.entries(c, list.id, 0);
        int n = 0;
        for (Map.Entry<Integer, BigDecimal> e : last.entrySet()) {
            if (catalog.byId.containsKey(e.getKey()) && !existing.containsKey(e.getKey())) {
                PriceListStore.put(c, list.id, new Entry(e.getKey(), BigDecimal.ZERO, e.getValue(), null));
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------- shipping
    enum Shipping {
        OPEN, SENT, CHANGED
    }

    /**
     * @param sent the shipments of the list, newest first
     */
    static Shipping shipping(List<Sent> sent, int contactId, String digest) {
        for (Sent s : sent) {
            if (s.contactId == contactId) {
                return s.digest.equals(digest) ? Shipping.SENT : Shipping.CHANGED;
            }
        }
        return Shipping.OPEN;
    }

    /**
     * Records that the customer got the list and keeps a copy of the file
     *
     * @param folder the folder of the plugin on this computer
     */
    static void recordSent(Connection c, File folder, PriceList list, int contactId, String recipient, String digest, File pdf) throws SQLException {
        Sent s = new Sent();
        s.listId = list.id;
        s.contactId = contactId;
        s.at = LocalDateTime.now();
        s.recipient = recipient;
        s.digest = digest;
        String name = list.id + "-" + contactId + "-" + s.at.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmssSSS")) + ".pdf";
        try {
            File dir = sentFolder(folder);
            Files.createDirectories(dir.toPath());
            Files.copy(pdf.toPath(), new File(dir, name).toPath());
            s.file = name;
        } catch (IOException e) {
            //the list was sent anyway: record it without the copy
            Log.Debug(PriceListService.class, e);
        }
        PriceListStore.addSent(c, s);
    }

    static File sentFolder(File folder) {
        return new File(folder, "sent");
    }

    /**
     * Deletes the kept copy of a sent list, if it is on this computer
     */
    static void deleteFile(File folder, Sent s) {
        if (!s.file.isEmpty() && s.file.equals(new File(s.file).getName())) {
            try {
                Files.deleteIfExists(new File(sentFolder(folder), s.file).toPath());
            } catch (IOException e) {
                Log.Debug(PriceListService.class, e);
            }
        }
    }

    // ------------------------------------------------------------- check of a document
    /**
     * A position whose price is not the one of the customer
     */
    static final class Deviation {

        final String position;
        final BigDecimal quantity;
        final BigDecimal actual;
        final BigDecimal expected;

        Deviation(String position, BigDecimal quantity, BigDecimal actual, BigDecimal expected) {
            this.position = position;
            this.quantity = quantity;
            this.actual = actual;
            this.expected = expected;
        }
    }

    static List<Deviation> check(Item item) {
        List<Deviation> l = new ArrayList<Deviation>();
        for (SubItem s : item.getSubitems()) {
            Product p = s.__getOriginalproductsids() > 0 ? s.getProduct() : null;
            Map<BigDecimal, BigDecimal> prices = p == null ? null : pricesFor(p, item.__getContactsids(), item.__getDateadded());
            if (prices == null || prices.isEmpty()) {
                continue;
            }
            List<BigDecimal[]> tiers = new ArrayList<BigDecimal[]>();
            for (Map.Entry<BigDecimal, BigDecimal> e : prices.entrySet()) {
                tiers.add(new BigDecimal[]{e.getKey(), e.getValue()});
            }
            BigDecimal expected = Product.priceFor(tiers, s.__getQuantityvalue(), null);
            //40.00 with a discount of 10 % is the price 36.00 as well
            BigDecimal actual = PriceRules.discounted(nn(s.__getExternalvalue()), nn(s.__getDiscount()), 6);
            if (expected != null && expected.compareTo(actual.setScale(Math.max(2, expected.scale()), RoundingMode.HALF_UP)) != 0) {
                l.add(new Deviation(nn(p.__getCnumber()) + " " + nn(p.__getCname()), s.__getQuantityvalue(), actual, expected));
            }
        }
        return l;
    }

    // ------------------------------------------------------------- helpers
    /**
     * A number as typed, with comma or point: 12,50 / 12.50 / 1.250,00 / 1,250.00
     *
     * @return null if it is empty or not a number
     */
    static BigDecimal decimal(String typed) {
        String s = nn(typed).replaceAll("[\\s\u00a0\u202f'%\u20ac$]", "");
        int comma = s.lastIndexOf(',');
        int point = s.lastIndexOf('.');
        if (comma >= 0 && point >= 0) {
            //the last one separates the decimals
            s = comma > point ? s.replace(".", "").replace(',', '.') : s.replace(",", "");
        } else if (comma >= 0 || point >= 0) {
            char sep = comma >= 0 ? ',' : '.';
            int at = Math.max(comma, point);
            boolean grouping = s.indexOf(sep) != at
                    || sep == java.text.DecimalFormatSymbols.getInstance().getGroupingSeparator() && s.length() - at == 4 && at <= 4
                    && !s.startsWith("0");
            s = grouping ? s.replace(String.valueOf(sep), "") : s.replace(sep, '.');
        }
        try {
            return s.isEmpty() ? null : new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * @return the contact, null if it is gone
     */
    static Contact contact(int id) {
        try {
            return (Contact) DatabaseObject.getObject(Context.getContact(), id);
        } catch (Exception e) {
            Log.Debug(PriceListService.class, e.getMessage());
            return null;
        }
    }

    static String name(Contact c) {
        String person = (nn(c.__getPrename()) + " " + nn(c.__getCname())).trim();
        String company = nn(c.__getCompany());
        return company.isEmpty() ? person : company;
    }

    /**
     * @param rate the tax rate in percent
     */
    static BigDecimal gross(BigDecimal net, BigDecimal rate, int decimals) {
        return net.multiply(BigDecimal.ONE.add(nn(rate).movePointLeft(2))).setScale(decimals, RoundingMode.HALF_UP);
    }

    static String nn(String s) {
        return s == null ? "" : s.trim();
    }

    static BigDecimal nn(BigDecimal d) {
        return d == null ? BigDecimal.ZERO : d;
    }
}
