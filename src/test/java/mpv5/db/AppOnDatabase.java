package mpv5.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseInstallation;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.Template;
import mpv5.db.objects.User;
import mpv5.db.objects.ValueProperty;
import mpv5.globals.LocalSettings;
import mpv5.utils.date.DateConverter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The real application code on a new database, like a new installation:
 * structure (from the schema file), initial data, the first start setup
 * (templates), then contacts, products and invoices saved and loaded again,
 * trash and restore. Runs without a display. One subclass per database, each
 * in its own JVM (the application keeps the connection in static fields).
 */
abstract class AppOnDatabase {

    @TempDir
    Path tmp;

    /**
     * @param driver the JDBC driver (ConnectionTypeHandler.*_DRIVER)
     * @param location H2: folder, servers: host:port
     * @param dbname the database (created)
     * @param user
     * @param password
     */
    /**
     * @param contact
     * @param lastNumber a credit note with this number is saved first (the
     * last number), null: none
     * @return the number of a new credit note
     */
    private static String newCredit(int contact, String lastNumber) throws Exception {
        if (lastNumber != null) {
            Item old = (Item) DatabaseObject.getObject(Context.getCredit());
            old.setInttype(Item.TYPE_CREDIT);
            old.setCnumber(lastNumber);
            old.setCname(lastNumber);
            old.setContactsids(contact);
            old.setDateadded(new Date());
            old.setAccountsids(1);
            assertTrue(old.save(true));
            //a new record gets the next number on its first save: the old number by a second save
            old.setCnumber(lastNumber);
            assertTrue(old.save(true));
        }
        Item n = (Item) DatabaseObject.getObject(Context.getCredit());
        n.setInttype(Item.TYPE_CREDIT);
        n.setCname("Gutschrift");
        n.setContactsids(contact);
        n.setDateadded(new Date());
        n.setAccountsids(1);
        assertTrue(n.save(true));
        return ((Item) DatabaseObject.getObject(Context.getCredit(), n.__getIDS())).__getCnumber();
    }

    /**
     * "Edit in LibreOffice": the template goes to a writable working file;
     * saving it there stores the new file in the database and notes it in the
     * history
     */
    private void templateEditedInLibreOffice(Template tpl) throws Exception {
        mpv5.handler.TemplateEditing.setFolder(tmp.resolve("templates-edit").toFile());
        File work = mpv5.handler.TemplateEditing.start(tpl);
        assertTrue(work.getName().endsWith(".odt"), work.getName());
        assertTrue(work.canWrite());
        assertTrue(Arrays.equals(java.nio.file.Files.readAllBytes(tpl.getFile().toPath()), java.nio.file.Files.readAllBytes(work.toPath())));
        assertTrue(mpv5.handler.TemplateEditing.isEditing(tpl));
        final java.util.concurrent.CountDownLatch stored = new java.util.concurrent.CountDownLatch(1);
        mpv5.handler.TemplateEditing.Listener l = (t, when) -> stored.countDown();
        mpv5.handler.TemplateEditing.addListener(l);
        try {
            byte[] changed = java.nio.file.Files.readAllBytes(work.toPath());
            changed = Arrays.copyOf(changed, changed.length + 16);
            Thread.sleep(1100);
            java.nio.file.Files.write(work.toPath(), changed);
            assertTrue(stored.await(20, java.util.concurrent.TimeUnit.SECONDS), "the saved file is taken over");
            Template again = (Template) DatabaseObject.getObject(Context.getTemplate(), tpl.__getIDS());
            assertTrue(Arrays.equals(changed, java.nio.file.Files.readAllBytes(again.getFile().toPath())), "stored in the database");
            Object[][] history = QueryHandler.instanceOf().clone(Context.getHistory()).select("cname", new String[]{"intitem", String.valueOf(tpl.__getIDS()), ""});
            boolean noted = false;
            for (Object[] h : history) {
                noted |= String.valueOf(h[0]).contains(tpl.__getCname());
            }
            assertTrue(noted, "noted in the history");
        } finally {
            mpv5.handler.TemplateEditing.removeListener(l);
            mpv5.handler.TemplateEditing.stop(tpl);
        }
    }

    /**
     * A new database like the first start assistant creates it, the admin
     * signed in
     *
     * @return the admin
     */
    User installNewDatabase(String driver, String location, String dbname, String user, String password) throws Exception {
        if (System.getenv("YABS_TEST_DEBUG") != null) {
            mpv5.logging.Log.setLogLevel(mpv5.logging.Log.LOGLEVEL_DEBUG);
        }
        File dir = tmp.toFile();
        mpv5.Main.MPPATH = dir.getPath();
        mpv5.Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
        LocalSettings.setProperty(LocalSettings.DBPATH, location);
        LocalSettings.setProperty(LocalSettings.DBDRIVER, driver);
        LocalSettings.setProperty(LocalSettings.DBNAME, dbname);
        LocalSettings.setProperty(LocalSettings.DBUSER, user);
        LocalSettings.setProperty(LocalSettings.DBPASSWORD, password);
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
        LocalSettings.save(0);
        //like the first start assistant
        DatabaseConnection conn = new DatabaseConnection();
        assertTrue(conn.connect(driver, user, password, location, dbname, "", true));
        assertTrue(conn.runQueries(new DatabaseInstallation().getStructure()));
        assertTrue(conn.runQueries(new DatabaseInstallation().getInitialData()));
        QueryHandler.instanceOf();//version check: nothing to update
        Object[][] version = QueryHandler.instanceOf().clone("globalsettings").select("value", new String[]{"cname", "yabs_dbversion", "'"});
        assertEquals(String.valueOf(mpv5.globals.Constants.DATABASE_VERSION), String.valueOf(version[0][0]).trim(), "created at the current version");
        User admin = (User) DatabaseObject.getObject(Context.getUser(), "admin");
        User._setUser(admin);
        return admin;
    }

