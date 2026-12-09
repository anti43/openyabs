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
package org.openyabs.demodaten;

import java.io.File;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryData;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.MailMessage;
import mpv5.db.objects.Product;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.User;
import mpv5.db.objects.ValueProperty;
import mpv5.logging.Log;
import mpv5.utils.date.DateConverter;
import mpv5.utils.export.EInvoiceDelivery;

/**
 * Demo data for trying YaBS, presentations, screenshots and screen recordings:
 * customers and a supplier, products with product images, a service, paid
 * invoices with the e-invoice (ZUGFeRD) delivery for one customer, an offer,
 * expenses, a mail template and - if not set yet - the company info and the
 * sender address. German or English data.
 */
public final class DemoData {

    /**
     * Number of the first demo product; if it exists, the demo data were
     * created already
     */
    public static final String MARKER_PRODUCT = "ART-1001";

    /**
     * What was created
     */
    public static final class Result {

        public final List<Contact> contacts = new ArrayList<Contact>();
        public final List<Product> products = new ArrayList<Product>();
        public final List<Item> invoices = new ArrayList<Item>();
        public Item offer;
        /**
         * the latest invoice, to the customer with e-invoice (ZUGFeRD) delivery
         */
        public Item main;
        public int expenses;

        /**
         * @return the latest demo invoice (customer with ZUGFeRD delivery)
         */
        public Item mainInvoice() {
            return main;
        }
    }

    private final boolean de;

    /**
     * @param german German names and texts, otherwise English
     */
    public DemoData(boolean german) {
        this.de = german;
    }

    private String t(String german, String english) {
        return de ? german : english;
    }

