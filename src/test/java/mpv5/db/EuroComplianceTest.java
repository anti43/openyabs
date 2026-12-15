package mpv5.db;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.swing.SwingUtilities;
import javax.xml.parsers.DocumentBuilderFactory;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.Tax;
import mpv5.db.objects.User;
import mpv5.db.objects.ValueProperty;
import mpv5.handler.ContactService;
import mpv5.handler.ItemService;
import mpv5.handler.Privacy;
import mpv5.handler.TemplateHandler;
import mpv5.plugin.ExtensionManager;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.dialogs.Popup;
import mpv5.utils.export.EInvoiceValidator;
import mpv5.utils.export.ZugpferdFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Integration tests covering Euro-Compliance &amp; GoBD enhancements:
 * <ul>
 *   <li>Cross-border EN 16931 pre-flight blocking &amp; Factur-X PDF/A-3 / Peppol UBL 2.1 validation</li>
 *   <li>Yearly {@code SHA256SUMS} manifest verification &amp; tamper detection</li>
 *   <li>Payment-aware split Storno workflow (draft on paid vs immediate finalize on unpaid)</li>
 *   <li>Configurable retention (5-10y) deletion lock, expired-retention deletion &amp; GDPR {@link Privacy#check}</li>
 *   <li>OECD SAF-T 2.0 XML + GDPdU Z3 + {@code hash_chains.csv} + {@code SHA256SUMS.txt} auditor ZIP export</li>
 * </ul>
 */
class EuroComplianceTest {

    private ExtensionManager manager;
    private ExtensionManager.Installed gobdInstalled;
    private boolean dbStarted;

    @AfterEach
    void tearDown() throws Exception {
        if (manager != null && gobdInstalled != null) {
            try {
                if (SwingUtilities.isEventDispatchThread()) {
                    Popup.silently(() -> {
                        manager.stop(gobdInstalled);
                        return null;
                    });
                } else {
                    EInvoiceRoundTripTest.onEdt(() -> {
                        manager.stop(gobdInstalled);
                        return null;
                    });
                }
            } catch (Exception ignored) {
            }
            gobdInstalled = null;
            manager = null;
        }
        if (dbStarted) {
            dbStarted = false;
            DatabaseConnection.shutdown();
            DatabaseObject.clearCache();
            TemplateHandler.clearCache();
        }
    }

    @Test
    void fullEuroComplianceWorkflow(@TempDir Path tmp) throws Exception {
        setupCompany(tmp);

        manager = ExtensionManager.instance();
        gobdInstalled = manager.register(new org.openyabs.gobd.GobdCompliance());
        assertTrue(Popup.silently(() -> manager.start(gobdInstalled)), String.valueOf(gobdInstalled.getError()));
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && count("gobd_seal") == 0) {
            Thread.sleep(25);
        }

        Object gobdImpl = field(gobdInstalled.extension, "gobd");
        ExtensionContext ctx = (ExtensionContext) field(gobdImpl, "yabs");
        Object audit = newAudit(gobdImpl);

        // 1. Cross-border DE -> FR pre-flight blocking (missing buyer VAT-ID, missing BIC/Reverse Charge reason)
        Contact frInvalid = createCustomer("Client FR Ohne UStId", "FR", null, "fr-invalid@example.org", "Rue de Paris 1", "75001", "Paris", "FR-01");
        Item blockedFr = createInvoice(frInvalid, "RE-EU-BLOCK-1", "Consulting 0%", BigDecimal.ZERO, new BigDecimal("100.00"), new Date(), new Date(), Item.STATUS_IN_PROGRESS);
        assertEquals(Boolean.FALSE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, blockedFr, null),
                "DE->FR missing buyer VAT-ID and unexplained 0% Reverse Charge must block finalization");
        assertEquals(0, count("gobd_document_lock WHERE document_id = " + blockedFr.__getIDS()));

        // Create explicit 0% Intra-Community tax rule (category K / VATEX-EU-IC) for DE -> FR B2B
        Tax icTax = new Tax();
        icTax.setCname("IC 0%");
        icTax.setIdentifier("IC 0%");
        icTax.setTaxvalue(BigDecimal.ZERO);
        icTax.setCountry("DE");
        icTax.setCategorycode("K");
        icTax.setExemptioncode("VATEX-EU-IC");
        icTax.setExemptionnote("Innergemeinschaftliche Lieferung / Intra-Community Supply");
        icTax.setDateadded(new Date());
        icTax.setGroupsids(1);
        assertTrue(icTax.save(true));

        // 2. Cross-border DE -> FR ZUGFeRD / Factur-X PDF/A-3 archival + EInvoiceValidator + SHA256SUMS tamper check
        Contact frValid = createCustomer("ACME France SAS", "FR", "FR40303265045", "billing@acme-fr.example", "10 Avenue de France", "75013", "Paris", "FR-02");
        ContactService.saveContactTax(frValid, String.valueOf(icTax.__getIDS()));
        Item frZugferd = createInvoice(frValid, "RE-EU-FR-1", "Software License EU", BigDecimal.ZERO, new BigDecimal("250.00"), new Date(), new Date(), Item.STATUS_IN_PROGRESS);
        org.openyabs.gobd.EuroCompliance.PreFlightResult preFr = org.openyabs.gobd.EuroCompliance.preFlightCheck(ctx, frZugferd, false);
        assertTrue(preFr.valid, "Pre-flight must pass for DE->FR IC invoice: " + preFr.errors);
        assertEquals(Boolean.TRUE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, frZugferd, null),
                () -> "Valid DE->FR cross-border invoice should finalize as Factur-X/ZUGFeRD PDF/A-3: " + safeField(gobdImpl, "lastError"));
        assertEquals("ZUGFERD_PDFA3", String.valueOf(one("SELECT artifact_format FROM gobd_document_lock WHERE document_id = " + frZugferd.__getIDS())));
        String frDocNum = String.valueOf(one("SELECT document_number FROM gobd_document_lock WHERE document_id = " + frZugferd.__getIDS()));
        Path frPdf = Path.of(String.valueOf(one("SELECT archive_path FROM gobd_document_lock WHERE document_id = " + frZugferd.__getIDS())));
        assertTrue(Files.isRegularFile(frPdf));
        EInvoiceValidator.Result frVal = EInvoiceValidator.validate(frPdf.toFile());
        assertTrue(frVal.isValid(), "Factur-X PDF/A-3 must pass validator: " + frVal.getErrors());

        Path yearSums = frPdf.getParent().resolve("SHA256SUMS");
        assertTrue(Files.isRegularFile(yearSums), "Yearly SHA256SUMS manifest must exist");
        String origSums = Files.readString(yearSums, StandardCharsets.UTF_8);
        assertTrue(origSums.contains(sha256Hex(Files.readAllBytes(frPdf))));
        assertTrue(yearSums.toFile().setWritable(true));
        Files.writeString(yearSums, origSums.replaceFirst("^[0-9a-f]", origSums.startsWith("0") ? "1" : "0"), StandardCharsets.UTF_8);
        String tamperReport = String.valueOf(call(audit, "checkArchive", new Class<?>[0]));
        assertFalse(tamperReport.startsWith("OK"), "Tampered SHA256SUMS must fail checkArchive(): " + tamperReport);
        Files.writeString(yearSums, origSums, StandardCharsets.UTF_8);
        assertTrue(String.valueOf(call(audit, "checkArchive", new Class<?>[0])).startsWith("OK"));

        // 3. Cross-border DE -> AT Peppol UBL 2.1 XML + EInvoiceValidator
        ctx.settings().set("gobd.euroFormat", "PEPPOL_UBL");
        Contact atValid = createCustomer("Alpen GmbH", "AT", "ATU12345678", "e-invoice@alpen.example", "Ringstrasse 2", "1010", "Wien", "AT-01");
        Item atUbl = createInvoice(atValid, "RE-EU-AT-1", "Beratung Oesterreich", new BigDecimal("19"), new BigDecimal("500.00"), new Date(), new Date(), Item.STATUS_IN_PROGRESS);
        ValueProperty.addOrUpdateProperty(ZugpferdFile.KEY_BUYER_REFERENCE, "04011000-12345-67", atUbl);
        assertEquals(Boolean.TRUE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, atUbl, null),
                () -> "Valid DE->AT invoice should finalize as Peppol UBL 2.1 XML: " + safeField(gobdImpl, "lastError"));
        assertEquals("PEPPOL_UBL_XML", String.valueOf(one("SELECT artifact_format FROM gobd_document_lock WHERE document_id = " + atUbl.__getIDS())));
        String atDocNum = String.valueOf(one("SELECT document_number FROM gobd_document_lock WHERE document_id = " + atUbl.__getIDS()));
        Path atXml = Path.of(String.valueOf(one("SELECT archive_path FROM gobd_document_lock WHERE document_id = " + atUbl.__getIDS())));
        assertTrue(Files.isRegularFile(atXml));
        String xmlText = Files.readString(atXml, StandardCharsets.UTF_8);
        assertTrue(xmlText.contains("urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"), "Must be UBL 2.1 Invoice XML");
        EInvoiceValidator.Result ublVal = EInvoiceValidator.validate(atXml.toFile());
        assertTrue(ublVal.isValid(), "Peppol UBL 2.1 XML must pass EInvoiceValidator: " + ublVal.getErrors());

        // Switch format back to ZUGFERD for remaining tests
        ctx.settings().set("gobd.euroFormat", "ZUGFERD");

        // 4. Split Storno workflow: unpaid vs paid
        Contact deCustomer = createCustomer("Inland Kunde GmbH", "DE", "DE111111111", "de@example.org", "Marktplatz 3", "50667", "Koeln", "DE-01");
        Item invUnpaid = createInvoice(deCustomer, "RE-DOM-UNPAID", "Werkleistung", new BigDecimal("19"), new BigDecimal("100.00"), new Date(), new Date(), Item.STATUS_IN_PROGRESS);
        assertEquals(Boolean.TRUE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, invUnpaid, null),
                () -> "Domestic unpaid finalize failed: " + safeField(gobdImpl, "lastError"));
        assertEquals(Boolean.TRUE, call(gobdImpl, "stornoDocument", new Class<?>[]{Item.class}, invUnpaid),
                () -> "Unpaid storno failed: " + safeField(gobdImpl, "lastError"));
        assertEquals("CANCELLED", String.valueOf(one("SELECT status FROM gobd_document_lock WHERE document_id = " + invUnpaid.__getIDS())),
                "Unpaid finalized invoice must be cancelled immediately by stornoDocument");
        assertEquals(1, count("gobd_document_lock WHERE cancels_document_id = " + invUnpaid.__getIDS() + " AND status = 'FINALIZED'"));

        Item invPaid = createInvoice(deCustomer, "RE-DOM-PAID", "Lieferung bezahlt", new BigDecimal("19"), new BigDecimal("200.00"), new Date(), new Date(), Item.STATUS_PAID);
        EInvoiceRoundTripTest.onEdt(() -> null);
        // Ensure paid invoice is finalized (either auto-finalized or explicit)
        if (count("gobd_document_lock WHERE document_id = " + invPaid.__getIDS()) == 0) {
            assertEquals(Boolean.TRUE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, invPaid, null),
                    () -> "Paid finalize failed: " + safeField(gobdImpl, "lastError"));
        }
        assertEquals(1, count("gobd_document_lock WHERE document_id = " + invPaid.__getIDS()));
        assertEquals(Boolean.TRUE, call(gobdImpl, "stornoDocument", new Class<?>[]{Item.class}, invPaid),
                () -> "Paid storno draft failed: " + safeField(gobdImpl, "lastError"));
        assertEquals("FINALIZED", String.valueOf(one("SELECT status FROM gobd_document_lock WHERE document_id = " + invPaid.__getIDS())),
                "Paid invoice must stay FINALIZED while cancellation credit note is in draft state");
        Object stornoDraftId = one("SELECT ids FROM items WHERE inttype = " + Item.TYPE_CREDIT + " AND refinvoiceids = " + invPaid.__getIDS() + " ORDER BY ids DESC");
        assertNotNull(stornoDraftId);
        Item stornoDraft = (Item) DatabaseObject.getObject(Context.getCredit(), ((Number) stornoDraftId).intValue());
        assertEquals(Item.STATUS_IN_PROGRESS, stornoDraft.__getIntstatus());
        assertEquals(1, count("gobd_audit_log WHERE entity_type = 'STORNO_DRAFT' AND entity_id = " + stornoDraft.__getIDS() + " AND action = 'STORNO_DRAFT_CREATED'"));

        Object views = newViews(gobdImpl);
        List<String> draftBtns = bannerButtons(views, stornoDraft);
        assertTrue(draftBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openCancelledTabBtn")),
                "Storno draft banner must expose Open Invoice in Tab button: " + draftBtns);
        assertTrue(draftBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.finalizeStornoBtn")),
                "Storno draft banner must expose Finalize button: " + draftBtns);

        assertEquals(Boolean.TRUE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, stornoDraft, null),
                () -> "Finalizing storno draft with null cancelsDocId must auto-link and cancel original: " + safeField(gobdImpl, "lastError"));
        assertEquals("CANCELLED", String.valueOf(one("SELECT status FROM gobd_document_lock WHERE document_id = " + invPaid.__getIDS())));
        assertEquals(1, count("gobd_document_lock WHERE document_id = " + stornoDraft.__getIDS() + " AND cancels_document_id = " + invPaid.__getIDS()));

        Item stornoFinal = (Item) DatabaseObject.getObject(Context.getCredit(), stornoDraft.__getIDS());
        List<String> stornoBtns = bannerButtons(views, stornoFinal);
        assertTrue(stornoBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openArchiveBtn")),
                "Finalized storno banner must expose Open Archived File button: " + stornoBtns);
        assertTrue(stornoBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openCancelledBtn")),
                "Finalized storno banner must expose Cancelled Invoice (PDF) button: " + stornoBtns);
        assertTrue(stornoBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openCancelledTabBtn")),
                "Finalized storno banner must expose Open Invoice in Tab button: " + stornoBtns);

        Item cancelledOrig = (Item) DatabaseObject.getObject(Context.getInvoice(), invPaid.__getIDS());
        List<String> origBtns = bannerButtons(views, cancelledOrig);
        assertTrue(origBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openArchiveBtn")),
                "Cancelled original banner must expose Open Archived File button: " + origBtns);
        assertTrue(origBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openStornoBtn")),
                "Cancelled original banner must expose Cancellation (PDF) button: " + origBtns);
        assertTrue(origBtns.contains(org.openyabs.gobd.GobdI18n.tr(ctx, "views.openStornoTabBtn")),
                "Cancelled original banner must expose Open Cancellation in Tab button: " + origBtns);

        // 5. Configurable retention: block active delete, allow delete after 5y expiry, verify Privacy.check
        assertFalse(Popup.silently(() -> invUnpaid.delete()), "Locked recent invoice must be blocked from deletion");
        assertTrue(count("gobd_audit_log WHERE action = 'BLOCKED_DELETE' AND entity_id = " + invUnpaid.__getIDS()) >= 1);

        Privacy.Report privReport = Privacy.check(frValid);
        LocalDate expectedFrUntil = LocalDate.of(LocalDate.now().getYear() + 10, 12, 31);
        assertNotNull(privReport.keepUntil);
        assertEquals(expectedFrUntil, privReport.keepUntil.toInstant().atZone(ZoneId.systemDefault()).toLocalDate());

        ctx.settings().set("gobd.country", "LV");
        ctx.settings().set("gobd.retentionYears", "5");
        Date old2018 = java.sql.Date.valueOf("2018-06-15");
        Item aged2018 = createInvoice(deCustomer, "RE-2018-OLD", "Alte Rechnung 2018", new BigDecimal("19"), new BigDecimal("50.00"), old2018, old2018, Item.STATUS_IN_PROGRESS);
        assertEquals(Boolean.TRUE, call(gobdImpl, "finalizeDocument", new Class<?>[]{Item.class, Long.class}, aged2018, null),
                () -> "Aged 2018 finalize failed: " + safeField(gobdImpl, "lastError"));
        int agedId = aged2018.__getIDS();
        assertTrue(Popup.silently(() -> aged2018.delete()), "Invoice past configured 5-year retention (2023-12-31) must be deletable");
        assertTrue(count("gobd_audit_log WHERE action = 'RETENTION_EXPIRED_DELETED' AND entity_id = " + agedId) >= 1);
        ctx.settings().set("gobd.country", "DE");
        ctx.settings().set("gobd.retentionYears", "10");

        // 6. Combined OECD SAF-T 2.0 + GoBD Z3 auditor archive export
        int curYear = LocalDate.now().getYear();
        Path zipPath = (Path) call(audit, "exportAuditArchive", new Class<?>[]{LocalDate.class, LocalDate.class},
                LocalDate.of(curYear, 1, 1), LocalDate.of(curYear, 12, 31));
        assertTrue(Files.isRegularFile(zipPath));

        Map<String, String> manifests = new LinkedHashMap<>();
        Map<String, String> actualHashes = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            ZipEntry saftEntry = zf.getEntry("saft.xml");
            assertNotNull(saftEntry, "Auditor ZIP must contain saft.xml");
            assertNotNull(zf.getEntry("index.xml"), "Auditor ZIP must contain index.xml");
            assertNotNull(zf.getEntry("gdpdu-01-09-2004.dtd"), "Auditor ZIP must contain DTD");
            assertNotNull(zf.getEntry("hash_chains.csv"), "Auditor ZIP must contain hash_chains.csv");
            assertNotNull(zf.getEntry("VERFAHRENSDOKUMENTATION_TECHNIK.txt"), "Auditor ZIP must contain procedures doc");
            ZipEntry sumsEntry = zf.getEntry("SHA256SUMS.txt");
            assertNotNull(sumsEntry, "Auditor ZIP must contain SHA256SUMS.txt");

            String saftXml;
            try (InputStream is = zf.getInputStream(saftEntry)) {
                saftXml = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    new java.io.ByteArrayInputStream(saftXml.getBytes(StandardCharsets.UTF_8)));
            assertTrue(saftXml.contains("urn:OECD:StandardAuditFile-Tax:2.00"));
            assertTrue(saftXml.contains("<SalesInvoices>"));
            assertTrue(saftXml.contains(frDocNum));
            assertTrue(saftXml.contains(atDocNum));

            String sumsText;
            try (InputStream is = zf.getInputStream(sumsEntry)) {
                sumsText = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            for (String line : sumsText.split("\\R")) {
                if (!line.isBlank()) {
                    String[] parts = line.split("  ", 2);
                    assertEquals(2, parts.length, line);
                    manifests.put(parts[1], parts[0]);
                }
            }
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (!e.isDirectory() && !"SHA256SUMS.txt".equals(e.getName())) {
                    try (InputStream is = zf.getInputStream(e)) {
                        actualHashes.put(e.getName(), sha256Hex(is.readAllBytes()));
                    }
                }
            }
        }
        assertFalse(manifests.isEmpty());
        assertEquals(actualHashes, manifests, "Every auditor ZIP entry SHA-256 must match SHA256SUMS.txt");
    }

    private void setupCompany(Path tmp) throws Exception {
        EInvoiceRoundTripTest.newInstallation(tmp);
        dbStarted = true;
        User admin = User.getCurrentUser();
        for (String[] kv : new String[][]{
            {"business", "Wir GmbH"},
            {"street", "Hauptstr. 1"},
            {"zip", "50667"},
            {"city", "K\u00f6ln"},
            {"country", "DE"},
            {"vatid", "DE999999999"},
            {"account1", "DE999999999"},
            {"taxnumber", "214/5678/9012"},
            {"email", "info@wir.example"},
            {"phone", "0221 123"},
            {"iban", "DE02120300000000202051"},
            {"account", "DE02120300000000202051"},
            {"bic", "BYLADEM1001"},
            {"banknumber", "BYLADEM1001"},
            {"bankname", "Bank"},
            {"peppolid", "9930:DE999999999"}
        }) {
            admin.changeProperty("companyinfo." + kv[0], kv[1]);
        }
        admin.saveProperties();
    }

    private static Contact createCustomer(String name, String country, String vatId, String email,
            String street, String zip, String city, String cnum) throws Exception {
        Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
        c.setCname(name);
        c.setCompany(name);
        c.setCNumber(cnum);
        c.setStreet(street);
        c.setZip(zip);
        c.setCity(city);
        c.setCountry(country);
        if (vatId != null) {
            c.settaxnumber(vatId);
        }
        c.setMailaddress(email);
        c.setisCustomer(true);
        c.setDateadded(new Date());
        assertTrue(c.save(true));
        return c;
    }

    private static Item createInvoice(Contact customer, String number, String desc, BigDecimal taxPct, BigDecimal net,
            Date issueDate, Date serviceDate, int status) throws Exception {
        Item inv = (Item) DatabaseObject.getObject(Context.getInvoice());
        inv.setInttype(Item.TYPE_INVOICE);
        inv.setCnumber(number);
        inv.setCname(number);
        inv.setContactsids(customer.__getIDS());
        inv.setAccountsids(1);
        inv.setGroupsids(1);
        inv.setDateadded(issueDate);
        inv.setDatetodo(serviceDate);
        inv.setDateend(issueDate);
        inv.setIntstatus(Item.STATUS_IN_PROGRESS);
        assertTrue(inv.save(true));

        SubItem pos = new SubItem();
        pos.setItemsids(inv.__getIDS());
        pos.setCname(desc);
        pos.setDescription(desc);
        pos.setQuantityvalue(BigDecimal.ONE);
        pos.setExternalvalue(net);
        pos.setInternalvalue(net);
        pos.setTaxpercentvalue(taxPct);
        pos.setMeasure("Stk");
        pos.setOrdernr(1);
        pos.setDateadded(issueDate);
        assertTrue(pos.save(true));

        ItemService.updateTotals(inv);
        Item updated = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
        if (issueDate != null || status != Item.STATUS_IN_PROGRESS) {
            if (issueDate != null) {
                updated.setDateadded(issueDate);
            }
            if (status != Item.STATUS_IN_PROGRESS) {
                updated.setIntstatus(status);
            }
            assertTrue(updated.save(true));
            updated = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
        }
        return updated;
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Object one(String sql) throws Exception {
        Object[][] d = QueryHandler.getConnection().freeQuery(sql, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
        return d == null || d.length == 0 ? null : d[0][0];
    }

    private static int count(String fromWhere) throws Exception {
        return Integer.parseInt(String.valueOf(one("SELECT COUNT(*) FROM " + fromWhere)));
    }

    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static Object safeField(Object o, String name) {
        try {
            return field(o, name);
        } catch (Exception e) {
            return e.toString();
        }
    }

    private static Object call(Object o, String method, Class<?>[] types, Object... args) throws Exception {
        Method m = o.getClass().getDeclaredMethod(method, types);
        m.setAccessible(true);
        return EInvoiceRoundTripTest.onEdt(() -> {
            try {
                return m.invoke(o, args);
            } catch (java.lang.reflect.InvocationTargetException ite) {
                Throwable cause = ite.getCause();
                if (cause instanceof Exception ex) {
                    throw ex;
                }
                throw ite;
            }
        });
    }

    private static Object newAudit(Object g) throws Exception {
        Constructor<?> c = Class.forName("org.openyabs.gobd.Audit").getDeclaredConstructor(g.getClass());
        c.setAccessible(true);
        return c.newInstance(g);
    }

    private static Object newViews(Object g) throws Exception {
        Constructor<?> c = Class.forName("org.openyabs.gobd.Views").getDeclaredConstructor(g.getClass());
        c.setAccessible(true);
        return c.newInstance(g);
    }

    private static List<String> bannerButtons(Object views, Item doc) throws Exception {
        Method decorate = views.getClass().getDeclaredMethod("decorate", mpv5.ui.panels.DataPanel.class);
        decorate.setAccessible(true);
        java.util.concurrent.atomic.AtomicReference<javax.swing.JComponent> bannerRef = new java.util.concurrent.atomic.AtomicReference<>();
        mpv5.ui.panels.DataPanel proxy = (mpv5.ui.panels.DataPanel) java.lang.reflect.Proxy.newProxyInstance(
                mpv5.ui.panels.DataPanel.class.getClassLoader(),
                new Class<?>[]{mpv5.ui.panels.DataPanel.class},
                (p, m, args) -> {
                    String n = m.getName();
                    if ("getDataOwner".equals(n)) {
                        return doc;
                    }
                    if ("setPluginBanner".equals(n) && args != null && args.length == 1) {
                        bannerRef.set((javax.swing.JComponent) args[0]);
                        return null;
                    }
                    if (m.getReturnType() == boolean.class) {
                        return Boolean.FALSE;
                    }
                    return null;
                });
        EInvoiceRoundTripTest.onEdt(() -> {
            decorate.invoke(views, proxy);
            return null;
        });
        List<String> labels = new java.util.ArrayList<>();
        collectButtonLabels(bannerRef.get(), labels);
        return labels;
    }

    private static void collectButtonLabels(java.awt.Component comp, List<String> out) {
        if (comp instanceof javax.swing.JButton btn) {
            out.add(btn.getText());
        } else if (comp instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                collectButtonLabels(child, out);
            }
        }
    }
}
