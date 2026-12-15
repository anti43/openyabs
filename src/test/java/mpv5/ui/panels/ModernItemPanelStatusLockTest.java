package mpv5.ui.panels;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseInstallation;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.User;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.handler.ItemService;
import mpv5.handler.TemplateHandler;
import mpv5.ui.beans.LabeledTextField;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.toolbars.ModernCommandBar;
import mpv5.ui.toolbars.RecordActions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies core status-based content protection in {@link ModernItemPanel}
 * when an invoice-like document is paid or cancelled (without GoBD plugin),
 * and that changing the status dropdown unlocks editing again.
 */
class ModernItemPanelStatusLockTest {

    private boolean dbStarted;

    @AfterEach
    void tearDown() throws Exception {
        if (!dbStarted) {
            return;
        }
        dbStarted = false;
        waitForTemplates(Item.TYPE_INVOICE);
        DatabaseConnection.shutdown();
        DatabaseObject.clearCache();
        TemplateHandler.clearCache();
    }

    @Test
    void lockedStatusAppliesOnlyToPaidAndCancelledInvoices() {
        for (int type : new int[]{Item.TYPE_INVOICE, Item.TYPE_CREDIT, Item.TYPE_DEPOSIT, Item.TYPE_PART_PAYMENT}) {
            assertTrue(ModernItemPanel.isLockedStatus(type, Item.STATUS_PAID));
            assertTrue(ModernItemPanel.isLockedStatus(type, Item.STATUS_CANCELLED));
            assertFalse(ModernItemPanel.isLockedStatus(type, Item.STATUS_QUEUED));
            assertFalse(ModernItemPanel.isLockedStatus(type, Item.STATUS_IN_PROGRESS));
            assertFalse(ModernItemPanel.isLockedStatus(type, Item.STATUS_PAUSED));
            assertFalse(ModernItemPanel.isLockedStatus(type, Item.STATUS_FINISHED));
        }
        for (int nonInvoice : new int[]{Item.TYPE_OFFER, Item.TYPE_ORDER}) {
            for (int status : new int[]{Item.STATUS_QUEUED, Item.STATUS_IN_PROGRESS, Item.STATUS_PAUSED,
                Item.STATUS_FINISHED, Item.STATUS_PAID, Item.STATUS_CANCELLED}) {
                assertFalse(ModernItemPanel.isLockedStatus(nonInvoice, status));
            }
        }
    }

    @Test
    void paidAndCancelledInvoicesLockContentUntilStatusChanges(@TempDir Path tmp) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display");
        newInstallation(tmp);
        dbStarted = true;

        Contact customer = createCustomer("Status Lock Kunde GmbH");
        Item invoice = createInvoice(customer, "RE-LOCK-1", "Beratung", new BigDecimal("100.00"), Item.STATUS_IN_PROGRESS);

        ModernItemPanel panel = onEdt(() -> {
            ModernItemPanel p = new ModernItemPanel(Context.getInvoice(), Item.TYPE_INVOICE);
            p.setDataOwner(invoice, true);
            return p;
        });
        flushUi();

        JPanel statusBanner = onEdt(() -> findByName(panel, "statusLockBanner", JPanel.class));
        assertNotNull(statusBanner, "statusLockBanner must exist");
        JLabel statusBannerLabel = field(panel, "statusBannerLabel", JLabel.class);
        LabeledTextField nameField = field(panel, "name", LabeledTextField.class);
        ItemPositionsTable posTable = field(panel, "positions", ItemPositionsTable.class);
        ModernCommandBar bar = field(panel, "tb", ModernCommandBar.class);
        JMenuItem deleteBtn = field(bar, "delete", JMenuItem.class);

        // Open invoice is editable and banner is hidden
        assertFalse(onEdt(panel::isStatusLocked));
        assertFalse(onEdt(panel::isContentLocked));
        assertFalse(onEdt(statusBanner::isVisible));
        assertTrue(onEdt(() -> nameField.getTextField().isEnabled()));
        assertTrue(onEdt(posTable::isEditable));
        assertTrue(onEdt(deleteBtn::isEnabled));

        // Transition via dropdown and save as PAID
        onEdt(() -> {
            panel.setItemStatus(Item.STATUS_PAID);
            RecordActions.save(panel);
            return null;
        });
        flushUi();

        assertTrue(onEdt(panel::isStatusLocked), "paid invoice must be status-locked");
        assertFalse(onEdt(panel::isContentLocked), "core status lock must remain separate from plugin lock");
        assertTrue(onEdt(statusBanner::isVisible), "core status banner must be visible");
        assertEquals(String.format(Messages.ITEM_STATUS_LOCKED.toString(), Item.getStatusString(Item.STATUS_PAID)),
                onEdt(statusBannerLabel::getText));
        assertFalse(onEdt(() -> nameField.getTextField().isEnabled()), "content fields must be disabled");
        assertFalse(onEdt(posTable::isEditable), "positions table must be disabled");
        assertFalse(onEdt(deleteBtn::isEnabled), "delete button must be disabled");

