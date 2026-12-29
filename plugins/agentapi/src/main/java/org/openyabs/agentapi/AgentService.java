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
package org.openyabs.agentapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseObjectLock;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryCriteria;
import mpv5.db.common.QueryCriteria2;
import mpv5.db.common.QueryHandler;
import mpv5.db.common.QueryParameter;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.Tax;
import mpv5.db.objects.User;
import mpv5.globals.GlobalSettings;
import mpv5.handler.ContactService;
import mpv5.handler.DocumentFiles;
import mpv5.handler.ItemService;
import mpv5.handler.Payments;
import mpv5.handler.Warehouse;
import mpv5.plugin.ExtensionManager;
import mpv5.usermanagement.MPSecurityManager;
import mpv5.utils.date.DateConverter;
import mpv5.utils.export.SmallBusiness;
import mpv5.utils.numberformat.InvoiceMath;

/**
 * What the tools do, with the services of YaBS: numbers, VAT and totals are
 * always made by YaBS, records are saved the normal way (rights of the signed
 * in user, record locks, checks of the plugins such as GoBD, history).
 * Everything is checked before the first write.
 */
final class AgentService {

    static final int MAX_PAGE = 50;
    static final int MAX_POSITIONS = 200;
    static final String[] READ_TYPES = {"offer", "order", "invoice", "deposit", "part_payment", "credit_note"};
    static final String[] WRITE_TYPES = {"offer", "order", "invoice"};
    static final String[] PAYABLE_TYPES = {"invoice", "deposit", "part_payment"};
    /**
     * German invoices up to this gross amount need no customer address (§ 33
     * UStDV)
     */
    private static final BigDecimal SMALL_AMOUNT = new BigDecimal("250");
    private static final String MAX_AMOUNT = "9999999";

    interface Confirmation {

        void ask(boolean always, String summary) throws ToolException;

        /**
         * @return a text for the user, in the language of the user
         */
        String tr(String key, Object... args);
    }

    private final Confirmation confirmation;
    private final Consumer<DatabaseObject> onChanged;
    private final AgentJournal journal;

    AgentService(Confirmation confirmation, Consumer<DatabaseObject> onChanged) {
        this(confirmation, onChanged, null);
    }

    AgentService(Confirmation confirmation, Consumer<DatabaseObject> onChanged, AgentJournal journal) {
        this.confirmation = confirmation;
        this.onChanged = onChanged != null ? onChanged : o -> { };
        this.journal = journal;
    }

    private void recordTx(String tool, String summary, String targetType, String documentType,
            int targetId, String targetNumber, ObjectNode before, ObjectNode after) {
        if (journal != null) {
            journal.record(tool, summary, targetType, documentType, targetId, targetNumber, before, after);
        }
    }

    // ------------------------------------------------------------------ company
    ObjectNode companyInfo(Args a) {
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("company", s(mpv5.globals.CompanyInfo.getProperty("business")));
        n.put("user", User.getCurrentUser().__getCname());
        n.put("today", LocalDate.now().toString());
        n.put("small_business_without_vat", SmallBusiness.isEnabled());
        ArrayNode r = n.putArray("vat_rates_percent");
        for (BigDecimal b : rates()) {
            r.add(b);
        }
        n.put("default_vat_rate_percent", defaultRate());
        n.put("documents_get_locked", ExtensionManager.instance().locksDocuments());
        n.put("not_possible_here", "Deleting, cancelling, finalizing, printing and sending is done by the user in YaBS.");
        return n;
    }

    private static List<BigDecimal> rates() {
        List<BigDecimal> l = new ArrayList<BigDecimal>();
        if (SmallBusiness.isEnabled()) {
            l.add(BigDecimal.ZERO);
            return l;
        }
        for (Tax t : Tax.all()) {
            BigDecimal v = t.__getTaxvalue();
            if (v != null && l.stream().noneMatch(x -> x.compareTo(v) == 0)) {
                l.add(plain(v));
            }
        }
        l.sort(null);
        return l;
    }

    private static BigDecimal defaultRate() {
        return SmallBusiness.isEnabled() ? BigDecimal.ZERO : plain(Tax.defaultValue());
    }

    private static BigDecimal checkedRate(BigDecimal rate) throws ToolException {
        for (BigDecimal b : rates()) {
            if (b.compareTo(rate) == 0) {
                return rate;
            }
        }
        throw ToolException.invalid(SmallBusiness.isEnabled()
                ? "The company is a small business (e.g. § 19 UStG): its documents must not show VAT, use 0 or leave vat_rate out."
                : "The VAT rate " + plain(rate).toPlainString() + " % is not set up in YaBS. Possible: " + rates() + ".");
    }

    // ------------------------------------------------------------------ contacts
    ObjectNode searchContacts(Args a) throws Exception {
        Context c = Context.getContact();
        return page(a, c, like(c, a.text("query", 100), "cname", "company", "prename", "city", "mailaddress", "cnumber"),
                o -> contact((Contact) o));
    }

    ObjectNode getContact(Args a) throws Exception {
        return contact(load(Context.getContact(), a.id("contact_id"), Contact.class, "contact"));
    }

    private static ObjectNode contact(Contact c) {
        //bank data and notes stay in YaBS
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("contact_id", c.__getIDS());
        n.put("number", s(c.__getCNumber()));
        n.put("last_name", s(c.__getCname()));
        n.put("first_name", s(c.__getPrename()));
        n.put("company", s(c.__getCompany()));
        n.put("street", s(c.__getStreet()));
        n.put("zip", s(c.__getZip()));
        n.put("city", s(c.__getCity()));
        n.put("country", s(c.__getCountry()));
        n.put("email", s(c.__getMailaddress()));
        n.put("phone", s(c.__getMainphone()));
        n.put("mobile", s(c.__getMobilephone()));
        n.put("website", s(c.__getWebsite()));
        n.put("vat_id", s(c.__getTaxnumber()));
        n.put("payment_term_days", c.__getPayterm());
        n.put("is_customer", c.__getIscustomer());
        n.put("is_supplier", c.__getIssupplier());
        return n;
    }

    /**
     * The fields of a contact in a call; null: not given
     */
    private static final class ContactData {

        final String last;
        final String first;
        final String company;
        final String street;
        final String zip;
        final String city;
        final String country;
        final String email;
        final String phone;
        final String mobile;
        final String website;
        final String vatId;
        final Integer term;
        final Boolean customer;
        final Boolean supplier;

        ContactData(Args a) throws ToolException {
            last = a.text("last_name", 250);
            first = a.text("first_name", 250);
            company = a.text("company", 250);
            street = a.text("street", 250);
            zip = a.text("zip", 50);
            city = a.text("city", 250);
            country = a.text("country", 50);
            email = a.text("email", 250);
            phone = a.text("phone", 250);
            mobile = a.text("mobile", 250);
            website = a.text("website", 250);
            vatId = a.text("vat_id", 50);
            term = a.integer("payment_term_days", 0, 365);
            customer = a.bool("is_customer");
            supplier = a.bool("is_supplier");
            if (email != null && !email.isEmpty() && !email.matches("[^@\\s,;<>]+@[^@\\s,;<>]+")) {
                throw ToolException.invalid("email is not an e-mail address.");
            }
        }

        void into(Contact c) {
            if (last != null) {
                c.setCname(last);
            }
            if (first != null) {
                c.setPrename(first);
            }
            if (company != null) {
                c.setCompany(company);
                c.setisCompany(!company.isEmpty());
            }
            if (street != null) {
                c.setStreet(street);
            }
            if (zip != null) {
                c.setZip(zip);
            }
            if (city != null) {
                c.setCity(city);
            }
            if (country != null) {
                c.setCountry(country);
            }
            if (email != null) {
                c.setMailaddress(email);
            }
            if (phone != null) {
                c.setMainphone(phone);
            }
            if (mobile != null) {
                c.setMobilephone(mobile);
            }
            if (website != null) {
                c.setWebsite(website);
            }
            if (vatId != null) {
                c.settaxnumber(vatId);
            }
            if (term != null) {
                c.setPayterm(term);
            }
            if (customer != null) {
                c.setisCustomer(customer);
            }
            if (supplier != null) {
                c.setisSupplier(supplier);
            }
        }
    }