    void newInstallationSaveAndLoad(String driver, String location, String dbname, String user, String password) throws Exception {
        try {
            User admin = installNewDatabase(driver, location, dbname, user, password);
            mpv5.handler.FirstStartSetup.prepare(admin, true, null);

            //the 18 demo templates and the small business invoice, saved with their dates (H2 TIMESTAMP
            //columns); without the small business exemption the demo invoice is the assigned invoice
            //template, the small business invoice is there but not assigned
            List<DatabaseObject> templates = DatabaseObject.getObjects(Context.getTemplate());
            assertEquals(mpv5.handler.FirstStartSetup.DEMO_TEMPLATES.length + 1, templates.size());
            assertEquals("0", String.valueOf(QueryHandler.getConnection().freeQuery(
                    "SELECT COUNT(*) FROM templatestousers a JOIN templates t ON t.ids = a.templatesids WHERE t.cname = '"
                    + mpv5.handler.FirstStartSetup.SMALL_BUSINESS_INVOICE_NAME + "'",
                    mpv5.usermanagement.MPSecurityManager.VIEW, null).getData()[0][0]));
            assertEquals("1", String.valueOf(QueryHandler.getConnection().freeQuery(
                    "SELECT COUNT(*) FROM templatestousers a JOIN templates t ON t.ids = a.templatesids WHERE a.usersids = "
                    + admin.__getIDS() + " AND t.mimetype = '" + Item.TYPE_INVOICE + "' AND t.cname = 'Demo - Rechnung'",
                    mpv5.usermanagement.MPSecurityManager.VIEW, null).getData()[0][0]));
            assertNotNull(((Template) templates.get(0)).__getDateadded());
            templateEditedInLibreOffice((Template) templates.get(0));

            Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
            c.setCname("Muster GmbH");
            c.setPrename("Erika");
            c.setCity("Köln");
            c.setisCustomer(true);
            c.setDateadded(new Date());
            assertTrue(c.save(true));
            Contact c2 = (Contact) DatabaseObject.getObject(Context.getContact(), c.__getIDS());
            assertEquals("Muster GmbH", c2.__getCname());
            assertEquals("Erika", c2.__getPrename());
            assertEquals("Köln", c2.__getCity());
            assertTrue(c2.__getIscustomer());
            assertEquals(DateConverter.getDefDateString(c.__getDateadded()), DateConverter.getDefDateString(c2.__getDateadded()));

            //own fields of the contact: stored from the table (prefix removed), a script with the
            //fields of the contact, in an invoice as item.contact.property.*
            mpv5.handler.ContactService.saveProperties(c2, new Object[][]{
                {"contact.property.anrede", "#contact.ismale ? 'Dear Mr ' + contact.cname : 'Dear Mrs ' + contact.cname#"},
                {"lieferzeit", "2 weeks"}, {"", ""}});
            assertEquals(2, mpv5.db.objects.ValueProperty.getProperties(c2).size());
            Map<String, String> fields = new HashMap<>();
            for (String[] row : mpv5.handler.ContactService.invoiceFields(c2)) {
                fields.put(row[0], row[1]);
            }
            assertEquals((c2.__getisMale() ? "Dear Mr " : "Dear Mrs ") + "Muster GmbH", fields.get("<item.contact.property.anrede>"));
            assertEquals("2 weeks", fields.get("<item.contact.property.lieferzeit>"));
            assertEquals("Muster GmbH", fields.get("<item.contact.cname>"));
            //a row removed from the table is deleted
            mpv5.handler.ContactService.saveProperties(c2, new Object[][]{{"anrede", "Hello"}});
            assertEquals(1, mpv5.db.objects.ValueProperty.getProperties(c2).size());
            assertEquals("Hello", String.valueOf(mpv5.db.objects.ValueProperty.getProperty(c2, "anrede").getValueObj()));
            mpv5.handler.ContactService.saveProperties(c2, new Object[0][]);
            assertEquals(0, mpv5.db.objects.ValueProperty.getProperties(c2).size());

            Product p = (Product) DatabaseObject.getObject(Context.getProduct());
            p.setCname("Kaffee");
            p.setCnumber("A-1");
            p.setExternalnetvalue(new BigDecimal("2.50"));
            p.setStockvalue(new BigDecimal("12"));
            p.setDateadded(new Date());
            assertTrue(p.save(true));
            Product p2 = (Product) DatabaseObject.getObject(Context.getProduct(), p.__getIDS());
            assertEquals(0, new BigDecimal("2.50").compareTo(p2.__getExternalnetvalue()));
            assertEquals(0, new BigDecimal("12").compareTo(p2.__getStockvalue()));

            Item inv = (Item) DatabaseObject.getObject(Context.getInvoice());
            inv.setContactsids(c.__getIDS());
            inv.setCname("Rechnung Test");
            inv.setInttype(Item.TYPE_INVOICE);
            inv.setDatetodo(new Date());
            inv.setDateend(new Date());
            inv.setDateadded(new Date());
            inv.setAccountsids(1);
            assertTrue(inv.save(true));

            //script manager: one field for all documents, the contact read by its template names;
            //a field of the same name for invoices only wins for invoices, not for offers
            ValueProperty all = new ValueProperty("gruss", "#'Hallo ' + item.contact.cname#", Context.getValueProperties(), mpv5.db.objects.Group.getDefault());
            all.setContextids(mpv5.db.common.ScriptScope.ALL_DOCUMENTS);
            assertTrue(all.save());
            assertEquals("Hallo Muster GmbH", new mpv5.handler.FormFieldsHandler(inv).getFormattedFormFields(null).get("item.property.gruss"));
            ValueProperty onlyInvoices = new ValueProperty("gruss", "#'Moin ' + item.contact.cname#", Context.getValueProperties(), mpv5.db.objects.Group.getDefault());
            onlyInvoices.setContextids(Context.getInvoice().getId());
            assertTrue(onlyInvoices.save());
            assertEquals("Moin Muster GmbH", new mpv5.handler.FormFieldsHandler(inv).getFormattedFormFields(null).get("item.property.gruss"));
            inv.setInttype(Item.TYPE_OFFER);
            assertEquals("Hallo Muster GmbH", new mpv5.handler.FormFieldsHandler(inv).getFormattedFormFields(null).get("item.property.gruss"));
            inv.setInttype(Item.TYPE_INVOICE);
            //a hook for all documents runs on save
            String description = inv.__getDescription();
            ValueProperty hook = new ValueProperty("modifyOnSave", "#dbo.setDescription('by script')#", Context.getValueProperties(), mpv5.db.objects.Group.getDefault());
            hook.setContextids(mpv5.db.common.ScriptScope.ALL_DOCUMENTS);
            assertTrue(hook.save());
            assertTrue(inv.save(true));
            assertEquals("by script", ((Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS())).__getDescription());
            assertTrue(all.delete());
            assertTrue(onlyInvoices.delete());
            assertTrue(hook.delete());
            inv.setDescription(description);
            assertTrue(inv.save(true));
            for (int i = 1; i <= 3; i++) {
                SubItem s = new SubItem();
                s.setItemsids(inv.__getIDS());
                s.setCname("Pos " + i);
                s.setQuantityvalue(new BigDecimal(i));
                s.setExternalvalue(new BigDecimal("10.00"));
                s.setInternalvalue(new BigDecimal("10.00"));
                s.setTaxpercentvalue(new BigDecimal("19"));
                s.setOrdernr(i);
                s.setDateadded(new Date());
                assertTrue(s.save(true));
            }
            mpv5.handler.ItemService.updateTotals(inv);
            Item inv2 = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
            assertTrue(inv2.__getCnumber() != null && !inv2.__getCnumber().isEmpty());
            assertEquals(3, inv2.getSubitems().length);
            assertEquals(0, new BigDecimal("60").compareTo(inv2.__getNetvalue()));
            assertEquals(c.__getIDS(), inv2.__getContactsids());
            orderConfirmationHasPositions(c, inv2);
            journal(inv2);
            //template manager: the preview is a PDF of the template with the document
            Template invoiceTemplate = null;
            for (DatabaseObject o : DatabaseObject.getObjects(Context.getTemplate())) {
                if (String.valueOf(Item.TYPE_INVOICE).equals(((Template) o).__getMimetype())) {
                    invoiceTemplate = (Template) o;
                }
            }
            assertNotNull(invoiceTemplate);
            File preview = mpv5.ui.dialogs.subcomponents.ControlPanel_Templates.previewPdf(invoiceTemplate, inv2);
            try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(preview)) {
                assertTrue(d.getNumberOfPages() >= 1, "preview has pages");
            }
            //"search anything": a position shows its document (number, customer, date), a document its customer
            boolean position = false, document = false;
            for (mpv5.handler.SearchService.Hit h : mpv5.handler.SearchService.search("Pos 2")) {
                if (h.title.equals("Pos 2")) {
                    position = h.detail.contains(inv2.__getCnumber()) && h.detail.contains("Muster GmbH")
                            && h.detail.contains(DateConverter.getDefDateString(inv2.__getDateadded()));
                }
            }
            assertTrue(position, "position hit shows its document");
            for (mpv5.handler.SearchService.Hit h : mpv5.handler.SearchService.search(inv2.__getCnumber())) {
                if (h.id == inv2.__getIDS() && h.title.contains(inv2.__getCnumber())) {
                    document = h.detail.contains("Muster GmbH");
                }
            }
            assertTrue(document, "document hit shows its customer");
            errorsInTheHistory();
            assertEquals(DateConverter.getDefDateString(inv.__getDatetodo()), DateConverter.getDefDateString(inv2.__getDatetodo()));

            //payments on the invoice (60 net + 19 % = 71.40): open amount, paid when complete, open again when removed
            inv2.setIntstatus(Item.STATUS_FINISHED);
            assertTrue(inv2.save(true));
            java.text.SimpleDateFormat ymd = new java.text.SimpleDateFormat("yyyy-MM-dd");
            Date day1 = ymd.parse("2026-03-01");
            Date day2 = ymd.parse("2026-03-15");
            assertTrue(mpv5.handler.Payments.add(inv2, new BigDecimal("30"), day1, "Anzahlung"));
            assertEquals(0, new BigDecimal("41.40").compareTo(mpv5.handler.Payments.open(inv2)));
            assertEquals(Item.STATUS_FINISHED, ((Item) DatabaseObject.getObject(Context.getInvoice(), inv2.__getIDS())).__getIntstatus());
            assertTrue(mpv5.handler.Payments.add(inv2, new BigDecimal("41.40"), day2, "Rest"));
            Item paid = (Item) DatabaseObject.getObject(Context.getInvoice(), inv2.__getIDS());
            assertEquals(Item.STATUS_PAID, paid.__getIntstatus(), "paid in full");
            assertEquals("2026-03-15", ymd.format(paid.__getDateend()), "pay date = last payment");
            java.util.List<mpv5.handler.Payments.Payment> pl = mpv5.handler.Payments.of(inv2.__getIDS());
            assertEquals(2, pl.size());
            assertEquals("Anzahlung", pl.get(0).description);
            assertEquals("2026-03-01", ymd.format(pl.get(0).date));
            assertEquals(1, mpv5.handler.Payments.between(day2, day2).size(), "by pay date");
            java.util.Map<String, Object> ff = paid.getFormFields();
            assertEquals(mpv5.utils.numberformat.FormatNumber.formatLokalCurrency(new BigDecimal("71.40")), ff.get("item.paidvaluef"));
            assertEquals(mpv5.utils.numberformat.FormatNumber.formatLokalCurrency(new BigDecimal("0.00")), ff.get("item.openvaluef"));
            mpv5.handler.Payments.remove(paid, pl.get(1).id);
            assertEquals(Item.STATUS_FINISHED, ((Item) DatabaseObject.getObject(Context.getInvoice(), inv2.__getIDS())).__getIntstatus(), "open again");
            inv2 = (Item) DatabaseObject.getObject(Context.getInvoice(), inv2.__getIDS());

            //search index and trash bin (database triggers), restore
            Object[][] index = QueryHandler.instanceOf().clone("searchindex").select("dbidentity, rowid", new String[]{"dbidentity", "contacts", "'"});
            assertTrue(index.length > 0, "search index");
            assertTrue(!c2.delete(), "contact with issued invoice must not be deleted (#220)");
            Contact trashable = (Contact) DatabaseObject.getObject(Context.getContact());
            trashable.setCname("Trash Test");
            trashable.setDateadded(new Date());
            assertTrue(trashable.save(true));
            assertTrue(trashable.delete());
            Object[][] trash = QueryHandler.instanceOf().clone("trashbin").select("cname, rowid", new String[]{"deleteme", "1", ""});
            assertTrue(Arrays.stream(trash).anyMatch(r -> "contacts".equalsIgnoreCase(String.valueOf(r[0]))));
            assertTrue(trashable.undelete());

            //what YaBS saves on close: user properties (UPDATE, else INSERT) and the layout (binary value property)
            admin.getProperties().changeProperty("order.alert.days", "7");
            admin.saveProperties();
            admin.getProperties().changeProperty("order.alert.days", "8");
            admin.saveProperties();
            Object[][] up = QueryHandler.instanceOf().clone("userproperties").select("value", new String[]{"cname", "order.alert.days", "'"});
            assertEquals("8", String.valueOf(up[0][0]), "user property saved and changed");
            //updateOrCreate: no row yet -> INSERT with the columns of the criteria (were table-qualified)
            mpv5.db.common.QueryCriteria2 qc = new mpv5.db.common.QueryCriteria2();
            qc.and(new mpv5.db.common.QueryParameter(Context.getUserProperties(), "usersids", admin.__getIDS(), mpv5.db.common.QueryParameter.EQUALS),
                    new mpv5.db.common.QueryParameter(Context.getUserProperties(), "groupsids", 1, mpv5.db.common.QueryParameter.EQUALS),
                    new mpv5.db.common.QueryParameter(Context.getUserProperties(), "cname", "test.updateorcreate", mpv5.db.common.QueryParameter.EQUALS));
            mpv5.db.common.QueryData qd = new mpv5.db.common.QueryData();
            qd.add("value", "x");
            qd.add("dateadded", mpv5.utils.date.DateConverter.getSQLDateString(new Date()));
            QueryHandler.instanceOf().clone(Context.getUserProperties()).updateOrCreate(qd, qc, null);
            Object[][] uoc = QueryHandler.instanceOf().clone("userproperties").select("value", new String[]{"cname", "test.updateorcreate", "'"});
            assertEquals(1, uoc.length, "updateOrCreate inserted the row");
            java.util.HashMap<String, String> layout = new java.util.HashMap<String, String>();
            layout.put("divider", "220");
            mpv5.db.objects.ValueProperty.addOrUpdateProperty("layoutinfo", layout, admin);
            layout.put("divider", "240");
            mpv5.db.objects.ValueProperty.addOrUpdateProperty("layoutinfo", layout, admin);
            Object v = mpv5.db.objects.ValueProperty.getProperty(admin, "layoutinfo").getValueObj();
            assertEquals("240", ((java.util.Map<?, ?>) v).get("divider"), "layout (binary) saved and changed");

            //scripts of the script manager (stored as #script#, cached): run on save, a changed script applies at once
            mpv5.db.objects.ValueProperty.addOrUpdateProperty("modifyOnSave", "#dbo.setCname(dbo.__getCname().trim())#",
                    Context.getProduct(), mpv5.db.objects.Group.getDefault());
            Product ps = (Product) DatabaseObject.getObject(Context.getProduct());
            ps.setCname("  Tee  ");
            ps.setCnumber("T-1");
            ps.setDateadded(new Date());
            assertTrue(ps.save(true));
            assertEquals("Tee", ((Product) DatabaseObject.getObject(Context.getProduct(), ps.__getIDS())).__getCname(), "script ran");
            mpv5.db.objects.ValueProperty.addOrUpdateProperty("modifyOnSave", "#dbo.setCname(dbo.__getCname().toUpperCase())#",
                    Context.getProduct(), mpv5.db.objects.Group.getDefault());
            ps.setCname("kaffee");
            assertTrue(ps.save(true));
            assertEquals("KAFFEE", ((Product) DatabaseObject.getObject(Context.getProduct(), ps.__getIDS())).__getCname(), "changed script ran");

            //backup page: local H2 and Derby can be zipped (with their size), servers not (with the reason)
            mpv5.db.common.DatabaseBackup.Status bs = mpv5.db.common.DatabaseBackup.status();
            if (ConnectionTypeHandler.H2_DRIVER.equals(driver)) {
                assertTrue(bs.possible, bs.reason);
                assertTrue(bs.size > 0, "size of the database files");
                assertTrue(bs.location.endsWith(dbname + ".mv.db"), bs.location);
            } else if (ConnectionTypeHandler.DERBY_DRIVER.equals(driver)) {
                //a local Derby folder can be zipped as well
                assertTrue(bs.possible, bs.reason);
                assertTrue(bs.size > 0, "size of the database files");
            } else {
                assertTrue(!bs.possible && bs.reason != null && bs.size < 0, bs.type + " " + bs.reason);
            }

            //number formats (format manager): restart with a new year, keep counting, set the next number
            int year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
            mpv5.handler.NumberFormatBuilder nf = new mpv5.handler.NumberFormatBuilder().setPrefix("GS-")
                    .setDate(mpv5.handler.NumberFormatBuilder.DatePart.YEAR).setSeparator("-").setDigits(5).setRestart(true);
            mpv5.handler.FormatHandler.store(Item.TYPE_CREDIT, User.ADMIN_ID, nf.pattern(), nf.parsePosition(), null);
            assertEquals("GS-" + year + "-00001", newCredit(c.__getIDS(), "GS-" + (year - 1) + "-00007"), "restart with the new year");
            nf.setRestart(false);
            mpv5.handler.FormatHandler.store(Item.TYPE_CREDIT, User.ADMIN_ID, nf.pattern(), nf.parsePosition(), null);
            //(another old number: the app refuses a number that exists already)
            assertEquals("GS-" + year + "-00010", newCredit(c.__getIDS(), "GS-" + (year - 1) + "-00009"), "keep counting");
            mpv5.handler.FormatHandler.store(Item.TYPE_CREDIT, User.ADMIN_ID, nf.pattern(), nf.parsePosition(), 100);
            assertEquals("GS-" + year + "-00100", newCredit(c.__getIDS(), null), "next number set");
            //a next number is kept until a record of its kind is numbered, also when another kind is numbered first
            mpv5.handler.FormatHandler.store(Item.TYPE_CREDIT, User.ADMIN_ID, nf.pattern(), nf.parsePosition(), 200);
            Contact other = (Contact) DatabaseObject.getObject(Context.getContact());
            other.setCname("Zweite GmbH");
            other.setisCustomer(true);
            other.setDateadded(new Date());
            assertTrue(other.save(true));
            assertTrue(!other.__getCNumber().contains(mpv5.handler.FormatHandler.START_VALUE_IDENTIFIER), other.__getCNumber());
            assertEquals("GS-" + year + "-00200", newCredit(c.__getIDS(), null), "next number set, after a contact");
            assertEquals("GS-" + year + "-00201", newCredit(c.__getIDS(), null), "then counting on");
            mpv5.handler.FormatHandler.clearCache();
            assertEquals("GS-" + year + "-00202", newCredit(c.__getIDS(), null), "the next number was used once only");

            //mail (log mode, no questions): nothing is sent without sender, recipient and template
            java.util.List<String> log = new java.util.ArrayList<String>();
            admin.setMail("");
            mpv5.utils.export.Export.mail(null, inv2, c2, log);
            assertTrue(log.get(0).contains(mpv5.globals.Messages.MAIL_NO_SENDER.toString()), log.toString());
            admin.setMail("chef@example.org");
            c2.setMailaddress("");
            mpv5.utils.export.Export.mail(null, inv2, c2, log);
            assertTrue(log.get(1).contains(mpv5.globals.Messages.NO_MAIL_DEFINED.toString()), log.toString());
            c2.setMailaddress("kunde@example.org");
            mpv5.utils.export.Export.mail(null, inv2, c2, log);
            assertTrue(log.get(2).contains(mpv5.globals.Messages.MAIL_NO_TEMPLATE_BATCH.toString()), log.toString());

            //a document saved without customer: the new customer from the small dialog
            Contact asked = mpv5.ui.dialogs.ChooseCustomerDialog.createContact("Neumann", "Nina", "Neu & Co", "Weg 2", "50667", "Köln", "nina@example.org");
            assertNotNull(asked);
            Contact asked2 = (Contact) DatabaseObject.getObject(Context.getContact(), asked.__getIDS());
            assertEquals("Neumann", asked2.__getCname());
            assertEquals("Nina", asked2.__getPrename());
            assertEquals("Neu & Co", asked2.__getCompany());
            assertEquals("Weg 2", asked2.__getStreet());
            assertEquals("50667", asked2.__getZip());
            assertEquals("Köln", asked2.__getCity());
            assertEquals("nina@example.org", asked2.__getMailaddress());
            assertTrue(asked2.__getIscustomer());
            //only a company: it is the name as well
            Contact firm = mpv5.ui.dialogs.ChooseCustomerDialog.createContact("", "", "Firma AG", "", "", "", "");
            assertNotNull(firm);
            Contact firm2 = (Contact) DatabaseObject.getObject(Context.getContact(), firm.__getIDS());
            assertEquals("Firma AG", firm2.__getCname());
            assertTrue(firm2.__getisCompany());

            //CSV import: contacts (Windows-1252, semicolon), checked rows only
            byte[] contactsCsv = ("Kundennummer;Firma;Vorname;Nachname;Straße;PLZ;Ort;E-Mail\r\n"
                    + "K-9001;Bäckerei Süß;Anna;Schmidt;Hauptstr. 5;10115;Berlin;anna@example.org\r\n"
                    + "K-9002;;;;Nirgendwo 1;;;\r\n"
                    + "K-9003;Nur Firma GmbH;;;;;;falsch-mail\r\n"
                    + ";;;\r\n"
                    + "K-9004;Nur Firma GmbH;;;;;;\r\n").getBytes(java.nio.charset.Charset.forName("windows-1252"));
            mpv5.utils.csv.CsvImport.Data cd = mpv5.utils.csv.CsvImport.read(contactsCsv);
            assertEquals(java.nio.charset.Charset.forName("windows-1252"), cd.charset);
            assertEquals(';', cd.separator);
            mpv5.utils.csv.CsvImport.Field[] cm = mpv5.utils.csv.CsvImport.guess(cd.rows.get(0), mpv5.utils.csv.CsvImport.Kind.CUSTOMERS);
            mpv5.utils.csv.CsvImport.Result cr = mpv5.utils.csv.CsvImport.importRows(cd, cm, mpv5.utils.csv.CsvImport.Kind.CUSTOMERS, null);
            assertEquals(2, cr.imported, cr.skipped.toString());
            assertEquals(2, cr.skipped.size());
            assertEquals(3, cr.skipped.get(0).line);
            assertEquals(4, cr.skipped.get(1).line);
            assertEquals(1, cr.empty);
            Contact baker = (Contact) DatabaseObject.getObject(Context.getContact(), cr.ids.get(0));
            assertEquals("Schmidt", baker.__getCname());
            assertEquals("Anna", baker.__getPrename());
            assertEquals("Bäckerei Süß", baker.__getCompany());
            assertEquals("Hauptstr. 5", baker.__getStreet());
            assertEquals("10115", baker.__getZip());
            assertEquals("anna@example.org", baker.__getMailaddress());
            assertEquals("K-9001", baker.__getCNumber(), "the number of the file is kept");
            assertTrue(baker.__getIscustomer());
            Contact onlyFirm = (Contact) DatabaseObject.getObject(Context.getContact(), cr.ids.get(1));
            assertEquals("Nur Firma GmbH", onlyFirm.__getCname());
            assertTrue(onlyFirm.__getisCompany());

            //products (UTF-8, comma, quoted, English numbers); tax rates are found or created
            byte[] productsCsv = ("SKU,Product name,Price,Tax rate,Unit,Supplier,Stock\n"
                    + "P-1,\"Tee, grün\",\"1,234.50\",19,Stk,Teehaus Nord,12\n"
                    + "P-2,Zucker,0.99,7.0,kg,Teehaus Nord,\n"
                    + "P-3,Kaputt,zwei,19,,,\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            mpv5.utils.csv.CsvImport.Data pd = mpv5.utils.csv.CsvImport.read(productsCsv);
            assertEquals(',', pd.separator);
            mpv5.utils.csv.CsvImport.Field[] pm = mpv5.utils.csv.CsvImport.guess(pd.rows.get(0), mpv5.utils.csv.CsvImport.Kind.PRODUCTS);
            mpv5.utils.csv.CsvImport.Result pr = mpv5.utils.csv.CsvImport.importRows(pd, pm, mpv5.utils.csv.CsvImport.Kind.PRODUCTS, null);
            assertEquals(2, pr.imported, pr.skipped.toString());
            assertEquals(1, pr.skipped.size());
            //the same file again: the numbers exist, nothing is imported twice
            mpv5.utils.csv.CsvImport.Result again = mpv5.utils.csv.CsvImport.importRows(cd, cm, mpv5.utils.csv.CsvImport.Kind.CUSTOMERS, null);
            assertEquals(0, again.imported, again.skipped.toString());
            assertTrue(again.skipped.get(0).text.contains("K-9001"), again.skipped.toString());
            assertEquals(4, pr.skipped.get(0).line);
            Product tea = (Product) DatabaseObject.getObject(Context.getProduct(), pr.ids.get(0));
            assertEquals("TEE, GRÜN", tea.__getCname(), "the on-save script above makes product names upper case");
            assertEquals("P-1", tea.__getCnumber());
            assertEquals(0, new BigDecimal("1234.50").compareTo(tea.__getExternalnetvalue()));
            assertEquals(0, new BigDecimal("12").compareTo(tea.__getStockvalue()));
            assertEquals("Stk", tea.__getMeasure());
            assertEquals(0, new BigDecimal("19").compareTo(((mpv5.db.objects.Tax) DatabaseObject.getObject(Context.getTaxes(), tea.__getTaxids())).__getTaxvalue()));
            Product sugar = (Product) DatabaseObject.getObject(Context.getProduct(), pr.ids.get(1));
            assertEquals(0, new BigDecimal("7").compareTo(((mpv5.db.objects.Tax) DatabaseObject.getObject(Context.getTaxes(), sugar.__getTaxids())).__getTaxvalue()));
            assertTrue(tea.__getSuppliersids() > 0);
            assertEquals(tea.__getSuppliersids(), sugar.__getSuppliersids(), "the supplier is created once");
            assertTrue(((Contact) DatabaseObject.getObject(Context.getContact(), tea.__getSuppliersids())).__getIssupplier());
            assertTrue(DatabaseObject.exists(Context.getProduct(), tea.__getIDS()));
            assertTrue(!DatabaseObject.exists(Context.getProduct(), 987654));

            //a country code is a name in documents (was printed as 276)
            mpv5.i18n.LanguageManager.getCountriesAsComboBoxModel();
            String germany = mpv5.db.objects.Address.countryName("276");
            assertTrue("Deutschland".equals(germany) || "Germany".equals(germany), germany);
            assertEquals("Atlantis", mpv5.db.objects.Address.countryName("Atlantis"));

            //quotes and backslashes are stored as typed (YaBS used to store ' as `)
            Contact quote = (Contact) DatabaseObject.getObject(Context.getContact());
            quote.setCname("O'Brien");
            quote.setCompany("Bob's \\Shop\\");
            quote.setNotes("<a href='https://example.org'>x</a> 'quoted' \\' end\\");
            quote.setisCustomer(true);
            assertTrue(quote.save(true));
            Contact quote2 = (Contact) DatabaseObject.getObject(Context.getContact(), quote.__getIDS());
            assertEquals("O'Brien", quote2.__getCname());
            assertEquals("Bob's \\Shop\\", quote2.__getCompany());
            assertEquals("<a href='https://example.org'>x</a> 'quoted' \\' end\\", quote2.__getNotes());
            quote2.setCity("L'Aquila");
            assertTrue(quote2.save(true));
            assertEquals("L'Aquila", ((Contact) DatabaseObject.getObject(Context.getContact(), quote.__getIDS())).__getCity());
            //lookup by name, and the uniqueness check, with a quote
            assertEquals(quote.__getIDS(), DatabaseObject.getObject(Context.getContact(), "O'Brien").__getIDS());
            //a row saved by an older YaBS ("D`Arcy" for D'Arcy) is still found as D'Arcy
            QueryHandler.instanceOf().clone(Context.getContact()).freeQuery(
                    "UPDATE contacts SET cname = 'D`Arcy' WHERE ids = " + other.__getIDS(), mpv5.usermanagement.MPSecurityManager.VIEW, null);
            assertEquals(other.__getIDS(), DatabaseObject.getObject(Context.getContact(), "D'Arcy").__getIDS());
            Object[][] found = new mpv5.db.common.DatabaseSearch(Context.getContact(), 50).getValuesFor2("ids,cname", "'Br", null, true, true);
            assertTrue(Arrays.stream(found).anyMatch(r -> String.valueOf(r[1]).equals("O'Brien")), Arrays.deepToString(found));
            found = new mpv5.db.common.DatabaseSearch(Context.getContact(), 50).getValuesFor2("ids,cname", "D'Ar", null, true, true);
            assertTrue(Arrays.stream(found).anyMatch(r -> String.valueOf(r[1]).equals("D`Arcy")), "old form found by a search with ': " + Arrays.deepToString(found));
            //as older versions stored C:\\Daten\\D'Arcy (setting dbescape, ' as `): read as \\, found with the new form
            QueryHandler.instanceOf().clone(Context.getContact()).freeQuery(
                    "UPDATE contacts SET cname = 'C:<removedbackslash>Daten<removedbackslash>D`Arcy' WHERE ids = " + other.__getIDS(), mpv5.usermanagement.MPSecurityManager.VIEW, null);
            Contact old = (Contact) DatabaseObject.getObject(Context.getContact(), "C:\\Daten\\D'Arcy");
            assertEquals(other.__getIDS(), old.__getIDS());
            assertEquals("C:\\Daten\\D`Arcy", old.__getCname(), "the placeholder is read as a backslash");
        } finally {
            DatabaseConnection.shutdown();
        }
    }

