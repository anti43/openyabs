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
package mpv5.ui.misc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import mpv5.db.objects.User;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link TableLayoutManager}: persistence of column order, widths,
 * hidden columns, and sort keys across {@link JTable#setModel} reloads, plus
 * the header right-click context menu (toggle, show all, reset).
 */
class TableLayoutManagerTest {

    private static final String[] COLS = {"Number", "Customer", "Date", "Total"};

    @Test
    void layoutOrderWidthsHiddenAndSortSurviveModelReload() throws Exception {
        User prev = User.getCurrentUser();
        try {
            User user = testUser();
            User._setUser(user);

            onEdt(() -> {
                JTable table = new JTable();
                table.setAutoCreateRowSorter(true);
                TableLayoutManager mgr = TableLayoutManager.attach(table, "test_journal", () -> {
                    // default arrangement: move col 3 to 0
                    int from = table.convertColumnIndexToView(3);
                    if (from >= 0 && from != 0) {
                        table.moveColumn(from, 0);
                    }
                });

                // Initial load uses defaultArrange
                table.setModel(sampleModel());
                mgr.applyAfterModelChange();
                assertEquals(3, table.convertColumnIndexToModel(0), "Default arrangement should move col 3 first");
                assertEquals(4, table.getColumnCount());

                // User customizes: move col 2 to index 0, resize col 1 to 210, hide col 3, sort by col 0 DESC
                table.moveColumn(table.convertColumnIndexToView(2), 0);
                table.getColumnModel().getColumn(table.convertColumnIndexToView(1)).setPreferredWidth(210);
                table.getColumnModel().getColumn(table.convertColumnIndexToView(1)).setWidth(210);
                mgr.setColumnVisible(3, false);
                mgr.saveColumns();
                table.getRowSorter().setSortKeys(Collections.singletonList(new RowSorter.SortKey(0, SortOrder.DESCENDING)));

                assertFalse(mgr.isColumnVisible(3));
                assertEquals(3, table.getColumnCount());

                // Simulate reload (setModel replaces TableColumnModel columns and RowSorter)
                table.setModel(sampleModel());
                mgr.applyAfterModelChange();

                assertEquals(3, table.getColumnCount(), "Hidden column must remain hidden after reload");
                assertFalse(mgr.isColumnVisible(3));
                assertEquals(2, table.convertColumnIndexToModel(0), "Custom column order must be restored");
                assertEquals(210, table.getColumnModel().getColumn(table.convertColumnIndexToView(1)).getPreferredWidth(),
                        "Custom column width must be restored");
                List<? extends RowSorter.SortKey> sortKeys = table.getRowSorter().getSortKeys();
                assertEquals(1, sortKeys.size(), "Sort key must be restored after reload");
                assertEquals(0, sortKeys.get(0).getColumn());
                assertEquals(SortOrder.DESCENDING, sortKeys.get(0).getSortOrder());

                // Header context menu reflects hidden column and supports Show All & Reset
                JPopupMenu menu = mgr.buildHeaderMenu();
                JCheckBoxMenuItem col3Toggle = findMenuItem(menu, "coltoggle.3", JCheckBoxMenuItem.class);
                assertNotNull(col3Toggle);
                assertFalse(col3Toggle.isSelected(), "Hidden column must be unchecked in header menu");

                JMenuItem showAll = findMenuItem(menu, "table.showAllColumns", JMenuItem.class);
                assertNotNull(showAll);
                assertTrue(showAll.isEnabled());
                showAll.doClick();
                assertEquals(4, table.getColumnCount(), "Show all columns must restore hidden columns");
                assertTrue(mgr.isColumnVisible(3));

                // Reset layout & sorting restores defaultArrange and clears sort keys
                JMenuItem reset = findMenuItem(mgr.buildHeaderMenu(), "table.resetLayout", JMenuItem.class);
                assertNotNull(reset);
                reset.doClick();
                assertEquals(3, table.convertColumnIndexToModel(0), "Reset must restore default column order");
                assertTrue(table.getRowSorter().getSortKeys().isEmpty(), "Reset must clear sort keys");
                return null;
            });
        } finally {
            User._setUser(prev);
        }
    }

    @Test
    void cannotHideLastRemainingVisibleColumn() throws Exception {
        User prev = User.getCurrentUser();
        try {
            User._setUser(testUser());
            onEdt(() -> {
                JTable table = new JTable(sampleModel());
                table.setAutoCreateRowSorter(true);
                TableLayoutManager mgr = TableLayoutManager.attach(table, "test_last_col", null);
                mgr.applyAfterModelChange();

                mgr.setColumnVisible(1, false);
                mgr.setColumnVisible(2, false);
                mgr.setColumnVisible(3, false);
                assertEquals(1, table.getColumnCount());

                // Attempting to hide the last visible column (0) is ignored
                mgr.setColumnVisible(0, false);
                assertEquals(1, table.getColumnCount());
                assertTrue(mgr.isColumnVisible(0));

                JCheckBoxMenuItem lastToggle = findMenuItem(mgr.buildHeaderMenu(), "coltoggle.0", JCheckBoxMenuItem.class);
                assertNotNull(lastToggle);
                assertFalse(lastToggle.isEnabled(), "Last visible column checkbox must be disabled");
                return null;
            });
        } finally {
            User._setUser(prev);
        }
    }

    private static DefaultTableModel sampleModel() {
        return new DefaultTableModel(new Object[][]{
            {"RE-001", "Alpha GmbH", "2026-01-10", "100.00"},
            {"RE-002", "Beta AG", "2026-01-12", "250.00"}
        }, COLS);
    }

    private static User testUser() {
        return new User() {
            private static final long serialVersionUID = 1L;

            @Override
            public void setPropertyAndSave(String key, String value) {
                setProperty(key, value);
            }
        };
    }

    private static <T extends Component> T findMenuItem(JPopupMenu menu, String name, Class<T> type) {
        for (Component c : menu.getComponents()) {
            if (name.equals(c.getName()) && type.isInstance(c)) {
                return type.cast(c);
            }
        }
        return null;
    }

    private static <T> T onEdt(Callable<T> task) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            return task.call();
        }
        final Object[] result = new Object[1];
        final Exception[] error = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                result[0] = task.call();
            } catch (Exception e) {
                error[0] = e;
            }
        });
        if (error[0] != null) {
            throw error[0];
        }
        @SuppressWarnings("unchecked")
        T value = (T) result[0];
        return value;
    }
}