    ObjectNode createContact(Args a) throws Exception {
        ContactData d = new ContactData(a);
        if (blank(d.last) && blank(d.company)) {
            throw ToolException.invalid("last_name or company is required.");
        }
        right(Context.getContact(), MPSecurityManager.CREATE_OR_DELETE);
        if (!Boolean.TRUE.equals(a.bool("allow_duplicate"))) {
            refuseDuplicate(d);
        }
        Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
        c.setisCustomer(true);
        c.setisEnabled(true);
        d.into(c);
        if (blank(d.last)) {
            //the name is mandatory in YaBS
            c.setCname(d.company);
        }
        c.setGroupsids(group());
        String askSummary = tr("ask.contact.create") + "\n" + lines(contact(c));
        confirmation.ask(true, askSummary);
        saved(c.save(), "The contact");
        Contact result = load(Context.getContact(), c.__getIDS(), Contact.class, "contact");
        ObjectNode after = contact(result);
        recordTx("create_contact", askSummary, "contact", "", result.__getIDS(), s(result.__getCNumber()), null, after);
        onChanged.accept(result);
        return after;
    }

    private static void refuseDuplicate(ContactData d) throws ToolException {
        List<QueryParameter> or = new ArrayList<QueryParameter>();
        Context ctx = Context.getContact();
        for (String[] f : new String[][]{{"company", d.company}, {"mailaddress", d.email}, {"cname", d.last}}) {
            if (!blank(f[1])) {
                or.add(new QueryParameter(ctx, f[0], f[1], QueryParameter.LIKE));
            }
        }
        QueryCriteria2 q = new QueryCriteria2();
        q.or(or);
        List<Integer> ids = ids(ctx, q);
        for (DatabaseObject o : objects(ctx, ids.subList(0, Math.min(200, ids.size())))) {
            Contact c = (Contact) o;
            boolean person = same(d.last, c.__getCname()) && (blank(d.first) || blank(c.__getPrename()) || same(d.first, c.__getPrename()))
                    && (blank(d.city) || blank(c.__getCity()) || same(d.city, c.__getCity()))
                    && (blank(d.company) || blank(c.__getCompany()) || same(d.company, c.__getCompany()));
            if (person || same(d.company, c.__getCompany()) || same(d.email, c.__getMailaddress())) {
                throw ToolException.conflict("A similar contact exists: contact_id " + c.__getIDS() + ", "
                        + String.join(", ", s(c.__getCname()), s(c.__getCompany()), s(c.__getCity()))
                        + ". Use it, or ask the user whether this is somebody else and then set allow_duplicate.");
            }
        }
    }

    ObjectNode updateContact(Args a) throws Exception {
        ContactData d = new ContactData(a);
        int id = a.id("contact_id");
        if (d.last != null && d.last.isEmpty()) {
            throw ToolException.invalid("last_name must not be empty.");
        }
        Context ctx = Context.getContact();
        right(ctx, MPSecurityManager.EDIT);
        ObjectNode before = contact(editable(ctx, id, Contact.class, "contact"));
        String askSummary = tr("ask.contact.change", before.path("number").asText() + " "
                + oneLine(before.path("last_name").asText())) + "\n" + changes(before, a);
        confirmation.ask(true, askSummary);
        Contact c = editable(ctx, id, Contact.class, "contact");
        lockForWrite(c, "contact");
        try {
            boolean companyOnly = d.company != null && !d.company.isEmpty() && d.last == null
                    && same(c.__getCname(), c.__getCompany());
            d.into(c);
            if (companyOnly) {
                c.setCname(d.company);
            }
            save(c, "The contact");
        } finally {
            c.release();
        }
        Contact result = load(ctx, id, Contact.class, "contact");
        ObjectNode after = contact(result);
        recordTx("update_contact", askSummary, "contact", "", result.__getIDS(), s(result.__getCNumber()), before, after);
        onChanged.accept(result);
        return after;
    }

    // ------------------------------------------------------------------ products
    ObjectNode searchProducts(Args a) throws Exception {
        Context c = Context.getProduct();
        return page(a, c, like(c, a.text("query", 100), "cname", "cnumber", "description"), o -> product((Product) o));
    }

    private static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_IMAGE_BASE64_CHARS = ((MAX_IMAGE_BYTES + 2) / 3) * 4 + 128;

    private static final class ProductImage {

        final byte[] bytes;
        final String mime;
        final String ext;
        final String name;

        ProductImage(byte[] bytes, String mime, String ext, String name) {
            this.bytes = bytes;
            this.mime = mime;
            this.ext = ext;
            this.name = name;
        }
    }

