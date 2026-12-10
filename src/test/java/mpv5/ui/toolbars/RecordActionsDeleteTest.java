package mpv5.ui.toolbars;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import mpv5.YabsView;
import mpv5.YabsViewProxy;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.ui.panels.DataPanel;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link RecordActions#closeOrResetAfterDelete} closes the deleted
 * record's tab instead of morphing it into a blank new Invoice panel.
 */
class RecordActionsDeleteTest {

    static final class StubDataPanel extends JPanel implements DataPanel {
        DatabaseObject owner;
        int setDataOwnerCalls;
        int refreshCalls;

        StubDataPanel(DatabaseObject owner) {
            this.owner = owner;
        }

        @Override
        public boolean collectData() { return true; }

        @Override
        public DatabaseObject getDataOwner() { return owner; }

        @Override
        public void setDataOwner(DatabaseObject object, boolean populateData) {
            this.owner = object;
            this.setDataOwnerCalls++;
        }

        @Override
        public void refresh() { this.refreshCalls++; }

        @Override
        public void exposeData() {}

        @Override
        public void paste(DatabaseObject... dbo) {}

        @Override
        public void showRequiredFields() {}

        @Override
        public void showSearchBar(boolean show) {}

        @Override
        public void actionAfterSave() {}

        @Override
        public void actionAfterCreate() {}

        @Override
        public void actionBeforeCreate() {}

        @Override
        public void actionBeforeSave() {}

        @Override
        public void mail() {}

        @Override
        public void print() {}
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeOrResetAfterDeleteClosesTabWhenHostedInTabbedPane() throws Exception {
        Item order = (Item) DatabaseObject.getObject(mpv5.db.common.Context.getOrder());
        order.setInttype(Item.TYPE_ORDER);
        StubDataPanel panel = new StubDataPanel(order);
        JTabbedPane tabs = new JTabbedPane();
        JScrollPane scroll = new JScrollPane(panel);
        tabs.addTab("Trash", new JPanel());
        tabs.addTab("L06033", scroll);
        tabs.setSelectedIndex(1);

        YabsView stubView = (YabsView) Proxy.newProxyInstance(
                YabsView.class.getClassLoader(),
                new Class<?>[]{YabsView.class},
                (proxy, method, args) -> {
                    if ("equals".equals(method.getName())) {
                        return proxy == args[0];
                    }
                    if ("hashCode".equals(method.getName())) {
                        return System.identityHashCode(proxy);
                    }
                    if ("removeTab".equals(method.getName()) && args != null && args.length == 1 && args[0] == panel) {
                        tabs.remove(scroll);
                    }
                    return null;
                });

        Field viewsField = YabsViewProxy.class.getDeclaredField("views");
        viewsField.setAccessible(true);
        List<YabsView> views = (List<YabsView>) viewsField.get(YabsViewProxy.instance());
        views.add(stubView);
        try {
            SwingUtilities.invokeAndWait(() -> RecordActions.closeOrResetAfterDelete(panel, order));
        } finally {
            views.remove(stubView);
        }

        assertEquals(1, tabs.getTabCount(), "Deleted record tab must be closed");
        assertEquals(0, panel.setDataOwnerCalls, "Closed tab must not be repopulated with a new Invoice");
        assertNull(SwingUtilities.getAncestorOfClass(JTabbedPane.class, panel));
    }

    @Test
    void closeOrResetAfterDeletePreservesItemTypeWhenNotInTabbedPane() throws Exception {
        Item order = (Item) DatabaseObject.getObject(mpv5.db.common.Context.getOrder());
        order.setInttype(Item.TYPE_ORDER);
        StubDataPanel panel = new StubDataPanel(order);

        SwingUtilities.invokeAndWait(() -> RecordActions.closeOrResetAfterDelete(panel, order));

        assertEquals(1, panel.setDataOwnerCalls);
        assertEquals(1, panel.refreshCalls);
        assertTrue(panel.owner instanceof Item);
        assertEquals(Item.TYPE_ORDER, ((Item) panel.owner).__getInttype(),
                "Fallback reset must preserve the deleted item's type instead of switching to Invoice");
    }
}
