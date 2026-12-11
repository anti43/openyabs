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

import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.Timer;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.RowSorterEvent;
import javax.swing.event.RowSorterListener;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.TableColumnModelListener;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.logging.Log;

/**
 * Persists a {@link JTable}'s column order, column widths, hidden columns, and
 * sort keys per user and provides a right-click context menu on the table
 * header to show/hide columns or reset the layout and sorting.
 * <p>
 * Call {@link #applyAfterModelChange()} whenever {@link JTable#setModel} is
 * invoked so the user's column layout and sorting survive data reloads.
 */
public final class TableLayoutManager {

    public static final String PREF_PREFIX = "org.openyabs.uiproperty";

    private final JTable table;
    private final String keyPrefix;
    private final Runnable defaultArrange;

    /**
     * All columns of the current model keyed by model index, including columns
     * currently hidden from the table's {@link TableColumnModel}.
     */
    private final Map<Integer, TableColumn> allColumns = new LinkedHashMap<Integer, TableColumn>();
    private final Set<Integer> hiddenColumns = new LinkedHashSet<Integer>();
    private final Map<Integer, Integer> knownWidths = new LinkedHashMap<Integer, Integer>();

    private boolean applying;
    private RowSorter<?> attachedSorter;
    private final RowSorterListener sorterListener = new RowSorterListener() {
        @Override
        public void sorterChanged(RowSorterEvent e) {
            // JTable.setModel makes the old sorter clear its keys (model structure
            // changed) before a new sorter is installed; that stale event must not
            // overwrite the saved sort with an empty one.
            RowSorter<?> source = e.getSource();
            if (!applying && e.getType() == RowSorterEvent.Type.SORT_ORDER_CHANGED
                    && source == table.getRowSorter() && source.getModel() == table.getModel()) {
                saveSort();
            }
        }
    };

    private final Timer saveTimer;

    private TableLayoutManager(JTable table, String storageKey, Runnable defaultArrange) {
        this.table = table;
        this.keyPrefix = "table." + storageKey + ".";
        this.defaultArrange = defaultArrange;
        this.saveTimer = new Timer(350, e -> saveColumns());
        this.saveTimer.setRepeats(false);
    }

    /**
     * Attaches a layout manager to {@code table} and installs header
     * right-click column visibility menu and persistence listeners.
     *
     * @param table the table to manage
     * @param storageKey unique key for this table (e.g. {@code "journal"})
     * @param defaultArrange optional default column arrangement applied when no
     * custom layout has been saved yet or after reset
     * @return the attached manager
     */
    public static TableLayoutManager attach(JTable table, String storageKey, Runnable defaultArrange) {
        TableLayoutManager m = new TableLayoutManager(table, storageKey, defaultArrange);
        m.installListeners();
        return m;
    }