        // RecordActions.delete must be a no-op while status-locked
        onEdt(() -> {
            RecordActions.delete(panel);
            return null;
        });
        assertNotNull(DatabaseObject.getObject(Context.getInvoice(), invoice.__getIDS(), false),
                "status-locked invoice must not be deleted");

        // Changing the status dropdown unlocks fields, positions, delete and hides banner
        onEdt(() -> {
            panel.setItemStatus(Item.STATUS_FINISHED);
            return null;
        });
        flushUi();

        assertFalse(onEdt(panel::isStatusLocked), "changing status dropdown must unlock status protection");
        assertFalse(onEdt(statusBanner::isVisible), "core status banner must hide once status changes");
        assertTrue(onEdt(() -> nameField.getTextField().isEnabled()));
        assertTrue(onEdt(posTable::isEditable));
        assertTrue(onEdt(deleteBtn::isEnabled));

        // Setting status back to PAID locks again; a plugin banner suppresses the core banner to prevent stacking
        onEdt(() -> {
            panel.setItemStatus(Item.STATUS_PAID);
            return null;
        });
        flushUi();
        assertTrue(onEdt(panel::isStatusLocked));
        assertTrue(onEdt(statusBanner::isVisible));

        onEdt(() -> {
            panel.setPluginBanner(new JPanel());
            return null;
        });
        flushUi();
        assertTrue(onEdt(panel::isStatusLocked));
        assertFalse(onEdt(statusBanner::isVisible), "plugin banner must suppress core status banner");

        // Cancelled invoice is also status-locked with cancelled status message
        Item cancelled = createInvoice(customer, "RE-LOCK-2", "Storno-Test", new BigDecimal("50.00"), Item.STATUS_CANCELLED);
        onEdt(() -> {
            panel.setDataOwner(cancelled, true);
            return null;
        });
        flushUi();
        assertTrue(onEdt(panel::isStatusLocked));
        assertTrue(onEdt(statusBanner::isVisible));
        assertEquals(String.format(Messages.ITEM_STATUS_LOCKED.toString(), Item.getStatusString(Item.STATUS_CANCELLED)),
                onEdt(statusBannerLabel::getText));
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

    private static <T> T field(Object target, String name, Class<T> type) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return type.cast(f.get(target));
    }

    private static <T extends Component> T findByName(Container root, String name, Class<T> type) {
        List<Component> all = new ArrayList<>();
        collect(root, all);
        for (Component c : all) {
            if (type.isInstance(c) && name.equals(c.getName())) {
                return type.cast(c);
            }
        }
        return null;
    }

    private static void collect(Container c, List<Component> out) {
        for (Component child : c.getComponents()) {
            out.add(child);
            if (child instanceof Container) {
                collect((Container) child, out);
            }
        }
    }

    private static <T> T onEdt(Callable<T> c) throws Exception {
        AtomicReference<T> r = new AtomicReference<>();
        AtomicReference<Exception> ex = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                r.set(Popup.silently(c));
            } catch (Exception e) {
                ex.set(e);
            }
        });
        if (ex.get() != null) {
            throw ex.get();
        }
        return r.get();
    }

    private static void newInstallation(Path tmp) throws Exception {
        File dir = tmp.toFile();
        mpv5.Main.MPPATH = dir.getPath();
        mpv5.Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
        String location = tmp.resolve("h2").toString();
        LocalSettings.setProperty(LocalSettings.DBPATH, location);
        LocalSettings.setProperty(LocalSettings.DBDRIVER, ConnectionTypeHandler.H2_DRIVER);
        LocalSettings.setProperty(LocalSettings.DBNAME, "yabs");
        LocalSettings.setProperty(LocalSettings.DBUSER, "");
        LocalSettings.setProperty(LocalSettings.DBPASSWORD, "");
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
        LocalSettings.save(0);
        DatabaseConnection conn = new DatabaseConnection();
        assertTrue(conn.connect(ConnectionTypeHandler.H2_DRIVER, "", "", location, "yabs", "", true));
        assertTrue(conn.runQueries(new DatabaseInstallation().getStructure()));
        assertTrue(conn.runQueries(new DatabaseInstallation().getInitialData()));
        QueryHandler.restart();
        User admin = (User) DatabaseObject.getObject(Context.getUser(), "admin");
        User._setUser(admin);
        mpv5.handler.FirstStartSetup.prepare(admin, true, null);
    }

    private static Contact createCustomer(String name) throws Exception {
        Contact customer = (Contact) DatabaseObject.getObject(Context.getContact());
        customer.setCname(name);
        customer.setCompany(name);
        customer.setStreet("Musterstr. 1");
        customer.setZip("50667");
        customer.setCity("K\u00f6ln");
        customer.setCountry("DE");
        customer.setisCustomer(true);
        customer.setDateadded(new Date());
        assertTrue(customer.save(true));
        return customer;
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
        inv.setIntstatus(status);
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
        return (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
    }
}