    static ProductImage decodeImage(Args a) throws ToolException {
        boolean hasData = a.has("image_base64");
        boolean hasName = a.has("image_name");
        if (!hasData && !hasName) {
            return null;
        }
        if (!hasData) {
            throw ToolException.invalid("image_base64 is required when image_name is given.");
        }
        String raw = a.text("image_base64", MAX_IMAGE_BASE64_CHARS);
        if (blank(raw)) {
            throw ToolException.invalid("image_base64 must not be empty.");
        }
        String encoded = raw.trim();
        if (encoded.startsWith("data:")) {
            int comma = encoded.indexOf(',');
            if (comma < 0 || !encoded.substring(0, comma).toLowerCase(java.util.Locale.ROOT).endsWith(";base64")) {
                throw ToolException.invalid("image_base64 data URL must use ;base64 encoding.");
            }
            encoded = encoded.substring(comma + 1);
        }
        encoded = encoded.replaceAll("\\s+", "");
        byte[] bytes;
        try {
            bytes = java.util.Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw ToolException.invalid("image_base64 is not valid base64.");
        }
        if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw ToolException.invalid("Product image must be between 1 byte and 2 MB.");
        }
        String mime;
        String ext;
        if (isPng(bytes)) {
            mime = "image/png";
            ext = ".png";
        } else if (isJpeg(bytes)) {
            mime = "image/jpeg";
            ext = ".jpg";
        } else if (isGif(bytes)) {
            mime = "image/gif";
            ext = ".gif";
        } else {
            throw ToolException.invalid("Unsupported product image format. Allowed: PNG, JPEG, GIF.");
        }
        String requested = hasName ? a.text("image_name", 120) : null;
        String name = sanitizeImageName(requested, ext);
        return new ProductImage(bytes, mime, ext, name);
    }

    private static boolean isPng(byte[] b) {
        return b.length >= 8
                && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A;
    }

    private static boolean isJpeg(byte[] b) {
        return b.length >= 3
                && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    private static boolean isGif(byte[] b) {
        return b.length >= 6
                && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8'
                && (b[4] == '7' || b[4] == '9') && b[5] == 'a';
    }

    private static String sanitizeImageName(String requested, String ext) {
        if (blank(requested)) {
            return "product" + ext;
        }
        String base = requested.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        base = base.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_+", "_").replaceAll("^[_.-]+|[_.-]+$", "");
        if (base.isEmpty()) {
            base = "product";
        }
        if (base.length() > 80) {
            base = base.substring(0, 80);
        }
        return base + ext;
    }

    private static String storeProductImage(Product p, ProductImage img) throws ToolException {
        java.io.File tmp = null;
        try {
            tmp = java.nio.file.Files.createTempFile("yabs-agent-img-", img.ext).toFile();
            java.nio.file.Files.write(tmp.toPath(), img.bytes);
            String cname = QueryHandler.instanceOf().clone(Context.getFiles()).insertFileNow(tmp);
            if (blank(cname)) {
                throw new ToolException(ToolException.Reason.FAILED, "The product image could not be saved in YaBS.");
            }
            if (p.__getIDS() > 0) {
                mpv5.db.common.QueryData link = new mpv5.db.common.QueryData();
                link.add("cname", img.name);
                link.add("filename", cname);
                link.add("description", "AI agent product image");
                link.add("dateadded", DateConverter.getTodayDBDate());
                link.add("productsids", p.__getIDS());
                link.add("intaddedby", User.getCurrentUser().__getIDS());
                link.add("intsize", (long) img.bytes.length);
                QueryHandler.instanceOf().clone(Context.getFilesToProducts()).insert(link, null);
            }
            return cname;
        } catch (ToolException e) {
            throw e;
        } catch (Exception e) {
            mpv5.logging.Log.Debug(AgentService.class, e);
            throw new ToolException(ToolException.Reason.FAILED, "The product image could not be saved in YaBS.");
        } finally {
            if (tmp != null) {
                tmp.delete();
            }
        }
    }

    private static ObjectNode product(Product p) {
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("product_id", p.__getIDS());
        n.put("number", s(p.__getCnumber()));
        n.put("name", s(p.__getCname()));
        n.put("description", s(p.__getDescription()));
        n.put("price_net", plain(p.__getExternalnetvalue()));
        n.put("cost_net", plain(p.__getInternalnetvalue()));
        n.put("vat_rate", plain(Tax.getTaxValue(p.__getTaxids())));
        n.put("unit", s(p.__getMeasure()));
        n.put("ean", s(p.__getEan()));
        n.put("default_image", s(p.__getDefaultimage()));
        n.put("kind", p.__getInttype() == Product.TYPE_SERVICE ? "service" : "product");
        return n;
    }

    private static void into(Args a, Product p) throws ToolException {
        String name = a.text("name", 250);
        String description = a.text("description", 3000);
        BigDecimal price = a.number("price_net", "0", MAX_AMOUNT, 4);
        BigDecimal cost = a.number("cost_net", "0", MAX_AMOUNT, 4);
        BigDecimal vat = a.number("vat_rate", "0", "100", 2);
        String unit = a.text("unit", 50);
        String ean = a.text("ean", 25);
        if (name != null && name.isEmpty()) {
            throw ToolException.invalid("name must not be empty.");
        }
        if (vat != null) {
            checkedRate(vat);
            Tax t = Tax.forRate(vat, Tax.all(), p.__getTaxids());
            if (t == null) {
                throw ToolException.invalid("The VAT rate " + plain(vat).toPlainString() + " % is not set up in YaBS.");
            }
            p.setTaxids(t.__getIDS());
        }
        if (name != null) {
            p.setCname(name);
        }
        if (description != null) {
            p.setDescription(description);
        }
        if (price != null) {
            p.setExternalnetvalue(price);
        }
        if (cost != null) {
            p.setInternalnetvalue(cost);
        }
        if (unit != null) {
            p.setMeasure(unit);
        }
        if (ean != null) {
            p.setEan(ean);
        }
    }

    ObjectNode createProduct(Args a) throws Exception {
        String kind = oneOf(a, "kind", new String[]{"product", "service"}, "product");
        if (!a.has("name") || !a.has("price_net")) {
            throw ToolException.invalid("name and price_net are required.");
        }
        right(Context.getProduct(), MPSecurityManager.CREATE_OR_DELETE);
        ProductImage img = decodeImage(a);
        Product p = (Product) DatabaseObject.getObject(Context.getProduct());
        p.setInttype("service".equals(kind) ? Product.TYPE_SERVICE : Product.TYPE_PRODUCT);
        p.setTaxids(Tax.defaultId());
        p.setGroupsids(group());
        into(a, p);
        String askSummary = tr("ask.product.create") + "\n" + lines(product(p))
                + (img == null ? "" : tr("ask.image", img.name, img.mime, img.bytes.length) + "\n");
        confirmation.ask(true, askSummary);
        saved(p.save(), "The product");
        if (img != null) {
            String cname = storeProductImage(p, img);
            p.setDefaultimage(cname);
            save(p, "The product");
        }
        Product result = load(Context.getProduct(), p.__getIDS(), Product.class, "product");
        ObjectNode after = product(result);
        recordTx("create_product", askSummary, "product", "", result.__getIDS(), s(result.__getCnumber()), null, after);
        onChanged.accept(result);
        return after;
    }

    ObjectNode updateProduct(Args a) throws Exception {
        int id = a.id("product_id");
        if (a.has("kind")) {
            throw ToolException.invalid("kind can only be set for a new product.");
        }
        Context ctx = Context.getProduct();
        right(ctx, MPSecurityManager.EDIT);
        //all values are checked on an object that is thrown away
        into(a, (Product) DatabaseObject.getObject(ctx));
        ProductImage img = decodeImage(a);
        ObjectNode before = product(editable(ctx, id, Product.class, "product"));
        String askSummary = tr("ask.product.change", before.path("number").asText() + " "
                + oneLine(before.path("name").asText())) + "\n" + changes(before, a)
                + (img == null ? "" : tr("ask.image", img.name, img.mime, img.bytes.length) + "\n");
        confirmation.ask(true, askSummary);
        Product p = editable(ctx, id, Product.class, "product");
        lockForWrite(p, "product");
        try {
            into(a, p);
            if (img != null) {
                p.setDefaultimage(storeProductImage(p, img));
            }
            save(p, "The product");
        } finally {
            p.release();
        }
        Product result = load(ctx, id, Product.class, "product");
        ObjectNode after = product(result);
        recordTx("update_product", askSummary, "product", "", result.__getIDS(), s(result.__getCnumber()), before, after);
        onChanged.accept(result);
        return after;
    }

    // ------------------------------------------------------------------ documents: read
    static int type(String name) {
        switch (name) {
            case "offer":
                return Item.TYPE_OFFER;
            case "order":
                return Item.TYPE_ORDER;
            case "deposit":
                return Item.TYPE_DEPOSIT;
            case "part_payment":
                return Item.TYPE_PART_PAYMENT;
            case "credit_note":
                return Item.TYPE_CREDIT;
            default:
                return Item.TYPE_INVOICE;
        }
    }

    private static String typeName(int type) {
        for (String t : READ_TYPES) {
            if (type(t) == type) {
                return t;
            }
        }
        return "other";
    }

    private static String status(int status) {
        switch (status) {
            case Item.STATUS_QUEUED:
                return "open";
            case Item.STATUS_IN_PROGRESS:
                return "in_progress";
            case Item.STATUS_PAUSED:
                return "paused";
            case Item.STATUS_FINISHED:
                return "finished";
            case Item.STATUS_PAID:
                return "paid";
            case Item.STATUS_CANCELLED:
                return "cancelled";
            default:
                return "unknown";
        }
    }

    ObjectNode listDocuments(Args a) throws Exception {
        Context c = ItemService.contextOf(type(oneOf(a, "type", READ_TYPES, null)));
        QueryCriteria2 q = like(c, a.text("number", 100), "cnumber");
        if (a.has("contact_id")) {
            q.and(new QueryParameter(c, "contactsids", a.id("contact_id"), QueryParameter.EQUALS));
        }
        LocalDate from = a.date("from");
        LocalDate to = a.date("to");
        if (from != null) {
            q.and(new QueryParameter(c, "dateadded", DateConverter.getSQLDateString(DateConverter.getStartOfDay(Args.toDate(from))),
                    QueryParameter.GREATEREQUALS));
        }
        if (to != null) {
            q.and(new QueryParameter(c, "dateadded", DateConverter.getSQLDateString(DateConverter.getEndOfDay(Args.toDate(to))),
                    QueryParameter.LOWEREQUALS));
        }
        if (Boolean.TRUE.equals(a.bool("unpaid_only"))) {
            q.and(new QueryParameter(c, "intstatus", Item.STATUS_PAID, QueryParameter.NOTEQUAL),
                    new QueryParameter(c, "intstatus", Item.STATUS_CANCELLED, QueryParameter.NOTEQUAL));
        }
        return page(a, c, q, o -> summary((Item) o));
    }

    private static ObjectNode summary(Item i) {
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("document_id", i.__getIDS());
        n.put("type", typeName(i.__getInttype()));
        n.put("number", s(i.__getCnumber()));
        n.put("title", s(i.__getCname()));
        n.put("contact_id", i.__getContactsids());
        n.put("customer", customer(i));
        n.put("date", day(i.__getDateadded()));
        n.put("due_date", day(i.__getDateend()));
        n.put("status", status(i.__getIntstatus()));
        n.put("net", money(i.getNetAfterDiscount()));
        n.put("vat", money(i.__getTaxvalue()));
        n.put("gross", money(i.getGrossAmount()));
        if (ItemService.isBill(i.__getInttype())) {
            n.put("open_amount", money(i.__getIntstatus() == Item.STATUS_PAID ? BigDecimal.ZERO : Payments.open(i)));
        }
        return n;
    }

    private static String customer(Item i) {
        try {
            return display(i.getContact());
        } catch (NodataFoundException e) {
            return "";
        }
    }

    private static String display(Contact c) {
        String company = s(c.__getCompany());
        String person = (s(c.__getPrename()) + " " + s(c.__getCname())).trim();
        return oneLine(company.isEmpty() || company.equals(person) ? person : company + " (" + person + ")");
    }

    ObjectNode getDocument(Args a) throws Exception {
        int type = type(oneOf(a, "type", READ_TYPES, null));
        return document(load(ItemService.contextOf(type), a.id("document_id"), Item.class, "document"));
    }

    private static ObjectNode document(Item i) {
        ObjectNode n = summary(i);
        n.put("text", s(i.__getDescription()));
        n.put("service_date", day(i.__getDatetodo()));
        String fixed = notEditable(i);
        n.put("editable", fixed == null);
        if (fixed != null) {
            n.put("not_editable_because", fixed);
        }
        ArrayNode l = n.putArray("positions");
        for (SubItem s : positions(i)) {
            ObjectNode p = l.addObject();
            if (s.__getOriginalproductsids() > 0) {
                p.put("product_id", s.__getOriginalproductsids());
            }
            p.put("description", s(s.__getDescription()));
            p.put("quantity", plain(s.__getQuantityvalue()));
            p.put("unit", s(s.__getMeasure()));
            p.put("unit_price_net", plain(s.__getExternalvalue()));
            p.put("vat_rate", plain(s.__getTaxpercentvalue()));
            p.put("discount_percent", plain(s.__getDiscount()));
            p.put("net", money(InvoiceMath.lineNet(s.effectiveQuantity(), s.__getExternalvalue(), s.__getDiscount())));
        }
        if (ItemService.isBill(i.__getInttype())) {
            ArrayNode pay = n.putArray("payments");
            for (Payments.Payment p : Payments.of(i.__getIDS())) {
                pay.addObject().put("date", day(p.date)).put("amount", p.amount).put("note", p.description);
            }
        }
        return n;
    }

    /**
     * The saved positions (Item.getSubitems returns empty default lines if
     * there are none)
     */
    private static List<SubItem> positions(Item i) {
        try {
            List<SubItem> l = new ArrayList<SubItem>(DatabaseObject.getReferencedObjects(i, Context.getSubItem(), new SubItem(), false));
            l.sort(SubItem.ORDER_COMPARATOR);
            return l;
        } catch (NodataFoundException e) {
            return new ArrayList<SubItem>();
        }
    }

    // ------------------------------------------------------------------ documents: write
    /**
     * @return why the document must stay as it is, null if it can be changed
     */
    private static String notEditable(Item i) {
        if (ExtensionManager.instance().lockedDocument(i) != null) {
            return "it is finalized (GoBD)";
        }
        int st = i.__getIntstatus();
        if (st == Item.STATUS_FINISHED || st == Item.STATUS_PAID || st == Item.STATUS_CANCELLED) {
            return "its status is " + status(st);
        }
        if (Payments.hasPayments(i)) {
            return "payments are recorded";
        }
        if (DocumentFiles.isInvoice(i) && !DocumentFiles.verify(i).isEmpty()) {
            return "it was issued already (a file was created)";
        }
        return null;
    }

    /**
     * With automatic PDF creation every save creates a file, and the GoBD
     * plugin would lock the unfinished invoice with it
     */
    private static void refuseAutomaticFiles(int type) throws ToolException {
        if (!ItemService.isInvoiceType(type) || !ExtensionManager.instance().locksDocuments()) {
            return;
        }
        User u = User.getCurrentUser();
        for (String k : new String[]{"autocreatepdf", "autocreateodt"}) {
            if (u.getProperty("org.openyabs.property", k) || GlobalSettings.getBooleanProperty("org.openyabs.exportproperty." + k)) {
                throw ToolException.conflict("YaBS creates a file each time a document is saved, which would lock an unfinished "
                        + "invoice (GoBD). The user has to switch off the automatic PDF/ODT creation in the settings first.");
            }
        }
    }

    private static List<SubItem> newPositions(Args a, Contact customer) throws Exception {
        JsonNode list = a.raw("positions");
        if (!list.isArray() || list.isEmpty() || list.size() > MAX_POSITIONS) {
            throw ToolException.invalid("positions must be a list of 1 to " + MAX_POSITIONS + " lines.");
        }
        List<SubItem> out = new ArrayList<SubItem>();
        ObjectNode schema = AgentTools.position();
        BigDecimal customerRate = ContactService.customerTaxRate(customer);
        for (int i = 0; i < list.size(); i++) {
            Args p = new Args(list.get(i), "positions[" + i + "]");
            p.allowOnly(schema);
            BigDecimal quantity = p.number("quantity", "0", "9999999", 4);
            if (quantity == null || quantity.signum() == 0) {
                throw ToolException.invalid("positions[" + i + "].quantity must be more than 0.");
            }
            String text = p.text("description", 3000);
            BigDecimal price = p.number("unit_price_net", "0", MAX_AMOUNT, 4);
            BigDecimal rate = p.number("vat_rate", "0", "100", 2);
            BigDecimal discount = p.number("discount_percent", "0", "100", 2);
            String unit = p.text("unit", 50);
            SubItem s;
            if (p.has("product_id")) {
                Product product = load(Context.getProduct(), p.id("product_id"), Product.class, "product");
                s = new SubItem(product);
                s.setExternalvalue(customerPrice(product, customer, quantity));
                if (rate == null) {
                    rate = customerRate != null ? customerRate : Tax.getTaxValue(product.__getTaxids());
                }
            } else {
                if (blank(text) || price == null) {
                    throw ToolException.invalid("positions[" + i + "] needs a product_id, or description and unit_price_net.");
                }
                s = new SubItem();
                s.setMeasure("");
                if (rate == null) {
                    rate = customerRate != null ? customerRate : Tax.defaultValue();
                }
            }
            if (SmallBusiness.isEnabled() && !p.has("vat_rate")) {
                rate = BigDecimal.ZERO;
            }
            s.setTaxpercentvalue(checkedRate(rate));
            if (!blank(text)) {
                s.setDescription(text);
            }
            if (price != null) {
                s.setExternalvalue(price);
                if (!p.has("product_id")) {
                    s.setInternalvalue(price);
                }
            }
            if (unit != null) {
                s.setMeasure(unit);
            }
            s.setDiscount(discount == null ? BigDecimal.ZERO : discount);
            s.setQuantityvalue(quantity);
            //the optional column: a factor of the amount if the user calculates it
            s.setCname("");
            s.setOrdernr(i);
            s.setCountvalue(BigDecimal.valueOf(i + 1L));
            out.add(s);
        }
        return out;
    }

    private static InvoiceMath.Totals totals(List<SubItem> l) {
        List<InvoiceMath.Line> lines = new ArrayList<InvoiceMath.Line>();
        for (SubItem s : l) {
            lines.add(new InvoiceMath.Line(s.effectiveQuantity(), s.__getExternalvalue(), s.__getDiscount(), s.__getTaxpercentvalue()));
        }
        return InvoiceMath.totals(lines);
    }

    private String describe(List<SubItem> l) {
        StringBuilder b = new StringBuilder();
        for (SubItem s : l) {
            b.append("  ").append(plain(s.__getQuantityvalue()).toPlainString()).append(' ').append(s(s.__getMeasure())).append("  ")
                    .append(oneLine(s.__getDescription())).append("  ").append(plain(s.__getExternalvalue()).toPlainString())
                    .append(s.__getDiscount().signum() == 0 ? "" : "  -" + plain(s.__getDiscount()).toPlainString() + " %")
                    .append("  (").append(plain(s.__getTaxpercentvalue()).toPlainString()).append(" % ").append(tr("ask.vat")).append(")\n");
        }
        InvoiceMath.Totals t = totals(l);
        return b.append(tr("ask.totals", money(t.net).toPlainString(), money(t.tax).toPlainString(),
                money(t.gross).toPlainString())).toString();
    }

    /**
     * Saves new positions for the document: all of them or none
     */
    private static void store(Item doc, List<SubItem> l) throws ToolException {
        List<SubItem> done = new ArrayList<SubItem>();
        for (SubItem s : l) {
            s.setIDS(-1);
            s.setItemsids(doc.__getIDS());
            s.setGroupsids(doc.__getGroupsids());
            s.setDatedelivery(doc.__getDatetodo());
            s.setDateadded(new Date());
            if (!s.save(true)) {
                boolean hadStock = false;
                for (SubItem x : done) {
                    Product p = x.__getOriginalproductsids() > 0 ? x.getProduct() : null;
                    if (p != null && p.__getIntinventorytype() == 1) {
                        hadStock = true;
                    }
                    x.delete();
                }
                throw new ToolException(ToolException.Reason.FAILED, "The positions of " + s(doc.__getCnumber()) + " (document_id "
                        + doc.__getIDS() + ") could not be saved. Tell the user to check this document"
                        + (hadStock ? " and the stock levels of its products" : "") + " in YaBS, do not create it again.");
            }
            done.add(s);
        }
    }

    ObjectNode createDocument(Args a) throws Exception {
        int type = type(oneOf(a, "type", WRITE_TYPES, null));
        Context ctx = ItemService.contextOf(type);
        right(ctx, MPSecurityManager.CREATE_OR_DELETE);
        refuseAutomaticFiles(type);
        Contact customer = load(Context.getContact(), a.id("contact_id"), Contact.class, "contact");
        String title = a.text("title", 250);
        if (title != null && title.isEmpty()) {
            throw ToolException.invalid("title must not be empty.");
        }
        String text = a.text("text", 2400);
        LocalDate service = a.date("service_date");
        LocalDate due = a.date("due_date");
        List<SubItem> positions = newPositions(a, customer);
        String askSummary = tr("ask.document.create", kind(type), display(customer)) + "\n"
                + given(a, "title", "text", "service_date", "due_date") + describe(positions);
        confirmation.ask(true, askSummary);

        Item i = ContactService.newItem(customer, type);
        i.setIntstatus(Item.STATUS_QUEUED);
        int account = User.getCurrentUser().__getIntdefaultaccount();
        i.setAccountsids(account > 0 ? account : 1);
        if (!blank(title)) {
            i.setCname(title);
        }
        if (text != null) {
            i.setDescription(text);
        }
        i.setDatetodo(service != null ? Args.toDate(service) : new Date());
        i.setDateend(due != null ? Args.toDate(due) : dueDate(customer));
        saved(i.save(), "The document");
        store(i, positions);
        ItemService.updateTotals(i);
        Item result = load(ctx, i.__getIDS(), Item.class, "document");
        ObjectNode after = document(result);
        recordTx("create_document", askSummary, "document", typeName(type), result.__getIDS(), s(result.__getCnumber()), null, after);
        onChanged.accept(result);
        return withWarnings(result);
    }

    private static Date dueDate(Contact c) {
        Date d = ItemService.dueDate(c, false);
        return d != null ? d : DateConverter.addDays(new Date(), c.__getPayterm() > 0 ? c.__getPayterm() : 14);
    }

    private static Item changeable(Context ctx, int id) throws ToolException {
        Item i = editable(ctx, id, Item.class, "document");
        String why = notEditable(i);
        if (why != null) {
            throw ToolException.conflict(s(i.__getCnumber()) + " can not be changed: " + why
                    + ". An invoice that is wrong has to be cancelled by the user in YaBS.");
        }
        return i;
    }

    ObjectNode updateDocument(Args a) throws Exception {
        int type = type(oneOf(a, "type", WRITE_TYPES, null));
        int id = a.id("document_id");
        Context ctx = ItemService.contextOf(type);
        right(ctx, MPSecurityManager.EDIT);
        refuseAutomaticFiles(type);
        String title = a.text("title", 250);
        if (title != null && title.isEmpty()) {
            throw ToolException.invalid("title must not be empty.");
        }
        String text = a.text("text", 2400);
        LocalDate service = a.date("service_date");
        LocalDate due = a.date("due_date");
        Item i = changeable(ctx, id);
        List<SubItem> next = null;
        if (a.has("positions")) {
            right(Context.getInvoice(), MPSecurityManager.CREATE_OR_DELETE);
            next = newPositions(a, i.getContact());
            refuseStockChange(type, positions(i));
            refuseStockChange(type, next);
        }
        ObjectNode beforeFull = document(i);
        ObjectNode before = summary(i);
        before.put("text", s(i.__getDescription()));
        before.put("service_date", day(i.__getDatetodo()));
        String askSummary = tr("ask.document.change", kind(type), s(i.__getCnumber()), customer(i)) + "\n"
                + changes(before, a) + (next == null ? "" : tr("ask.positions") + "\n" + describe(next));
        confirmation.ask(true, askSummary);

        //again: the user may have worked with it while the dialog was open
        i = changeable(ctx, id);
        lockForWrite(i, "document");
        try {
            if (!blank(title)) {
                i.setCname(title);
            }
            if (text != null) {
                i.setDescription(text);
            }
            if (service != null) {
                i.setDatetodo(Args.toDate(service));
            }
            if (due != null) {
                i.setDateend(Args.toDate(due));
            }
            save(i, "The document");
            if (next != null) {
                List<SubItem> old = positions(i);
                store(i, next);
                for (SubItem s : old) {
                    if (!s.delete()) {
                        throw new ToolException(ToolException.Reason.FAILED, "Old positions of " + s(i.__getCnumber())
                                + " could not be removed, it now contains old and new ones. Tell the user to check this document in YaBS.");
                    }
                }
            }
            ItemService.updateTotals(i);
        } finally {
            i.release();
        }
        Item result = load(ctx, id, Item.class, "document");
        ObjectNode afterFull = document(result);
        recordTx("update_document", askSummary, "document", typeName(type), result.__getIDS(), s(result.__getCnumber()), beforeFull, afterFull);
        onChanged.accept(result);
        return withWarnings(result);
    }

    /**
     * New positions reduce the stock, removed ones do not give it back:
     * replacing them would book the goods twice
     */
    private static void refuseStockChange(int type, List<SubItem> l) throws ToolException {
        if (!Warehouse.reducesStock(type)) {
            return;
        }
        for (SubItem s : l) {
            Product p = s.__getOriginalproductsids() > 0 ? s.getProduct() : null;
            if (p != null && p.__getIntinventorytype() == 1) {
                throw ToolException.conflict("The positions contain products with stock control (" + p.__getCname()
                        + "): the user has to change them in YaBS.");
            }
        }
    }

    ObjectNode convertDocument(Args a) throws Exception {
        int from = type(oneOf(a, "from_type", new String[]{"offer", "order"}, null));
        int to = type(oneOf(a, "to_type", new String[]{"order", "invoice"}, null));
        if (from == to) {
            throw ToolException.invalid("from_type and to_type must differ.");
        }
        int id = a.id("document_id");
        LocalDate service = a.date("service_date");
        Context ctx = ItemService.contextOf(from);
        right(ItemService.contextOf(to), MPSecurityManager.CREATE_OR_DELETE);
        refuseAutomaticFiles(to);
        Item source = convertible(ctx, id);
        int sourceBeforeStatus = source.__getIntstatus();
        ObjectNode before = Schemas.JSON.createObjectNode();
        before.put("source_id", source.__getIDS());
        before.put("source_type", typeName(from));
        before.put("source_number", s(source.__getCnumber()));
        before.put("source_status", sourceBeforeStatus);
        String askSummary = tr("ask.document.convert", kind(to), kind(from), s(source.__getCnumber()), customer(source))
                + "\n" + given(a, "service_date") + describe(positions(source));
        confirmation.ask(true, askSummary);
        source = convertible(ctx, id);
        lockForWrite(source, "document");
        Item i;
        try {
            mpv5.utils.models.MPTableModel model = SubItem.toModel(positions(source).toArray(new SubItem[0]), true);
            i = to == Item.TYPE_ORDER ? ItemService.toOrder(source, model)
                    : ItemService.toInvoice(source, Item.TYPE_INVOICE, model, q -> false);
            if (i == null) {
                throw new ToolException(ToolException.Reason.FAILED, "The document could not be created.");
            }
            Date now = new Date();
            i.setDateadded(now);
            i.setDatetodo(service != null ? Args.toDate(service) : now);
            i.setDateend(dueDate(source.getContact()));
            ItemService.updateTotals(i);
        } finally {
            source.release();
        }
        Item result = load(ItemService.contextOf(to), i.__getIDS(), Item.class, "document");
        ObjectNode after = document(result);
        recordTx("convert_document", askSummary, "document", typeName(to), result.__getIDS(), s(result.__getCnumber()), before, after);
        onChanged.accept(source);
        onChanged.accept(result);
        return withWarnings(result);
    }

    private static Item convertible(Context ctx, int id) throws ToolException {
        Item i = editable(ctx, id, Item.class, "document");
        int st = i.__getIntstatus();
        if (st == Item.STATUS_FINISHED || st == Item.STATUS_CANCELLED) {
            throw ToolException.conflict(s(i.__getCnumber()) + " is " + status(st)
                    + ": probably there is a document made from it already. The user can create another one in YaBS.");
        }
        if (positions(i).isEmpty()) {
            throw ToolException.conflict(s(i.__getCnumber()) + " has no positions.");
        }
        if (i.__getInttype() == Item.TYPE_ORDER && !ItemService.references(i).isEmpty()) {
            //deposits must be deducted in the final invoice (§ 14 Abs. 5 UStG): the user decides
            throw ToolException.conflict(s(i.__getCnumber()) + " has invoices, deposits, part payments or activity lists already: "
                    + "the user has to create the final invoice in YaBS.");
        }
        return i;
    }

    /**
     * What is still missing for a correct invoice
     */
    private static ObjectNode withWarnings(Item i) {
        ObjectNode n = document(i);
        ArrayNode w = Schemas.JSON.createArrayNode();
        if (i.__getInttype() == Item.TYPE_INVOICE) {
            try {
                Contact c = i.getContact();
                if (i.getGrossAmount().compareTo(SMALL_AMOUNT) > 0 && (blank(c.__getStreet()) || blank(c.__getZip()) || blank(c.__getCity()))) {
                    w.add("The address of the customer is incomplete. The invoice needs it: ask the user and use update_contact.");
                }
            } catch (NodataFoundException e) {
                w.add("The customer was not found.");
            }
            if (!SmallBusiness.isEnabled()) {
                for (SubItem s : positions(i)) {
                    if (s.__getTaxpercentvalue().signum() == 0 && s.__getExternalvalue().signum() != 0) {
                        w.add("Positions with 0 % VAT need a legal reason on the invoice: the user has to check this.");
                        break;
                    }
                }
            }
        }
        n.set("warnings", w);
        n.put("next_step", "The user checks, finalizes and sends the document in YaBS.");
        return n;
    }

    // ------------------------------------------------------------------ payments
    ObjectNode recordPayment(Args a) throws Exception {
        int type = type(oneOf(a, "type", PAYABLE_TYPES, null));
        int id = a.id("document_id");
        BigDecimal amount = a.number("amount", "0.01", MAX_AMOUNT, 2);
        LocalDate date = a.date("date");
        String note = a.text("note", 200);
        if (amount == null || date == null) {
            throw ToolException.invalid("amount and date are required.");
        }
        if (date.isAfter(LocalDate.now())) {
            throw ToolException.invalid("date must not be in the future.");
        }
        Context ctx = ItemService.contextOf(type);
        right(Context.getInvoice(), MPSecurityManager.CREATE_OR_DELETE);
        right(ctx, MPSecurityManager.EDIT);
        Item i = payable(ctx, id, amount);
        ObjectNode before = document(i);
        BigDecimal rest = Payments.open(i).subtract(amount);
        StringBuilder b = new StringBuilder(tr("ask.payment", money(amount).toPlainString(), date.toString(),
                kind(type), s(i.__getCnumber()), customer(i))).append('\n').append(given(a, "note"))
                .append(tr("ask.payment.rest", money(rest).toPlainString()));
        if (rest.signum() == 0) {
            String notice = ExtensionManager.instance().lockOnPaidNotice(i);
            b.append('\n').append(tr("ask.payment.paid")).append(notice == null ? "" : "\n\n" + notice);
        }
        String askSummary = b.toString();
        confirmation.ask(true, askSummary);
        i = payable(ctx, id, amount);
        lockForWrite(i, "document");
        try {
            if (!Payments.add(i, amount, Args.toDate(date), note == null ? "" : note)) {
                throw new ToolException(ToolException.Reason.FAILED, "The payment could not be recorded.");
            }
        } finally {
            i.release();
        }
        Item result = load(ctx, id, Item.class, "document");
        ObjectNode after = document(result);
        recordTx("record_payment", askSummary, "document", typeName(type), result.__getIDS(), s(result.__getCnumber()), before, after);
        onChanged.accept(result);
        return after;
    }

    private static Item payable(Context ctx, int id, BigDecimal amount) throws ToolException {
        Item i = editable(ctx, id, Item.class, "document");
        if (i.__getIntstatus() == Item.STATUS_CANCELLED || i.__getIntstatus() == Item.STATUS_PAID) {
            throw ToolException.conflict(s(i.__getCnumber()) + " is " + status(i.__getIntstatus()) + " already.");
        }
        BigDecimal open = Payments.open(i);
        if (amount.compareTo(open) > 0) {
            throw ToolException.conflict("Only " + open.toPlainString() + " is open on " + s(i.__getCnumber())
                    + ". An overpayment has to be recorded by the user in YaBS.");
        }
        return i;
    }

    // ------------------------------------------------------------------ helpers
    private interface Mapper {

        ObjectNode map(DatabaseObject o);
    }

    private static ObjectNode page(Args a, Context c, QueryCriteria2 q, Mapper m) throws Exception {
        right(c, MPSecurityManager.VIEW);
        Integer limit = a.integer("limit", 1, MAX_PAGE);
        Integer offset = a.integer("offset", 0, Integer.MAX_VALUE);
        int from = offset == null ? 0 : offset;
        int max = limit == null ? 20 : limit;
        List<Integer> ids = ids(c, q);
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("total", ids.size());
        n.put("offset", from);
        ArrayNode r = n.putArray("results");
        if (from < ids.size()) {
            for (DatabaseObject o : objects(c, ids.subList(from, (int) Math.min(ids.size(), (long) from + max)))) {
                r.add(m.map(o));
            }
        }
        return n;
    }

    private static QueryCriteria2 like(Context c, String text, String... columns) {
        QueryCriteria2 q = new QueryCriteria2();
        if (!blank(text)) {
            List<QueryParameter> l = new ArrayList<QueryParameter>();
            for (String col : columns) {
                l.add(new QueryParameter(c, col, text, QueryParameter.LIKE));
            }
            q.or(l);
        }
        return q;
    }

    /**
     * @return the ids, the newest first (with the group rights of the user)
     */
    private static List<Integer> ids(Context c, QueryCriteria2 q) {
        try {
            List<Integer> l = new ArrayList<Integer>(QueryHandler.instanceOf().clone(c).selectIds(q));
            l.sort(java.util.Comparator.reverseOrder());
            return l;
        } catch (NodataFoundException e) {
            return new ArrayList<Integer>();
        }
    }

    private static List<DatabaseObject> objects(Context c, List<Integer> ids) {
        if (ids.isEmpty()) {
            return new ArrayList<DatabaseObject>();
        }
        try {
            List<DatabaseObject> l = new ArrayList<DatabaseObject>(DatabaseObject.<DatabaseObject>getObjects(c, ids));
            l.sort((x, y) -> Integer.compare(y.__getIDS(), x.__getIDS()));
            return l;
        } catch (NodataFoundException e) {
            return new ArrayList<DatabaseObject>();
        }
    }

    /**
     * Loads a record as it is in the database; only of this kind, not in the
     * trash, and only if the group rights of the user include it
     */
    private static <T extends DatabaseObject> T load(Context c, int id, Class<T> type, String what) throws ToolException {
        right(c, MPSecurityManager.VIEW);
        QueryCriteria2 q = new QueryCriteria2();
        q.and(new QueryParameter(c, "ids", id, QueryParameter.EQUALS));
        if (!ids(c, q).isEmpty()) {
            DatabaseObject.uncacheObject(c, id);
            try {
                DatabaseObject o = DatabaseObject.getObject(c, id);
                if (type.isInstance(o)) {
                    return type.cast(o);
                }
            } catch (NodataFoundException e) {
                //gone meanwhile
            }
        }
        throw new ToolException(ToolException.Reason.NOT_FOUND, "There is no " + what + " with the id " + id
                + (type == Item.class ? " of this type." : "."));
    }

    /**
     * Loads a record to change it: not while somebody has it open
     */
    private static <T extends DatabaseObject> T editable(Context c, int id, Class<T> type, String what) throws ToolException {
        T o = load(c, id, type, what);
        DatabaseObjectLock.Holder h = DatabaseObjectLock.lockedByOther(o);
        if (h != null) {
            throw ToolException.conflict("The " + what + " is open at another computer (" + h.display() + "). Try again later.");
        }
        String key = c.getDbIdentity() + "@" + id + "#";
        synchronized (DatabaseObjectLock.lockedObjects) {
            for (String k : DatabaseObjectLock.lockedObjects.keySet()) {
                if (k.startsWith(key)) {
                    throw ToolException.conflict("The " + what + " is open in YaBS. The user has to save it and close its tab first.");
                }
            }
        }
        return o;
    }

    private static void lockForWrite(DatabaseObject o, String what) throws ToolException {
        if (!o.lock()) {
            throw ToolException.conflict("The " + what + " is currently locked in YaBS. Try again after closing it.");
        }
    }

    /**
     * Resolves the net unit price for a product and customer, consulting active
     * price-list plugins ({@code ExtensionManager.customerPrices}) when
     * available and falling back to the product's own quantity tiers.
     */
    @SuppressWarnings("unchecked")
    private static BigDecimal customerPrice(Product product, Contact customer, BigDecimal quantity) {
        BigDecimal base = product.findPriceFor(quantity);
        if (customer == null || customer.__getIDS() <= 0) {
            return base;
        }
        ExtensionManager em = ExtensionManager.instanceOrNull();
        if (em == null) {
            return base;
        }
        try {
            java.lang.reflect.Method m = em.getClass().getMethod("customerPrices", Product.class, int.class, Date.class);
            Map<BigDecimal, BigDecimal> prices = (Map<BigDecimal, BigDecimal>) m.invoke(em, product, customer.__getIDS(), new Date());
            if (prices != null && !prices.isEmpty()) {
                List<BigDecimal[]> tiers = new ArrayList<BigDecimal[]>();
                for (Map.Entry<BigDecimal, BigDecimal> e : prices.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        tiers.add(new BigDecimal[]{e.getKey(), e.getValue()});
                    }
                }
                return Product.priceFor(tiers, quantity, base);
            }
        } catch (NoSuchMethodException ignored) {
            // Core version without PriceProvider
        } catch (Exception e) {
            mpv5.logging.Log.Debug(AgentService.class, e);
        }
        return base;
    }

    private static void right(Context c, int action) throws ToolException {
        if (!MPSecurityManager.check(c, action)) {
            throw new ToolException(ToolException.Reason.FORBIDDEN, "The user signed in to YaBS has no right for this ("
                    + MPSecurityManager.getActionName(action) + ").");
        }
    }

    private static void save(DatabaseObject o, String what) throws ToolException {
        int id = o.__getIDS();
        boolean ok = o.save();
        if (!ok) {
            //the changed object must not stay in the cache
            DatabaseObject.uncacheObject(o.getContext(), id);
        }
        saved(ok, what);
    }

    private static void saved(boolean ok, String what) throws ToolException {
        if (!ok) {
            throw ToolException.conflict(what + " was not saved: YaBS or one of its plugins (e.g. GoBD) refused it. "
                    + "The reason is in the message list of YaBS.");
        }
    }

    private static int group() {
        int g = User.getCurrentUser().__getGroupsids();
        return g > 0 ? g : 1;
    }

    private static String oneOf(Args a, String name, String[] values, String fallback) throws ToolException {
        String v = a.text(name, 50);
        if (v == null && fallback != null) {
            return fallback;
        }
        for (String x : values) {
            if (x.equals(v)) {
                return x;
            }
        }
        throw ToolException.invalid(name + " must be one of: " + String.join(", ", values) + ".");
    }

    /**
     * The given simple fields with their old value, for the confirmation
     */
    private String changes(ObjectNode before, Args a) {
        StringBuilder b = new StringBuilder();
        before.fieldNames().forEachRemaining(k -> {
            if (a.has(k) && !k.endsWith("_id") && !k.equals("type") || k.equals("vat_id") && a.has(k)) {
                b.append("  ").append(tr("field." + k)).append(": ").append(value(before.path(k))).append(" \u2192 ")
                        .append(value(a.raw(k))).append('\n');
            }
        });
        return b.toString();
    }

    /**
     * The given fields of a new document, for the confirmation
     */
    private String given(Args a, String... fields) {
        StringBuilder b = new StringBuilder();
        for (String k : fields) {
            if (a.has(k)) {
                b.append("  ").append(tr("field." + k)).append(": ").append(value(a.raw(k))).append('\n');
            }
        }
        return b.toString();
    }

    private String value(com.fasterxml.jackson.databind.JsonNode n) {
        return n.isBoolean() ? tr(n.asBoolean() ? "ask.yes" : "ask.no") : oneLine(n.asText());
    }

    private String kind(int type) {
        return tr("type." + typeName(type));
    }

    private String tr(String key, Object... args) {
        return confirmation.tr(key, args);
    }

    private String lines(ObjectNode n) {
        StringBuilder b = new StringBuilder();
        n.fieldNames().forEachRemaining(k -> {
            String v = n.get(k).asText();
            if (!v.isEmpty() && !k.endsWith("_id") || k.equals("vat_id") && !v.isEmpty()) {
                b.append("  ").append(tr("field." + k)).append(": ").append(value(n.get(k))).append('\n');
            }
        });
        return b.toString();
    }

    /**
     * In one line: a value can not look like further lines of the confirmation
     */
    private static String oneLine(String s) {
        return s(s).replaceAll("[\\s\\p{Cntrl}\\p{Cf}\u2028\u2029]+", " ").trim();
    }

    private static boolean same(String a, String b) {
        return !blank(a) && !blank(b) && Objects.equals(a.trim().toLowerCase(java.util.Locale.ROOT), b.trim().toLowerCase(java.util.Locale.ROOT));
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String s(String s) {
        return s == null || "null".equals(s) ? "" : s.trim();
    }

    private static String day(Date d) {
        return d == null || d.getTime() <= 0 ? "" : new SimpleDateFormat("yyyy-MM-dd").format(d);
    }

    private static BigDecimal money(BigDecimal b) {
        return (b == null ? BigDecimal.ZERO : b).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal plain(BigDecimal b) {
        if (b == null || b.signum() == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal x = b.stripTrailingZeros();
        return x.scale() < 0 ? x.setScale(0) : x;
    }

    // ------------------------------------------------------------------ rollback
    String rollback(AgentJournal.Entry e) throws Exception {
        switch (e.tool) {
            case "update_contact":
                return rollbackUpdateContact(e);
            case "update_product":
                return rollbackUpdateProduct(e);
            case "update_document":
                return rollbackUpdateDocument(e);
            case "create_contact":
                return rollbackCreateContact(e);
            case "create_product":
                return rollbackCreateProduct(e);
            case "create_document":
                return rollbackCreateDocument(e);
            case "convert_document":
                return rollbackConvertDocument(e);
            default:
                throw ToolException.conflict("This action (" + e.tool + ") cannot be rolled back automatically.");
        }
    }

    private String rollbackUpdateContact(AgentJournal.Entry e) throws Exception {
        Context ctx = Context.getContact();
        right(ctx, MPSecurityManager.EDIT);
        Contact c = editable(ctx, e.targetId, Contact.class, "contact");
        ensureUnchanged(contact(c), e.after, "contact");
        lockForWrite(c, "contact");
        try {
            ObjectNode b = e.before;
            c.setCname(b.path("last_name").asText(""));
            c.setPrename(b.path("first_name").asText(""));
            String company = b.path("company").asText("");
            c.setCompany(company);
            c.setisCompany(!company.isEmpty());
            c.setStreet(b.path("street").asText(""));
            c.setZip(b.path("zip").asText(""));
            c.setCity(b.path("city").asText(""));
            c.setCountry(b.path("country").asText(""));
            c.setMailaddress(b.path("email").asText(""));
            c.setMainphone(b.path("phone").asText(""));
            c.setMobilephone(b.path("mobile").asText(""));
            c.setWebsite(b.path("website").asText(""));
            c.settaxnumber(b.path("vat_id").asText(""));
            c.setPayterm(b.path("payment_term_days").asInt(0));
            c.setisCustomer(b.path("is_customer").asBoolean(true));
            c.setisSupplier(b.path("is_supplier").asBoolean(false));
            save(c, "The contact");
        } finally {
            c.release();
        }
        Contact result = load(ctx, e.targetId, Contact.class, "contact");
        historyEntry(ctx, result.__getIDS(), "rollback update_contact " + e.txId + " " + s(result.__getCNumber()));
        onChanged.accept(result);
        return "Restored contact " + s(result.__getCNumber()) + ".";
    }

    private String rollbackUpdateProduct(AgentJournal.Entry e) throws Exception {
        Context ctx = Context.getProduct();
        right(ctx, MPSecurityManager.EDIT);
        Product p = editable(ctx, e.targetId, Product.class, "product");
        ensureUnchanged(product(p), e.after, "product");
        lockForWrite(p, "product");
        try {
            ObjectNode b = e.before;
            p.setCname(b.path("name").asText(""));
            p.setDescription(b.path("description").asText(""));
            p.setExternalnetvalue(decimalOrZero(b, "price_net"));
            p.setInternalnetvalue(decimalOrZero(b, "cost_net"));
            BigDecimal vat = decimalOrZero(b, "vat_rate");
            Tax t = Tax.forRate(vat, Tax.all(), p.__getTaxids());
            if (t != null) {
                p.setTaxids(t.__getIDS());
            }
            p.setMeasure(b.path("unit").asText(""));
            p.setEan(b.path("ean").asText(""));
            p.setDefaultimage(b.path("default_image").asText(""));
            save(p, "The product");
        } finally {
            p.release();
        }
        Product result = load(ctx, e.targetId, Product.class, "product");
        historyEntry(ctx, result.__getIDS(), "rollback update_product " + e.txId + " " + s(result.__getCnumber()));
        onChanged.accept(result);
        return "Restored product " + s(result.__getCnumber()) + ".";
    }

    private String rollbackUpdateDocument(AgentJournal.Entry e) throws Exception {
        int type = type(e.documentType);
        Context ctx = ItemService.contextOf(type);
        right(ctx, MPSecurityManager.EDIT);
        refuseAutomaticFiles(type);
        Item i = changeable(ctx, e.targetId);
        ensureUnchanged(document(i), e.after, "document");
        ObjectNode b = e.before;
        List<SubItem> prevPositions = positionsFromSnapshot(b.path("positions"), i.getContact());
        if (!prevPositions.isEmpty()) {
            refuseStockChange(type, positions(i));
            refuseStockChange(type, prevPositions);
        }
        lockForWrite(i, "document");
        try {
            i.setCname(b.path("title").asText(""));
            i.setDescription(b.path("text").asText(""));
            String service = b.path("service_date").asText("");
            if (!service.isEmpty()) {
                i.setDatetodo(Args.toDate(LocalDate.parse(service)));
            }
            String due = b.path("due_date").asText("");
            if (!due.isEmpty()) {
                i.setDateend(Args.toDate(LocalDate.parse(due)));
            }
            save(i, "The document");
            if (!prevPositions.isEmpty() || b.path("positions").isArray()) {
                List<SubItem> old = positions(i);
                store(i, prevPositions);
                for (SubItem s : old) {
                    if (!s.delete()) {
                        throw new ToolException(ToolException.Reason.FAILED,
                                "Current positions of " + s(i.__getCnumber()) + " could not be removed during rollback. Check the document in YaBS.");
                    }
                }
            }
            ItemService.updateTotals(i);
        } finally {
            i.release();
        }
        Item result = load(ctx, e.targetId, Item.class, "document");
        historyEntry(ctx, result.__getIDS(), "rollback update_document " + e.txId + " " + s(result.__getCnumber()));
        onChanged.accept(result);
        return "Restored " + e.documentType + " " + s(result.__getCnumber()) + ".";
    }

    private String rollbackCreateContact(AgentJournal.Entry e) throws Exception {
        Context ctx = Context.getContact();
        right(ctx, MPSecurityManager.CREATE_OR_DELETE);
        Contact c = editable(ctx, e.targetId, Contact.class, "contact");
        ensureUnchanged(contact(c), e.after, "contact");
        lockForWrite(c, "contact");
        try {
            if (!c.delete()) {
                throw ToolException.conflict("Contact " + s(c.__getCNumber())
                        + " could not be deleted (it may already be referenced by documents).");
            }
        } finally {
            c.release();
        }
        historyEntry(ctx, e.targetId, "rollback create_contact " + e.txId + " " + e.targetNumber);
        return "Deleted contact " + e.targetNumber + ".";
    }

    private String rollbackCreateProduct(AgentJournal.Entry e) throws Exception {
        Context ctx = Context.getProduct();
        right(ctx, MPSecurityManager.CREATE_OR_DELETE);
        Product p = editable(ctx, e.targetId, Product.class, "product");
        ensureUnchanged(product(p), e.after, "product");
        lockForWrite(p, "product");
        try {
            if (!p.delete()) {
                throw ToolException.conflict("Product " + s(p.__getCnumber())
                        + " could not be deleted (it may already be referenced by documents).");
            }
        } finally {
            p.release();
        }
        historyEntry(ctx, e.targetId, "rollback create_product " + e.txId + " " + e.targetNumber);
        return "Deleted product " + e.targetNumber + ".";
    }

    private String rollbackCreateDocument(AgentJournal.Entry e) throws Exception {
        int type = type(e.documentType);
        Context ctx = ItemService.contextOf(type);
        right(ctx, MPSecurityManager.EDIT);
        Item i = changeable(ctx, e.targetId);
        lockForWrite(i, "document");
        try {
            // GoBD-safe: cancel instead of hard-deleting so sequential numbers leave no unlogged gap.
            i.setIntstatus(Item.STATUS_CANCELLED);
            save(i, "The document");
        } finally {
            i.release();
        }
        Item result = load(ctx, e.targetId, Item.class, "document");
        historyEntry(ctx, result.__getIDS(), "rollback create_document (cancelled) " + e.txId + " " + s(result.__getCnumber()));
        onChanged.accept(result);
        return "Cancelled " + e.documentType + " " + s(result.__getCnumber()) + " (number preserved for GoBD).";
    }

    private String rollbackConvertDocument(AgentJournal.Entry e) throws Exception {
        int toType = type(e.documentType);
        Context toCtx = ItemService.contextOf(toType);
        right(toCtx, MPSecurityManager.EDIT);
        Item target = changeable(toCtx, e.targetId);
        lockForWrite(target, "document");
        try {
            target.setIntstatus(Item.STATUS_CANCELLED);
            save(target, "The document");
        } finally {
            target.release();
        }
        historyEntry(toCtx, target.__getIDS(), "rollback convert_document (cancelled) " + e.txId + " " + s(target.__getCnumber()));
        onChanged.accept(load(toCtx, e.targetId, Item.class, "document"));

        ObjectNode b = e.before;
        if (b != null && b.has("source_id") && b.has("source_type")) {
            int sourceId = b.path("source_id").asInt(0);
            int sourceType = type(b.path("source_type").asText("offer"));
            int sourceStatus = b.path("source_status").asInt(Item.STATUS_QUEUED);
            Context sourceCtx = ItemService.contextOf(sourceType);
            Item source = editable(sourceCtx, sourceId, Item.class, "document");
            if (source.__getIntstatus() == Item.STATUS_FINISHED && ExtensionManager.instance().lockedDocument(source) == null) {
                lockForWrite(source, "document");
                try {
                    source.setIntstatus(sourceStatus);
                    save(source, "The source document");
                } finally {
                    source.release();
                }
                historyEntry(sourceCtx, sourceId, "rollback convert_document (reopened) " + e.txId + " " + s(source.__getCnumber()));
                onChanged.accept(load(sourceCtx, sourceId, Item.class, "document"));
                return "Cancelled " + e.documentType + " " + s(target.__getCnumber())
                        + " and reopened " + b.path("source_type").asText() + " " + s(source.__getCnumber()) + ".";
            }
        }
        return "Cancelled " + e.documentType + " " + s(target.__getCnumber()) + " (number preserved for GoBD).";
    }

    private static void ensureUnchanged(ObjectNode current, ObjectNode expected, String what) throws ToolException {
        if (expected == null) {
            return;
        }
        ArrayNode diff = AgentJournal.computeDiff(expected, current);
        if (!diff.isEmpty()) {
            throw ToolException.conflict("The " + what + " was modified after this AI transaction. Refusing automatic rollback to avoid overwriting newer changes.");
        }
    }

    private static List<SubItem> positionsFromSnapshot(JsonNode positionsNode, Contact customer) throws Exception {
        if (positionsNode == null || !positionsNode.isArray() || positionsNode.isEmpty()) {
            return new ArrayList<SubItem>();
        }
        ObjectNode wrapper = Schemas.JSON.createObjectNode();
        ArrayNode arr = wrapper.putArray("positions");
        for (JsonNode p : positionsNode) {
            ObjectNode copy = arr.addObject();
            for (String f : new String[]{"product_id", "description", "quantity", "unit", "unit_price_net", "vat_rate", "discount_percent"}) {
                if (p.has(f) && !p.get(f).isNull()) {
                    copy.set(f, p.get(f));
                }
            }
        }
        return newPositions(new Args(wrapper, ""), customer);
    }

    private static BigDecimal decimalOrZero(ObjectNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? BigDecimal.ZERO : v.decimalValue();
    }

    private static void historyEntry(Context c, int id, String msg) {
        User u = User.getCurrentUser();
        String userName = u == null ? "" : u.__getCname();
        int groupId = u != null && u.__getGroupsids() > 0 ? u.__getGroupsids() : 1;
        QueryHandler.instanceOf().clone(Context.getHistory())
                .insertHistoryItem("AI agent: " + msg, userName, c.getDbIdentity(), id, groupId);
    }
}