    /**
     * @return true if the demo data exist already (product {@link #MARKER_PRODUCT})
     */
    public static boolean exists() {
        try {
            Object[][] r = QueryHandler.instanceOf().clone(Context.getProduct())
                    .select("ids", new String[]{"cnumber", MARKER_PRODUCT, "'"});
            return r != null && r.length > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Creates the demo data (all of it, also if some exist already)
     *
     * @return what was created
     * @throws Exception
     */
    public Result create() throws Exception {
        Result r = new Result();
        company();
        mailTemplate();

        Contact muster = contact(r, "Mustermann", "Erika", "Dr.", "Muster GmbH", t("Einkauf", "Purchasing"),
                "Neue Straße 5", "10115", "Berlin", "Germany", "030 123456", "0170 1234567", "erika@muster.de",
                "www.muster.de", "DE123456789", false);
        Contact helvetia = contact(r, "Keller", "Urs", "", "Helvetia Precision AG", t("Technik", "Engineering"),
                "Bahnhofstrasse 21", "8001", "Zürich", "Switzerland", "+41 44 1234567", "", "einkauf@helvetia-precision.ch",
                "www.helvetia-precision.ch", "CHE-123.456.789 MWST", true);
        Contact alpen = contact(r, "Huber", "Anna", "", "Alpen Metallbau GmbH", t("Einkauf", "Purchasing"),
                "Industriestraße 7", "80331", "München", "Germany", "089 765432", "", "anna.huber@alpen-metallbau.de",
                "www.alpen-metallbau.de", "DE811223344", false);
        Contact supplier = contact(r, "Schmidt", "Paul", "", t("Elektro Großhandel Nord", "Northern Electrical Wholesale"), "",
                "Lagerweg 3", "22113", "Hamburg", "Germany", "040 445566", "", "info@eg-nord.de", "", "DE999888777", true);
        supplier.setisCustomer(false);
        supplier.setisSupplier(true);
        supplier.save(true);
        this.supplier = supplier;
        //invoices to this customer are sent as e-invoice (ZUGFeRD: PDF with the XML inside)
        ValueProperty.addOrUpdateProperty(EInvoiceDelivery.KEY, EInvoiceDelivery.ZUGFERD.name(), muster);

        Product sensor = product(r, MARKER_PRODUCT, t("Industrie-Sensor Pro X2", "Industrial Sensor Pro X2"),
                t("Präzisions-Temperatursensor IP67 mit Modbus-RTU-Schnittstelle, Messbereich -40 bis +125 °C",
                        "Precision temperature sensor IP67 with Modbus RTU interface, range -40 to +125 °C"),
                t("Stk", "pcs"), "82.00", "149.00", "4006381333931", "SENS-X2-IP67", Product.TYPE_PRODUCT, "sensor-pro-x2.png");
        Product cartridge = product(r, "ART-1002", t("Druckerpatrone schwarz XL", "Printer cartridge black XL"),
                t("Original-Tintenpatrone hohe Reichweite (2.500 Seiten)", "Original ink cartridge, high yield (2,500 pages)"),
                t("Stk", "pcs"), "14.50", "29.90", "4006381333948", "INK-BK-XL", Product.TYPE_PRODUCT, "druckerpatrone-xl.png");
        Product service = product(r, "DL-2001", t("Beratung & Inbetriebnahme", "Consulting & commissioning"),
                t("Vor-Ort-Einrichtung, Kalibrierung und Einweisung des Teams", "On-site setup, calibration and team training"),
                t("Std", "h"), "0.00", "95.00", "", "", Product.TYPE_SERVICE, "beratung.png");

        Contact stadtwerke = contact(r, "Brandt", "Jana", "", "Stadtwerke Lüneburg", t("Netzbetrieb", "Grid operations"),
                "Am Sande 1", "21335", "Lüneburg", "Germany", "04131 123450", "", "j.brandt@stadtwerke-lueneburg.de",
                "www.stadtwerke-lueneburg.de", "DE118765432", false);
        Contact brauhaus = contact(r, "Vogt", "Lars", "", "Brauhaus Elbtal GmbH", t("Produktion", "Production"),
                "Elbuferweg 9", "01067", "Dresden", "Germany", "0351 445566", "", "technik@brauhaus-elbtal.de",
                "www.brauhaus-elbtal.de", "DE140998877", true);

        //a year of business: one invoice per month (paid), the storage rent as expense
        Contact[] customers = {helvetia, alpen, stadtwerke, brauhaus};
        int expenseNumber = 1;
        for (int monthsAgo = 11; monthsAgo >= 1; monthsAgo--) {
            Date date = monthsAgo(monthsAgo, 6 + (monthsAgo * 5) % 18);
            Contact c = customers[monthsAgo % customers.length];
            Object[][] lines = monthsAgo % 3 == 0
                    ? new Object[][]{{sensor, String.valueOf(4 + monthsAgo % 5)}, {service, String.valueOf(2 + monthsAgo % 4)}}
                    : monthsAgo % 3 == 1
                    ? new Object[][]{{sensor, String.valueOf(6 + monthsAgo % 7)}}
                    : new Object[][]{{cartridge, String.valueOf(10 + monthsAgo)}, {service, String.valueOf(3 + monthsAgo % 3)}};
            Item i = document(Item.TYPE_INVOICE, c, date, plus(date, -7), lines);
            r.invoices.add(i);
            paid(i, plus(date, 9 + monthsAgo % 8));
            expense(t("Lagermiete", "Storage rent"), "A-" + year(date) + "-" + String.format("%03d", expenseNumber++),
                    "450.00", "19", monthsAgo(monthsAgo, 3));
        }

        //the latest documents: the invoice to the e-invoice customer is the one to show
        Date today = today();
        r.main = document(Item.TYPE_INVOICE, muster, plus(today, -14), plus(today, -26),
                new Object[][]{{sensor, "4"}, {cartridge, "5"}, {service, "3"}});
        r.invoices.add(r.main);
        paid(r.main, plus(today, -11));
        Item h = document(Item.TYPE_INVOICE, helvetia, plus(today, -21), plus(today, -29), new Object[][]{{sensor, "6"}});
        r.invoices.add(h);
        paid(h, plus(today, -13));
        Item a = document(Item.TYPE_INVOICE, alpen, plus(today, -19), plus(today, -27), new Object[][]{{sensor, "10"}});
        r.invoices.add(a);
        paid(a, plus(today, -9));
        r.offer = document(Item.TYPE_OFFER, muster, plus(today, -7), plus(today, -7), new Object[][]{{sensor, "12"}, {service, "6"}});

        expense(t("Büromaterial", "Office supplies"), "A-" + year(today) + "-" + String.format("%03d", expenseNumber++),
                "185.00", "19", plus(today, -34));
        expense(t("Kalibrierung Messgeräte", "Calibration of equipment"), "A-" + year(today) + "-" + String.format("%03d", expenseNumber++),
                "420.00", "19", plus(today, -27));
        expense(t("Fachliteratur", "Technical literature"), "A-" + year(today) + "-" + String.format("%03d", expenseNumber++),
                "64.00", "7", plus(today, -49));
        r.expenses = expenseNumber - 1;
        return r;
    }

    private static Date today() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTime();
    }

    private static Date plus(Date d, int days) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.add(Calendar.DAY_OF_MONTH, days);
        return c.getTime();
    }

    /**
     * @return the given day of the month some months ago
     */
    private static Date monthsAgo(int months, int dayOfMonth) {
        Calendar c = Calendar.getInstance();
        c.setTime(today());
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.add(Calendar.MONTH, -months);
        c.set(Calendar.DAY_OF_MONTH, Math.min(dayOfMonth, c.getActualMaximum(Calendar.DAY_OF_MONTH)));
        return c.getTime();
    }