    /**
     * The positions of the order confirmation (template type 4): XDocReport
     * prepares a template once; a document without positions first left the
     * table as plain fields and every later one showed "$xtable1.C0"
     */
    private static void orderConfirmationHasPositions(Contact c, Item withPositions) throws Exception {
        Item empty = (Item) DatabaseObject.getObject(Context.getInvoice());
        empty.setContactsids(c.__getIDS());
        empty.setCname("ohne Positionen");
        empty.setInttype(Item.TYPE_INVOICE);
        empty.setDatetodo(new Date());
        empty.setDateend(new Date());
        empty.setDateadded(new Date());
        empty.setAccountsids(1);
        assertTrue(empty.save(true));
        Template t = null;
        for (DatabaseObject o : DatabaseObject.getObjects(Context.getTemplate())) {
            if ("4".equals(((Template) o).__getMimetype())) {
                t = (Template) o;
            }
        }
        assertNotNull(t, "demo order confirmation");
        t.defineExFile(new mpv5.utils.export.ODTFile2(t.getFile().getPath()));
        String first = pdfText(t, empty);
        assertTrue(!first.contains("$xtable"), first);
        String second = pdfText(t, withPositions);
        assertTrue(!second.contains("$xtable"), second);
        //the three positions (quantity 1, 2, 3), in any locale
        java.util.regex.Matcher rows = java.util.regex.Pattern.compile("(?m)^\\S+ [123][.,]00 ").matcher(second);
        int n = 0;
        while (rows.find()) {
            n++;
        }
        assertEquals(3, n, second);
    }

