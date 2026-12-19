package mpv5.db;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.User;
import mpv5.handler.ItemService;
import mpv5.handler.Payments;
import mpv5.handler.TemplateHandler;
import mpv5.plugin.ExtensionManager;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.panels.DataPanel;
import mpv5.ui.panels.ModernItemPanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies GoBD auto-finalization when invoices become {@link Item#STATUS_PAID}
 * (keeping {@code STATUS_PAID} intact), clearer GoBD banners for unfinalized
 * settled invoices, and batch finalization of unfinalized legacy invoices.
 */
class GobdPaidFinalizeTest {

    private ExtensionManager manager;
    private ExtensionManager.Installed gobdInstalled;
    private boolean dbStarted;
    private boolean panelOpened;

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
            if (panelOpened) {
                panelOpened = false;
                waitForTemplates(Item.TYPE_INVOICE);
            }
            DatabaseConnection.shutdown();
            DatabaseObject.clearCache();
            TemplateHandler.clearCache();
        }
    }

    @Test
    void paidAutoFinalizeLegacyBannerAndBatchFinalize(@TempDir Path tmp) throws Exception {
        setupDbWithCompanyInfo(tmp);
        Contact validCustomer = createCustomer("GoBD Kunde GmbH", true);
        Contact incompleteCustomer = createCustomer("Ohne Adresse", false);

        // 1. Legacy records created BEFORE starting the GoBD plugin
        Item legacyPaid = createInvoice(validCustomer, "RE-LEG-001", "Alt Bezahlt", new BigDecimal("100.00"), Item.STATUS_PAID);
        Item legacyFinished = createInvoice(validCustomer, "RE-LEG-002", "Alt Abgeschlossen", new BigDecimal("200.00"), Item.STATUS_FINISHED);
        Item legacyIncomplete = createInvoice(incompleteCustomer, "RE-LEG-003", "Alt Unvollstaendig", new BigDecimal("380.00"), Item.STATUS_PAID);
        Item openDraft = createInvoice(validCustomer, "RE-DRF-004", "Entwurf", new BigDecimal("40.00"), Item.STATUS_IN_PROGRESS);

        startGobd();
        Object gobdImpl = field(gobdInstalled.extension, "gobd");

        // 2. View test (when display is available): unfinalized paid invoice shows warning badge, not ENTWURF
        if (!GraphicsEnvironment.isHeadless()) {
            panelOpened = true;
            ModernItemPanel panel = EInvoiceRoundTripTest.onEdt(() -> {
                ModernItemPanel p = new ModernItemPanel(Context.getInvoice(), Item.TYPE_INVOICE);
                p.setDataOwner(legacyPaid, true);
                return p;
            });
            flushUi();

            JLabel badge = EInvoiceRoundTripTest.onEdt(() -> (JLabel) panel.getClientProperty(DataPanel.PROPERTY_PLUGIN_BADGE));
            assertNotNull(badge, "GoBD badge should be set on unfinalized paid invoice");
            assertEquals("NICHT FESTGESCHRIEBEN", EInvoiceRoundTripTest.onEdt(badge::getText),
                    "unfinalized paid invoice must not show misleading ENTWURF badge");

            JPanel statusBanner = EInvoiceRoundTripTest.onEdt(() -> {
                Field f = ModernItemPanel.class.getDeclaredField("statusBanner");
                f.setAccessible(true);
                return (JPanel) f.get(panel);
            });
            assertTrue(EInvoiceRoundTripTest.onEdt(panel::isStatusLocked));
            assertFalse(EInvoiceRoundTripTest.onEdt(statusBanner::isVisible),
                    "GoBD warning banner must suppress core status banner so banners do not stack");

            EInvoiceRoundTripTest.onEdt(() -> {
                panel.setDataOwner(openDraft, true);
                return null;
            });
            flushUi();
            JLabel draftBadge = EInvoiceRoundTripTest.onEdt(() -> (JLabel) panel.getClientProperty(DataPanel.PROPERTY_PLUGIN_BADGE));
            assertNotNull(draftBadge);
            assertEquals("ENTWURF", EInvoiceRoundTripTest.onEdt(draftBadge::getText));
        }

        // 3. Batch finalization of settled legacy invoices
        long pendingBefore = (Long) invokeNoArg(gobdImpl, "countUnfinalizedSettledInvoices");
        assertEquals(3L, pendingBefore, "should count settled unfinalized invoices (paid + finished + incomplete, not draft)");

        Object result = invokeNoArg(gobdImpl, "finalizeUnfinalizedSettledInvoices");
        assertEquals(2, field(result, "finalized", Integer.class), "valid paid + finished invoices must be finalized");
        assertEquals(1, field(result, "skipped", Integer.class), "incomplete invoice must be skipped");
        @SuppressWarnings("unchecked")
        List<String> skippedDetails = (List<String>) field(result, "skippedDetails", List.class);
        assertEquals(1, skippedDetails.size());
        assertTrue(skippedDetails.get(0).contains(legacyIncomplete.__getCnumber()), String.valueOf(skippedDetails));

        assertEquals(1, count("gobd_document_lock WHERE document_id = " + legacyPaid.__getIDS()));
        assertEquals(Item.STATUS_PAID, ((Item) DatabaseObject.getObject(Context.getInvoice(), legacyPaid.__getIDS())).__getIntstatus(),
                "batch finalize must preserve STATUS_PAID");
        assertEquals(1, count("gobd_document_lock WHERE document_id = " + legacyFinished.__getIDS()));
        assertEquals(Item.STATUS_FINISHED, ((Item) DatabaseObject.getObject(Context.getInvoice(), legacyFinished.__getIDS())).__getIntstatus());
        assertEquals(0, count("gobd_document_lock WHERE document_id = " + legacyIncomplete.__getIDS()));
        assertEquals(0, count("gobd_document_lock WHERE document_id = " + openDraft.__getIDS()),
                "open drafts must not be batch-finalized");
        assertEquals(1L, invokeNoArg(gobdImpl, "countUnfinalizedSettledInvoices"));

        // 4. Live auto-finalization when invoices become STATUS_PAID
        // Case A: open invoice saved as STATUS_PAID directly
        Item inv1 = createInvoice(validCustomer, "RE-AUTO-001", "Leistung 1", new BigDecimal("100.00"), Item.STATUS_IN_PROGRESS);
        assertEquals(0, count("gobd_document_lock WHERE document_id = " + inv1.__getIDS()));

        inv1.setIntstatus(Item.STATUS_PAID);
        assertTrue(Popup.silently(() -> inv1.save(true)), "saving invoice as STATUS_PAID");

        Item reloaded1 = (Item) DatabaseObject.getObject(Context.getInvoice(), inv1.__getIDS());
        assertEquals(Item.STATUS_PAID, reloaded1.__getIntstatus(), "STATUS_PAID must be preserved after auto-finalization");
        assertEquals(1, count("gobd_document_lock WHERE document_id = " + inv1.__getIDS()),
                "paid invoice must be auto-finalized");
        File archived1 = new File(String.valueOf(one("SELECT archive_path FROM gobd_document_lock WHERE document_id = " + inv1.__getIDS())));
        assertTrue(archived1.isFile(), "archived file must exist: " + archived1);

        // Case B: invoice paid in full via Payments.add
        Item inv2 = createInvoice(validCustomer, "RE-PAY-002", "Leistung 2", new BigDecimal("100.00"), Item.STATUS_IN_PROGRESS);
        assertEquals(0, count("gobd_document_lock WHERE document_id = " + inv2.__getIDS()));

        assertTrue(Popup.silently(() -> Payments.add(inv2, new BigDecimal("119.00"), new Date(), "Ueberweisung")));

        Item reloaded2 = (Item) DatabaseObject.getObject(Context.getInvoice(), inv2.__getIDS());
        assertEquals(Item.STATUS_PAID, reloaded2.__getIntstatus(), "STATUS_PAID must stay after payment finalization");
        assertEquals(1, count("gobd_document_lock WHERE document_id = " + inv2.__getIDS()),
                "fully paid invoice must be auto-finalized");

        // Case C: paid invoice with missing mandatory customer address saves cleanly without breaking or throwing
        Item inv3 = createInvoice(incompleteCustomer, "RE-INC-003", "Bar", new BigDecimal("300.00"), Item.STATUS_IN_PROGRESS);
        inv3.setIntstatus(Item.STATUS_PAID);
        assertTrue(Popup.silently(() -> inv3.save(true)), "incomplete paid invoice save must succeed without blocking dialog");
        assertEquals(Item.STATUS_PAID, ((Item) DatabaseObject.getObject(Context.getInvoice(), inv3.__getIDS())).__getIntstatus());
        assertEquals(0, count("gobd_document_lock WHERE document_id = " + inv3.__getIDS()),
                "incomplete invoice must not be finalized");

        // 5. Verify archive integrity of all finalized invoices
        String archiveResult = String.valueOf(invokeNoArg(newAudit(gobdImpl), "checkArchive"));
        assertTrue(archiveResult.startsWith("OK"), archiveResult);
    }

    private void setupDbWithCompanyInfo(Path tmp) throws Exception {
        EInvoiceRoundTripTest.newInstallation(tmp);
        dbStarted = true;
        User admin = User.getCurrentUser();
        for (String[] kv : new String[][]{{"business", "Wir GmbH"}, {"street", "Hauptstr. 1"}, {"zip", "50667"},
            {"city", "K\u00f6ln"}, {"country", "DE"}, {"vatid", "DE999999999"}, {"email", "info@wir.example"},
            {"phone", "0221 123"}, {"iban", "DE02120300000000202051"}}) {
            admin.changeProperty("companyinfo." + kv[0], kv[1]);
        }
        admin.saveProperties();
    }

    private void startGobd() throws Exception {
        manager = ExtensionManager.instance();
        gobdInstalled = manager.register(new org.openyabs.gobd.GobdCompliance());
        assertTrue(Popup.silently(() -> manager.start(gobdInstalled)), String.valueOf(gobdInstalled.getError()));
        // Wait for asynchronous initial inventory seal to finish so DB shutdown is clean
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && count("gobd_seal") == 0) {
            Thread.sleep(25);
        }
    }

    private static Contact createCustomer(String name, boolean withAddress) throws Exception {
        Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
        c.setCname(name);
        c.setCompany(name);
        if (withAddress) {
            c.setStreet("Ringstr. 5");
            c.setZip("50667");
            c.setCity("K\u00f6ln");
            c.setCountry("DE");
        }
        c.setisCustomer(true);
        c.setDateadded(new Date());
        assertTrue(c.save(true));
        return c;
    }

    private static Item createInvoice(Contact customer, String number, String desc, BigDecimal net, int status) throws Exception {
        Item inv = (Item) DatabaseObject.getObject(Context.getInvoice());
        inv.setInttype(Item.TYPE_INVOICE);
        inv.setCnumber(number);
        inv.setCname(number);
        inv.setContactsids(customer.__getIDS());
        inv.setAccountsids(1);
        inv.setGroupsids(1);
        inv.setDateadded(new Date());
        inv.setDatetodo(new Date());
        inv.setDateend(new Date());
        inv.setIntstatus(Item.STATUS_IN_PROGRESS);
        assertTrue(inv.save(true));

        SubItem pos = new SubItem();
        pos.setItemsids(inv.__getIDS());
        pos.setCname(desc);
        pos.setDescription(desc);
        pos.setQuantityvalue(BigDecimal.ONE);
        pos.setExternalvalue(net);
        pos.setInternalvalue(net);
        pos.setTaxpercentvalue(new BigDecimal("19"));
        pos.setMeasure("Stk");
        pos.setOrdernr(1);
        pos.setDateadded(new Date());
        assertTrue(pos.save(true));

        ItemService.updateTotals(inv);
        Item updated = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
        if (status != Item.STATUS_IN_PROGRESS) {
            updated.setIntstatus(status);
            assertTrue(updated.save(true));
            updated = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
        }
        return updated;
    }

    private static void flushUi() throws Exception {
        for (int i = 0; i < 3; i++) {
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    private static void waitForTemplates(int type) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline && !TemplateHandler.isLoaded(1L, type)) {
            Thread.sleep(25);
        }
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

    private static <T> T field(Object o, String name, Class<T> type) throws Exception {
        return type.cast(field(o, name));
    }

    private static Object invokeNoArg(Object target, String method) throws Exception {
        Method m = target.getClass().getDeclaredMethod(method);
        m.setAccessible(true);
        return Popup.silently(() -> m.invoke(target));
    }

    private static Object newAudit(Object g) throws Exception {
        Constructor<?> c = Class.forName("org.openyabs.gobd.Audit").getDeclaredConstructor(g.getClass());
        c.setAccessible(true);
        return c.newInstance(g);
    }
}