    private static int year(Date d) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        return c.get(Calendar.YEAR);
    }

    /**
     * The company info (seller of the e-invoices), only if none is set
     */
    private void company() {
        String business = mpv5.globals.CompanyInfo.getProperty("business");
        if (business != null && !business.trim().isEmpty() && !"null".equals(business)) {
            return;
        }
        Map<String, String> c = new LinkedHashMap<String, String>();
        c.put("business", "Nordlicht Messtechnik GmbH");
        c.put("firstname", "Jonas");
        c.put("name", "Berger");
        c.put("street", t("Hafenstraße 12", "Hafenstrasse 12"));
        c.put("zip", "20457");
        c.put("city", "Hamburg");
        c.put("country", t("Deutschland", "Germany"));
        c.put("phone", "+49 40 9876543");
        c.put("email", "rechnung@nordlicht-messtechnik.de");
        c.put("taxnumber", "22/815/08154");
        c.put("account1", "DE298765432");
        c.put("account", "DE02 1203 0000 0000 2020 51");
        c.put("banknumber", "BYLADEM1001");
        c.put("bankname", "Hamburger Sparkasse");
        for (Map.Entry<String, String> e : c.entrySet()) {
            mpv5.globals.CompanyInfo.setProperty(e.getKey(), e.getValue());
        }
        mpv5.globals.CompanyInfo.save();
        User u = User.getCurrentUser();
        if (u.__getMail() == null || u.__getMail().trim().isEmpty()) {
            u.setMail(c.get("email"));
            u.save(true);
        }
    }

    private void mailTemplate() {
        MailMessage m = new MailMessage();
        m.setCname(t("Ihre Rechnung [item.cnumber]", "Your invoice [item.cnumber]"));
        m.setDescription(t(
                "Guten Tag,\n\nanbei erhalten Sie unsere Rechnung [item.cnumber] als E-Rechnung (ZUGFeRD, EN 16931).\n"
                + "Die PDF-Datei enthält die strukturierten Rechnungsdaten (XML) und kann direkt in Ihre Buchhaltung übernommen werden.\n\n"
                + "Vielen Dank für Ihren Auftrag!\n\nMit freundlichen Grüßen\nNordlicht Messtechnik GmbH",
                "Hello,\n\nplease find attached our invoice [item.cnumber] as e-invoice (ZUGFeRD, EN 16931).\n"
                + "The PDF contains the structured invoice data (XML) and can be imported directly into your accounting.\n\n"
                + "Thank you for your order!\n\nKind regards\nNordlicht Messtechnik GmbH"));
        m.setUsersids(User.getCurrentUser().__getIDS());
        m.setDateadded(new Date());
        m.save(true);
    }

    private Contact contact(Result r, String name, String prename, String title, String company, String department,
            String street, String zip, String city, String country, String phone, String mobile, String mail, String web,
            String vatId, boolean male) throws Exception {
        Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
        c.setCname(name);
        c.setPrename(prename);
        c.setTitle(title);
        c.setCompany(company);
        c.setDepartment(department);
        c.setStreet(street);
        c.setZip(zip);
        c.setCity(city);
        c.setCountry(country);
        c.setMainphone(phone);
        c.setMobilephone(mobile);
        c.setMailaddress(mail);
        c.setWebsite(web);
        c.settaxnumber(vatId);
        c.setisMale(male);
        c.setisCustomer(true);
        c.setisCompany(true);
        c.setisEnabled(true);
        c.setDateadded(monthsAgo(12, 2));
        check(c.save(true), name);
        c.setDateadded(monthsAgo(12, 2));
        c.save(true);
        r.contacts.add(c);
        return c;
    }

    private Contact supplier;

    private Product product(Result r, String number, String name, String description, String measure, String cost,
            String price, String ean, String reference, int type, String image) throws Exception {
        Product p = (Product) DatabaseObject.getObject(Context.getProduct());
        p.setCname(name);
        p.setCnumber(number);
        p.setDescription(description);
        p.setMeasure(measure);
        p.setInternalnetvalue(new BigDecimal(cost));
        p.setExternalnetvalue(new BigDecimal(price));
        p.setEan(ean);
        p.setReference(reference);
        p.setInttype(type);
        int tax = mpv5.db.objects.Tax.getTaxId(new BigDecimal("19"));
        if (tax > 0) {
            p.setTaxids(tax);
        }
        if (supplier != null && type == Product.TYPE_PRODUCT) {
            p.setSuppliersids(supplier.__getIDS());
        }
        p.setStockvalue(new BigDecimal("40"));
        p.setDateadded(monthsAgo(12, 2));
        check(p.save(true), name);
        String file = productImage(p, image);
        if (file != null) {
            p.setDefaultimage(file);
        }
        p.setDateadded(monthsAgo(12, 2));
        p.save(true);
        r.products.add(p);
        return p;
    }

    /**
     * Stores the bundled image as file of the product (synchronously)
     *
     * @return the file name in the database, null on failure
     */
    private String productImage(Product p, String image) {
        try (InputStream in = DemoData.class.getResourceAsStream("images/" + image)) {
            if (in == null) {
                return null;
            }
            File dir = Files.createTempDirectory("yabs-demo").toFile();
            File f = new File(dir, image);
            Files.copy(in, f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            String name = QueryHandler.instanceOf().clone(Context.getFiles()).insertFile(f);
            QueryData x = new QueryData();
            x.add("cname", image);
            x.add("filename", name);
            x.add("description", p.__getCname());
            x.add("dateadded", DateConverter.getTodayDBDate());
            x.add("productsids", p.__getIDS());
            x.add("intaddedby", User.getCurrentUser().__getIDS());
            x.add("intsize", f.length());
            x.add("mimetype", "png");
            QueryHandler.instanceOf().clone(Context.getFilesToProducts()).insert(x, null);
            f.delete();
            dir.delete();
            return name;
        } catch (Exception e) {
            Log.Debug(DemoData.class, e);
            return null;
        }
    }

    private Item document(int type, Contact c, Date date, Date serviceDate, Object[][] lines) throws Exception {
        Context ctx = type == Item.TYPE_OFFER ? Context.getOffer() : Context.getInvoice();
        Item doc = (Item) DatabaseObject.getObject(ctx);
        doc.setContactsids(c.__getIDS());
        doc.setCname(c.__getCompany());
        doc.setInttype(type);
        doc.setDateadded(date);
        doc.setDatetodo(serviceDate);
        doc.setDateend(date);
        doc.setAccountsids(1);
        doc.setIntstatus(Item.STATUS_FINISHED);
        check(doc.save(true), "document");
        //a new record gets today as date on its first save; named like its number
        doc.setDateadded(date);
        doc.setCname(doc.__getCnumber());
        check(doc.save(true), "document");
        int i = 1;
        for (Object[] l : lines) {
            Product p = (Product) l[0];
            SubItem s = new SubItem();
            s.setItemsids(doc.__getIDS());
            s.setOriginalproductsids(p.__getIDS());
            s.setCname(p.__getCname());
            s.setDescription(p.__getCname() + " – " + p.__getDescription());
            s.setMeasure(p.__getMeasure());
            s.setQuantityvalue(new BigDecimal((String) l[1]));
            s.setCountvalue(new BigDecimal(i));
            s.setExternalvalue(p.__getExternalnetvalue());
            s.setInternalvalue(p.__getInternalnetvalue());
            s.setTaxpercentvalue(new BigDecimal("19"));
            s.setOrdernr(i);
            s.setDateadded(date);
            check(s.save(true), "position");
            i++;
        }
        mpv5.handler.ItemService.updateTotals(doc);
        return (Item) DatabaseObject.getObject(ctx, doc.__getIDS());
    }

    private void paid(Item invoice, Date date) throws Exception {
        Item i = (Item) DatabaseObject.getObject(Context.getInvoice(), invoice.__getIDS());
        BigDecimal open = mpv5.handler.Payments.open(i);
        check(mpv5.handler.Payments.add(i, open, date, t("Überweisung", "Bank transfer")), "payment");
    }

    private void expense(String name, String number, String net, String tax, Date date) throws Exception {
        mpv5.db.objects.Expense e = (mpv5.db.objects.Expense) DatabaseObject.getObject(Context.getExpense());
        BigDecimal n = new BigDecimal(net);
        BigDecimal rate = new BigDecimal(tax);
        e.setCname(name);
        e.setCnumber(number);
        e.setNetvalue(n);
        e.setTaxpercentvalue(rate);
        e.setBrutvalue(n.add(n.multiply(rate).movePointLeft(2)).setScale(2, RoundingMode.HALF_UP));
        e.setAccountsids(1);
        e.setDateadded(date);
        e.setDateend(date);
        e.setIspaid(true);
        check(e.save(true), name);
        e.setDateadded(date);
        e.save(true);
    }

    private static void check(boolean saved, String what) {
        if (!saved) {
            throw new IllegalStateException("Not saved: " + what);
        }
    }
}
