package mpv5.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Date;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseObjectLock;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.handler.ItemService;
import mpv5.plugin.ExtensionManager;
import mpv5.ui.dialogs.Popup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * GoBD: an invoice opened for editing in another YaBS (record lock) is
 * finalized only there; once the lock is gone, here too
 */
class GobdFinalizeLockTest {

    @Test
    void onlyTheLockHolderFinalizes(@TempDir Path tmp) throws Exception {
        EInvoiceRoundTripTest.newInstallation(tmp);
        ExtensionManager manager = ExtensionManager.instance();
        ExtensionManager.Installed installed = manager.register(new org.openyabs.gobd.GobdCompliance());
        try {
            for (String[] kv : new String[][]{{"business", "Wir GmbH"}, {"street", "Hauptstr. 1"}, {"zip", "50667"},
                {"city", "Köln"}, {"country", "DE"}, {"vatid", "DE999999999"}, {"email", "info@wir.example"},
                {"phone", "0221 123"}, {"iban", "DE02120300000000202051"}}) {
                mpv5.db.objects.User.getCurrentUser().changeProperty("companyinfo." + kv[0], kv[1]);
            }
            mpv5.db.objects.User.getCurrentUser().saveProperties();
            assertTrue(Popup.silently(() -> manager.start(installed)), String.valueOf(installed.getError()));
            Object gobd = field(installed.extension, "gobd");
            Item inv = invoice();

            //the other YaBS opens the invoice for editing
            String here = DatabaseObjectLock.instanceId();
            DatabaseObjectLock.useInstanceId("other-yabs");
            Item there = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
            assertTrue(there.lock());
            DatabaseObjectLock.useInstanceId(here);

            Item mine = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
            assertFalse(finalize(gobd, mine), "locked in the other YaBS");
            assertTrue(String.valueOf(field(gobd, "lastError")).contains("admin"), String.valueOf(field(gobd, "lastError")));
            assertEquals("0", String.valueOf(count(inv.__getIDS())), "not finalized");
            assertTrue(mine.__getCnumber().equals(inv.__getCnumber()), "no number used up");

            //closed there: finalized here
            DatabaseObjectLock.useInstanceId("other-yabs");
            there.release();
            DatabaseObjectLock.useInstanceId(here);
            mine = (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
            assertTrue(finalize(gobd, mine), String.valueOf(field(gobd, "lastError")));
            assertEquals("1", String.valueOf(count(inv.__getIDS())));
        } finally {
            try {
                Popup.silently(() -> {
                    manager.stop(installed);
                    return null;
                });
            } catch (Exception ignored) {
            }
            DatabaseConnection.shutdown();
        }
    }

    private static boolean finalize(Object gobd, Item doc) throws Exception {
        Method m = gobd.getClass().getDeclaredMethod("finalizeDocument", Item.class, Long.class);
        m.setAccessible(true);
        return (Boolean) Popup.silently(() -> m.invoke(gobd, doc, null));
    }

    private static Object count(int docId) {
        return QueryHandler.getConnection().freeQuery("SELECT COUNT(*) FROM gobd_document_lock WHERE document_id = " + docId,
                mpv5.usermanagement.MPSecurityManager.VIEW, null).getData()[0][0];
    }

    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static Item invoice() throws Exception {
        Contact c = (Contact) DatabaseObject.getObject(Context.getContact());
        c.setCname("GoBD Kunde GmbH");
        c.setCompany("GoBD Kunde GmbH");
        c.setStreet("Ringstr. 5");
        c.setZip("50667");
        c.setCity("Köln");
        c.setCountry("DE");
        c.setisCustomer(true);
        c.setDateadded(new Date());
        assertTrue(c.save(true));
        Item inv = (Item) DatabaseObject.getObject(Context.getInvoice());
        inv.setInttype(Item.TYPE_INVOICE);
        inv.setCname("Lock");
        inv.setContactsids(c.__getIDS());
        inv.setAccountsids(1);
        inv.setGroupsids(1);
        inv.setDateadded(new Date());
        inv.setDatetodo(new Date());
        inv.setDateend(new Date());
        inv.setIntstatus(Item.STATUS_IN_PROGRESS);
        assertTrue(inv.save(true));
        SubItem pos = new SubItem();
        pos.setItemsids(inv.__getIDS());
        pos.setCname("Arbeit");
        pos.setDescription("Arbeit");
        pos.setQuantityvalue(BigDecimal.ONE);
        pos.setExternalvalue(new BigDecimal("100.00"));
        pos.setInternalvalue(new BigDecimal("100.00"));
        pos.setTaxpercentvalue(new BigDecimal("19"));
        pos.setMeasure("Stk");
        pos.setOrdernr(1);
        pos.setDateadded(new Date());
        assertTrue(pos.save(true));
        ItemService.updateTotals(inv);
        return (Item) DatabaseObject.getObject(Context.getInvoice(), inv.__getIDS());
    }
}