    private static String pdfText(Template t, Item item) throws Exception {
        mpv5.utils.export.Export ex = (mpv5.utils.export.Export) mpv5.utils.export.Export.createFile(t, item);
        Exception e = ex.waitFor();
        if (e != null) {
            throw e;
        }
        try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(ex.getTargetFile())) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(d);
        }
    }

    /**
     * Logged exceptions are in the history (category "Errors"): once per
     * message, with how often they happened
     */
    /**
     * The journal loads invoices, income and expenses of the period (the
     * queries join groups, accounts and contacts: no ambiguous columns) with
     * their amounts by tax rate
     */
    private static void journal(Item inv) throws Exception {
        mpv5.db.objects.Expense ex = (mpv5.db.objects.Expense) DatabaseObject.getObject(Context.getExpense());
        ex.setCname("Bueromaterial");
        ex.setCnumber("A-1");
        ex.setNetvalue(new BigDecimal("10.00"));
        ex.setTaxpercentvalue(new BigDecimal("7"));
        ex.setBrutvalue(new BigDecimal("10.70"));
        ex.setAccountsids(1);
        ex.setDateadded(new Date());
        ex.setDateend(new Date());
        ex.setIspaid(true);
        assertTrue(ex.save(true));
        mpv5.db.objects.Revenue rev = (mpv5.db.objects.Revenue) DatabaseObject.getObject(Context.getRevenue());
        rev.setCname("Zinsen");
        rev.setCnumber("E-1");
        rev.setNetvalue(new BigDecimal("5.00"));
        rev.setTaxpercentvalue(new BigDecimal("0"));
        rev.setBrutvalue(new BigDecimal("5.00"));
        rev.setAccountsids(1);
        rev.setDateadded(new Date());
        rev.setDateend(new Date());
        rev.setStatus(Item.STATUS_PAID);
        assertTrue(rev.save(true));
        java.time.LocalDate today = java.time.LocalDate.now();
        mpv5.utils.date.vTimeframe year = new mpv5.utils.date.vTimeframe(
                java.sql.Date.valueOf(today.withDayOfYear(1)), mpv5.utils.date.DateConverter.getEndOfDay(java.sql.Date.valueOf(today.withMonth(12).withDayOfMonth(31))));
        for (boolean byPay : new boolean[]{false, true}) {
            java.util.List<mpv5.handler.JournalCalc.Entry> l = mpv5.ui.panels.JournalPanel.loadAll(year, byPay);
            mpv5.handler.JournalCalc.Entry i = null, e = null, r = null;
            for (mpv5.handler.JournalCalc.Entry x : l) {
                if (x.obj instanceof Item && ((Item) x.obj).__getIDS() == inv.__getIDS()) {
                    i = x;
                } else if (x.obj instanceof mpv5.db.objects.Expense && ((mpv5.db.objects.Expense) x.obj).__getIDS() == ex.__getIDS()) {
                    e = x;
                } else if (x.obj instanceof mpv5.db.objects.Revenue && ((mpv5.db.objects.Revenue) x.obj).__getIDS() == rev.__getIDS()) {
                    r = x;
                }
            }
            assertTrue(i != null, "journal: invoice missing (by pay date: " + byPay + ")");
            assertTrue(e != null, "journal: expense missing (by pay date: " + byPay + ")");
            assertTrue(r != null, "journal: income missing (by pay date: " + byPay + ")");
            //the invoice: its positions are 19 %
            assertEquals(1, i.rates.size(), "journal: rates of the invoice " + i.rates.keySet());
            assertEquals(0, new BigDecimal("19").compareTo(i.rates.keySet().iterator().next()));
            assertEquals(0, new BigDecimal("7").compareTo(e.rates.keySet().iterator().next()));
            assertEquals(0, BigDecimal.ZERO.compareTo(r.rates.keySet().iterator().next()));
            mpv5.handler.JournalCalc.Totals t = mpv5.handler.JournalCalc.compute(l, java.util.Collections.<Integer>emptySet());
            assertEquals(0, new BigDecimal("10.00").compareTo(t.expenseNet));
        }
    }

    private static void errorsInTheHistory() throws Exception {
        String unique = "test error " + System.nanoTime();
        for (int i = 0; i < 3; i++) {
            mpv5.logging.Log.Debug(AppOnDatabase.class, new IllegalStateException(unique));
        }
        mpv5.logging.Log.Debug(new IllegalArgumentException(unique + " other"));
        mpv5.logging.Log.Debug(new mpv5.db.common.NodataFoundException());
        mpv5.logging.ErrorHistory.flush();
        mpv5.logging.Log.Debug(AppOnDatabase.class, new IllegalStateException(unique));
        mpv5.logging.ErrorHistory.flush();
        java.sql.Connection conn = DatabaseConnection.instanceOf().getConnection();
        try (java.sql.PreparedStatement s = conn.prepareStatement(
                "SELECT cname, reserve1, reserve2, dbidentity FROM history WHERE dbidentity = 'error' AND cname LIKE ? ORDER BY cname")) {
            s.setString(1, "%" + unique + "%");
            try (java.sql.ResultSet r = s.executeQuery()) {
                assertTrue(r.next());
                assertEquals("IllegalArgumentException: " + unique + " other", r.getString(1));
                assertEquals("1", r.getString(2).trim());
                assertTrue(r.next());
                assertEquals("IllegalStateException: " + unique, r.getString(1));
                assertEquals("4", r.getString(2).trim(), "once, with the count of all four");
                assertTrue(r.getString(3).contains("mpv5.db.AppOnDatabase"), r.getString(3));
                assertTrue(!r.next(), "one entry per message");
            }
        }
        try (java.sql.ResultSet r = conn.createStatement().executeQuery(
                "SELECT COUNT(*) FROM history WHERE dbidentity = 'error' AND cname LIKE 'NodataFoundException%'")) {
            r.next();
            assertEquals(0, r.getInt(1), "no data found is no error");
        }
    }

    /**
     * Record locks between two users (one program instance plays both, each
     * with its own object cache): auto lock, manual lock and unlock, a lock
     * blocking open and save of another user also without auto lock, the
     * lock after a lost connection and after {@link QueryHandler#restart()},
     * and releasing all locks of a user
     */
    void recordLocking(String driver, String location, String dbname, String user, String password) throws Exception {
        try {
            User alice = installNewDatabase(driver, location, dbname, user, password);
            assertTrue(DatabaseObject.isCachingEnabled(), "with the object cache");
            User bob = new User();
            bob.setCname("bob");
            bob.setFullname("Bob");
            bob.setPassword("test");
            bob.setInthighestright(mpv5.usermanagement.MPSecurityManager.RIGHT_TO_CREATE_OR_DELETE);
            bob.setGroupsids(1);
            bob.setIsenabled(true);
            assertTrue(bob.save(true));
            int id = newContact("Locked GmbH");

            //auto lock: opened for editing by alice, read-only for bob
            DatabaseObject.setAutoLockEnabled(true);
            try {
                Contact a1 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
                assertTrue(a1.prepareForEditing());
                assertTrue(a1.isLockedByMe());
                assertEquals(alice.__getIDS().intValue(), mpv5.db.common.DatabaseObjectLock.holderOf(Context.getContact(), id).userId);
                //lists and lookups do not lock
                DatabaseObject.getObjects(Context.getContact());
                DatabaseObject.getObject(Context.getCustomer(), id);
                assertEquals(1, locks(null));
                //the same record opened twice by alice: one lock
                Contact a1b = (Contact) DatabaseObject.getObject(Context.getContact(), id);
                assertTrue(a1b.prepareForEditing());
                assertTrue(a1b.isLockedByMe());

                asOtherClient(bob);
                Contact b1 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
                assertNotSame(a1, b1);
                assertTrue(!b1.prepareForEditing(), "locked by alice");
                assertTrue(b1.isReadOnly());
                assertTrue(b1.hasLockConflict());
                assertEquals("admin", b1.getLockHolder().display());
                assertTrue(!b1.save(true), "no save of a locked record");
                //the read-only object is not kept in the cache
                assertNotSame(b1, DatabaseObject.getObject(Context.getContact(), id));
                for (DatabaseObject o : DatabaseObject.getObjects(Context.getContact())) {
                    assertNotSame(b1, o);
                }

                //alice closes one view: still locked; the second: released
                asOtherClient(alice);
                a1b.release();
                assertEquals(1, locks(alice));
                a1.release();
                assertEquals(0, locks(null));
                assertTrue(!a1.isLockedByMe());

                //bob opens it again (also the object read-only before): editable and locked for bob
                asOtherClient(bob);
                Contact b2 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
                assertTrue(b2.prepareForEditing());
                assertTrue(b2.isLockedByMe());
                assertTrue(!b2.isReadOnly());
                assertTrue(b1.prepareForEditing(), "the former read-only object is editable again");
                assertTrue(!b1.isReadOnly());
                b2.setCity("Bonn");
                assertTrue(b2.save(true));
                assertEquals(1, locks(bob));
                b1.release();
                b2.release();
                assertEquals(0, locks(null));
            } finally {
                DatabaseObject.setAutoLockEnabled(false);
            }

            //manual lock without auto lock: blocks open and save of bob, unlock frees it
            asOtherClient(alice);
            Contact a2 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            assertTrue(a2.prepareForEditing());
            assertTrue(!a2.isLockedByMe(), "no auto lock");
            assertEquals(0, locks(null));
            assertTrue(a2.lock());
            assertTrue(a2.isLockedByMe());
            assertTrue(a2.lock(), "locking again is fine");
            assertEquals(1, locks(alice));

            asOtherClient(bob);
            Contact b3 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            assertTrue(!b3.lock(), "locked by alice");
            assertTrue(b3.hasLockConflict());
            Contact b4 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            assertTrue(!b4.prepareForEditing(), "opened by bob: read-only");
            Contact b5 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            b5.setCity("Overwritten");
            assertTrue(!b5.save(true), "save of bob blocked");
            assertTrue(b5.hasLockConflict());
            asOtherClient(alice);
            assertEquals("Bonn", ((Contact) DatabaseObject.getObject(Context.getContact(), id)).__getCity());
            a2.setCity("Köln");
            assertTrue(a2.save(true), "the lock holder saves");

            //unlock (the toggle of the toolbar) and lock again
            a2.release();
            assertTrue(!a2.isLockedByMe());
            assertEquals(0, locks(null));
            assertTrue(a2.lock());
            a2.release();

            asOtherClient(bob);
            Contact b6 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            assertTrue(b6.prepareForEditing());
            b6.setCity("Bonn");
            assertTrue(b6.save(true), "unlocked: bob saves");
            assertTrue(b3.lock(), "bob locks after the unlock");
            assertEquals(1, locks(bob));
            b3.release();

            //a lost connection, a restarted handler: lock and unlock still work (no stale statement)
            asOtherClient(alice);
            DatabaseConnection.getConnector().getConnection().close();
            Contact a3 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            DatabaseConnection.getConnector().getConnection().close();
            assertTrue(a3.lock(), "lock after the connection was closed");
            assertEquals(1, locks(alice));
            DatabaseConnection.getConnector().getConnection().close();
            a3.release();
            assertEquals(0, locks(null));
            QueryHandler.restart();
            assertTrue(a3.lock(), "lock after restart");
            assertEquals(1, locks(alice));
            QueryHandler.restart();
            assertTrue(!a3.isLockedByMe(), "restart forgets the locks of the former connection");
            assertTrue(a3.lock(), "the own lock row is taken over");
            a3.release();
            assertEquals(0, locks(null));

            //all locks of a user released at once (none skipped)
            java.util.List<Contact> many = new java.util.ArrayList<>();
            for (int i = 0; i < 7; i++) {
                Contact m = (Contact) DatabaseObject.getObject(Context.getContact(), newContact("Many " + i));
                assertTrue(m.lock());
                many.add(m);
            }
            assertEquals(7, mpv5.db.common.DatabaseObjectLock.countLockedFor(alice));
            asOtherClient(bob);
            Contact b7 = (Contact) DatabaseObject.getObject(Context.getContact(), id);
            assertTrue(b7.lock());
            asOtherClient(alice);
            assertEquals(7, locks(alice));
            mpv5.db.common.DatabaseObjectLock.releaseAllObjectsFor(alice);
            assertEquals(0, mpv5.db.common.DatabaseObjectLock.countLockedFor(alice));
            assertEquals(0, locks(alice));
            assertEquals(1, locks(bob), "the lock of another user stays");
            for (Contact m : many) {
                assertTrue(!m.isLockedByMe());
                assertTrue(m.lock(), "lockable again");
            }
            mpv5.db.common.DatabaseObjectLock.releaseAllObjectsFor(alice);
            asOtherClient(bob);
            mpv5.db.common.DatabaseObjectLock.releaseAllObjectsFor(bob);
            assertEquals(0, locks(null));
        } finally {
            DatabaseObject.setAutoLockEnabled(false);
            DatabaseConnection.shutdown();
        }
    }

    /**
     * Another program instance with this user: its own (empty) object cache
     */
    private static void asOtherClient(User u) {
        //each user acts as its own program (locks belong to a program)
        mpv5.db.common.DatabaseObjectLock.useInstanceId("test-" + u.__getIDS());
        User._setUser(u);
        DatabaseObject.clearCache();
    }

    private static int newContact(String name) {
        Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
        c.setCname(name);
        c.setisCustomer(true);
        c.setDateadded(new Date());
        assertTrue(c.save(true));
        return c.__getIDS();
    }

    /**
     * @param u null: all users
     * @return the number of lock rows
     */
    private static int locks(User u) throws Exception {
        Object[][] r = QueryHandler.getConnection().freeQuery("SELECT COUNT(*) FROM tablelock"
                + (u == null ? "" : " WHERE usersids = " + u.__getIDS()), mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
        return Integer.parseInt(String.valueOf(r[0][0]).trim());
    }

    /**
     * @param env the variable with a JDBC URL (jdbc:mysql://host:port/?user=..&amp;password=..)
     * @return host:port, user, password; null if the variable is not set
     */
    static String[] serverFromEnv(String env) {
        String url = System.getenv(env);
        if (url == null || url.isEmpty()) {
            return null;
        }
        java.net.URI u = java.net.URI.create(url.substring(5));
        Map<String, String> q = new HashMap<String, String>();
        for (String p : (u.getRawQuery() == null ? "" : u.getRawQuery()).split("&")) {
            int i = p.indexOf('=');
            if (i > 0) {
                q.put(p.substring(0, i), java.net.URLDecoder.decode(p.substring(i + 1), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return new String[]{u.getHost() + ":" + u.getPort(), q.getOrDefault("user", ""), q.getOrDefault("password", "")};
    }
}