    private void installListeners() {
        table.getColumnModel().addColumnModelListener(new TableColumnModelListener() {
            @Override
            public void columnAdded(TableColumnModelEvent e) {
            }

            @Override
            public void columnRemoved(TableColumnModelEvent e) {
            }

            @Override
            public void columnMoved(TableColumnModelEvent e) {
                if (!applying && e.getFromIndex() != e.getToIndex()) {
                    scheduleSave();
                }
            }

            @Override
            public void columnMarginChanged(ChangeEvent e) {
                if (!applying) {
                    scheduleSave();
                }
            }

            @Override
            public void columnSelectionChanged(ListSelectionEvent e) {
            }
        });

        JTableHeader header = table.getTableHeader();
        if (header != null) {
            header.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    maybeShowPopup(e);
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    maybeShowPopup(e);
                    if (!applying && !e.isPopupTrigger()) {
                        // Persist width/order changes immediately after drag ends
                        if (saveTimer.isRunning()) {
                            saveTimer.stop();
                            saveColumns();
                        }
                    }
                }
            });
        }
    }

    private void maybeShowPopup(MouseEvent e) {
        if (e.isPopupTrigger() && !allColumns.isEmpty()) {
            buildHeaderMenu().show(e.getComponent(), e.getX(), e.getY());
        }
    }

    /**
     * Re-applies the user's saved column visibility, order, widths, and sort
     * keys after {@link JTable#setModel} replaces the table's columns and
     * {@link RowSorter}.
     */
    public void applyAfterModelChange() {
        applying = true;
        try {
            saveTimer.stop();
            allColumns.clear();
            TableColumnModel cm = table.getColumnModel();
            for (int i = 0; i < cm.getColumnCount(); i++) {
                TableColumn col = cm.getColumn(i);
                allColumns.put(col.getModelIndex(), col);
            }

            String savedOrder = readPref("order");
            String savedWidths = readPref("widths");
            String savedHidden = readPref("hidden");
            boolean hasCustomLayout = !savedOrder.isEmpty() || !savedWidths.isEmpty() || !savedHidden.isEmpty();

            hiddenColumns.clear();
            knownWidths.clear();

            if (hasCustomLayout) {
                // Parse saved widths
                for (Map.Entry<Integer, Integer> w : parseWidths(savedWidths).entrySet()) {
                    knownWidths.put(w.getKey(), w.getValue());
                }

                // Hide saved hidden columns (always keep at least 1 column visible)
                Set<Integer> toHide = parseIntSet(savedHidden);
                for (Integer mi : toHide) {
                    if (allColumns.containsKey(mi) && cm.getColumnCount() > 1) {
                        TableColumn col = allColumns.get(mi);
                        if (table.convertColumnIndexToView(mi) >= 0) {
                            cm.removeColumn(col);
                            hiddenColumns.add(mi);
                        }
                    }
                }

                // Apply saved view order for visible columns
                List<Integer> order = parseIntList(savedOrder);
                int targetViewIdx = 0;
                for (Integer mi : order) {
                    int currentViewIdx = table.convertColumnIndexToView(mi);
                    if (currentViewIdx >= 0 && targetViewIdx < cm.getColumnCount()) {
                        if (currentViewIdx != targetViewIdx) {
                            table.moveColumn(currentViewIdx, targetViewIdx);
                        }
                        targetViewIdx++;
                    }
                }

                // Apply saved column widths
                for (Map.Entry<Integer, Integer> w : knownWidths.entrySet()) {
                    TableColumn col = allColumns.get(w.getKey());
                    if (col != null && w.getValue() >= 20) {
                        col.setPreferredWidth(w.getValue());
                        col.setWidth(w.getValue());
                    }
                }
            } else if (defaultArrange != null) {
                defaultArrange.run();
            }

            // Re-attach sorter listener and restore saved sort keys
            attachSorterAndRestore();
        } finally {
            applying = false;
        }
    }

    private void attachSorterAndRestore() {
        if (attachedSorter != null) {
            attachedSorter.removeRowSorterListener(sorterListener);
            attachedSorter = null;
        }
        RowSorter<?> sorter = table.getRowSorter();
        if (sorter == null) {
            return;
        }
        attachedSorter = sorter;
        List<RowSorter.SortKey> keys = parseSortKeys(readPref("sort"), table.getModel().getColumnCount());
        if (!keys.isEmpty()) {
            try {
                sorter.setSortKeys(keys);
            } catch (Exception e) {
                Log.Debug(TableLayoutManager.class, e);
            }
        }
        sorter.addRowSorterListener(sorterListener);
    }

    /**
     * Builds the right-click context menu for the table header.
     *
     * @return popup menu with per-column visibility checkboxes, Show all, and Reset
     */
    public JPopupMenu buildHeaderMenu() {
        JPopupMenu menu = new JPopupMenu();
        int visibleCount = table.getColumnModel().getColumnCount();

        for (Map.Entry<Integer, TableColumn> entry : allColumns.entrySet()) {
            final int modelIndex = entry.getKey();
            TableColumn col = entry.getValue();
            boolean visible = isColumnVisible(modelIndex);
            String title = col.getHeaderValue() == null ? String.valueOf(modelIndex) : String.valueOf(col.getHeaderValue());
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(title, visible);
            item.setName("coltoggle." + modelIndex);
            // Prevent hiding the last remaining visible column
            if (visible && visibleCount <= 1) {
                item.setEnabled(false);
            }
            item.addActionListener(e -> setColumnVisible(modelIndex, item.isSelected()));
            menu.add(item);
        }

        menu.addSeparator();

        JMenuItem showAll = new JMenuItem(Messages.TABLE_SHOW_ALL_COLUMNS.toString());
        showAll.setName("table.showAllColumns");
        showAll.setEnabled(!hiddenColumns.isEmpty());
        showAll.addActionListener(e -> showAllColumns());
        menu.add(showAll);

        JMenuItem reset = new JMenuItem(Messages.TABLE_RESET_LAYOUT.toString());
        reset.setName("table.resetLayout");
        reset.addActionListener(e -> resetLayout());
        menu.add(reset);

        return menu;
    }

    /**
     * @param modelIndex model column index
     * @return true if the column is currently visible in the table
     */
    public boolean isColumnVisible(int modelIndex) {
        return table.convertColumnIndexToView(modelIndex) >= 0;
    }

    /**
     * Shows or hides the specified column and persists the updated layout.
     *
     * @param modelIndex model column index
     * @param visible true to show, false to hide
     */
    public void setColumnVisible(int modelIndex, boolean visible) {
        TableColumn col = allColumns.get(modelIndex);
        if (col == null) {
            return;
        }
        TableColumnModel cm = table.getColumnModel();
        applying = true;
        try {
            if (visible) {
                if (table.convertColumnIndexToView(modelIndex) < 0) {
                    Integer savedW = knownWidths.get(modelIndex);
                    if (savedW != null && savedW >= 20) {
                        col.setPreferredWidth(savedW);
                    }
                    cm.addColumn(col);
                    hiddenColumns.remove(modelIndex);
                }
            } else {
                if (table.convertColumnIndexToView(modelIndex) >= 0 && cm.getColumnCount() > 1) {
                    knownWidths.put(modelIndex, col.getWidth() > 0 ? col.getWidth() : col.getPreferredWidth());
                    cm.removeColumn(col);
                    hiddenColumns.add(modelIndex);
                }
            }
        } finally {
            applying = false;
        }
        saveColumns();
    }

    /**
     * Makes all hidden columns visible again and persists the updated layout.
     */
    public void showAllColumns() {
        TableColumnModel cm = table.getColumnModel();
        applying = true;
        try {
            for (Map.Entry<Integer, TableColumn> entry : allColumns.entrySet()) {
                int mi = entry.getKey();
                if (table.convertColumnIndexToView(mi) < 0) {
                    TableColumn col = entry.getValue();
                    Integer savedW = knownWidths.get(mi);
                    if (savedW != null && savedW >= 20) {
                        col.setPreferredWidth(savedW);
                    }
                    cm.addColumn(col);
                }
            }
            hiddenColumns.clear();
        } finally {
            applying = false;
        }
        saveColumns();
    }

    /**
     * Clears saved column order, widths, hidden columns, and sort keys, then
     * restores all columns to their default arrangement and clears sorting.
     */
    public void resetLayout() {
        saveTimer.stop();
        writePref("order", "");
        writePref("widths", "");
        writePref("hidden", "");
        writePref("sort", "");

        applying = true;
        try {
            TableColumnModel cm = table.getColumnModel();
            // Add back any hidden columns
            for (Map.Entry<Integer, TableColumn> entry : allColumns.entrySet()) {
                if (table.convertColumnIndexToView(entry.getKey()) < 0) {
                    cm.addColumn(entry.getValue());
                }
            }
            hiddenColumns.clear();
            knownWidths.clear();

            // Restore model index order 0..N-1 and default preferred width
            int target = 0;
            for (Integer mi : allColumns.keySet()) {
                TableColumn col = allColumns.get(mi);
                col.setPreferredWidth(75);
                int cur = table.convertColumnIndexToView(mi);
                if (cur >= 0 && cur != target && target < cm.getColumnCount()) {
                    table.moveColumn(cur, target);
                }
                target++;
            }
            if (defaultArrange != null) {
                defaultArrange.run();
            }
            if (table.getRowSorter() != null) {
                table.getRowSorter().setSortKeys(Collections.<RowSorter.SortKey>emptyList());
            }
        } finally {
            applying = false;
        }
    }

    private void scheduleSave() {
        saveTimer.restart();
    }

    /**
     * Saves current column order, widths, and hidden columns immediately.
     */
    public void saveColumns() {
        if (allColumns.isEmpty()) {
            return;
        }
        TableColumnModel cm = table.getColumnModel();
        StringBuilder order = new StringBuilder();
        for (int i = 0; i < cm.getColumnCount(); i++) {
            TableColumn col = cm.getColumn(i);
            int mi = col.getModelIndex();
            if (order.length() > 0) {
                order.append(',');
            }
            order.append(mi);
            int w = col.getWidth() > 0 ? col.getWidth() : col.getPreferredWidth();
            if (w >= 20) {
                knownWidths.put(mi, w);
            }
        }

        StringBuilder widths = new StringBuilder();
        for (Map.Entry<Integer, Integer> entry : knownWidths.entrySet()) {
            if (widths.length() > 0) {
                widths.append(',');
            }
            widths.append(entry.getKey()).append('=').append(entry.getValue());
        }

        StringBuilder hidden = new StringBuilder();
        for (Integer mi : hiddenColumns) {
            if (hidden.length() > 0) {
                hidden.append(',');
            }
            hidden.append(mi);
        }

        writePref("order", order.toString());
        writePref("widths", widths.toString());
        writePref("hidden", hidden.toString());
    }

    /**
     * Saves current sort keys immediately.
     */
    public void saveSort() {
        RowSorter<?> sorter = table.getRowSorter();
        if (sorter == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (RowSorter.SortKey k : sorter.getSortKeys()) {
            if (k.getSortOrder() == SortOrder.UNSORTED) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(k.getColumn()).append(':').append(k.getSortOrder() == SortOrder.DESCENDING ? "DESC" : "ASC");
        }
        writePref("sort", sb.toString());
    }

    private String readPref(String suffix) {
        try {
            User u = User.getCurrentUser();
            if (u == null || u.getProperties() == null) {
                return "";
            }
            String fullKey = PREF_PREFIX + "$" + keyPrefix + suffix;
            String v = u.getProperties().getProperty(fullKey);
            return v == null ? "" : v.trim();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void writePref(String suffix, String value) {
        try {
            User u = User.getCurrentUser();
            if (u != null) {
                u.setPropertyAndSave(PREF_PREFIX + "$" + keyPrefix + suffix, value == null ? "" : value);
            }
        } catch (RuntimeException e) {
            Log.Debug(TableLayoutManager.class, e);
        }
    }

    private static List<Integer> parseIntList(String s) {
        List<Integer> out = new ArrayList<Integer>();
        if (s == null || s.trim().isEmpty()) {
            return out;
        }
        for (String part : s.split(",")) {
            try {
                out.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static Set<Integer> parseIntSet(String s) {
        return new LinkedHashSet<Integer>(parseIntList(s));
    }

    private static Map<Integer, Integer> parseWidths(String s) {
        Map<Integer, Integer> out = new LinkedHashMap<Integer, Integer>();
        if (s == null || s.trim().isEmpty()) {
            return out;
        }
        for (String part : s.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0 || eq >= part.length() - 1) {
                continue;
            }
            try {
                int col = Integer.parseInt(part.substring(0, eq).trim());
                int w = Integer.parseInt(part.substring(eq + 1).trim());
                out.put(col, w);
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static List<RowSorter.SortKey> parseSortKeys(String s, int columnCount) {
        List<RowSorter.SortKey> out = new ArrayList<RowSorter.SortKey>();
        if (s == null || s.trim().isEmpty()) {
            return out;
        }
        for (String part : s.split(",")) {
            int colon = part.indexOf(':');
            if (colon <= 0 || colon >= part.length() - 1) {
                continue;
            }
            try {
                int col = Integer.parseInt(part.substring(0, colon).trim());
                if (col < 0 || col >= columnCount) {
                    continue;
                }
                String dir = part.substring(colon + 1).trim();
                SortOrder order = "DESC".equalsIgnoreCase(dir) ? SortOrder.DESCENDING : SortOrder.ASCENDING;
                out.add(new RowSorter.SortKey(col, order));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }
}
