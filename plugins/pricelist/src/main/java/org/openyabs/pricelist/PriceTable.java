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
package org.openyabs.pricelist;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import mpv5.YabsViewProxy;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.WrapLayout;
import org.openyabs.pricelist.PriceListDialogs.BulkChange;
import org.openyabs.pricelist.PriceListService.Catalog;
import org.openyabs.pricelist.PriceRules.Article;
import org.openyabs.pricelist.PriceRules.Entry;
import org.openyabs.pricelist.PriceRules.PriceList;
import org.openyabs.pricelist.PriceRules.Source;

/**
 * The prices of one list: every product with its standard price, the price or
 * discount can be typed directly. Changes are saved at once.
 */
final class PriceTable extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final int NUMBER = 0, NAME = 1, GROUP = 2, UNIT = 3, FROM = 4, STANDARD = 5, DISCOUNT = 6, PRICE = 7, SOURCE = 8, MARGIN = 9;

    /**
     * A product from a minimum quantity on
     */
    static final class Row {

        final Article article;
        final BigDecimal minimum;
        /**
         * null: the list has no price here
         */
        final BigDecimal price;
        /**
         * The exact discount percentage rule that produced {@link #price}, or null if fixed/none.
         */
        final BigDecimal discount;
        final Source source;
        final boolean own;

        Row(Article article, BigDecimal minimum, BigDecimal price, Source source, boolean own) {
            this(article, minimum, price, null, source, own);
        }

        Row(Article article, BigDecimal minimum, BigDecimal price, BigDecimal discount, Source source, boolean own) {
            this.article = article;
            this.minimum = minimum;
            this.price = price;
            this.discount = discount;
            this.source = source;
            this.own = own;
        }
    }

    private final ExtensionContext yabs;
    private final boolean editable;
    private final Runnable changed;
    private final JTextField filter = ModernTheme.roomy(new JTextField(16));
    private final JComboBox<GroupItem> groupFilter = ModernTheme.roomyCombo(new JComboBox<GroupItem>());
    private final ChipToggle chipAll;
    private final ChipToggle chipListed;
    private final ChipToggle chipOwn;
    private int viewMode = 0; // 0 = all, 1 = listed, 2 = own
    private final JButton discountsButton;
    private final JButton tier;
    private final JButton remove;
    private final JButton bulk;
    private final JLabel empty = new JLabel("", SwingConstants.CENTER);
    private final JLabel summary = new JLabel(" ");
    private final JLabel lossWarning = new JLabel(" ");
    private final Model model = new Model();
    private final JTable table = new JTable();
    private PriceList list;
    private Catalog catalog = new Catalog();
    private Map<Integer, List<Entry>> entries = new HashMap<Integer, List<Entry>>();
    private List<Row> rows = new ArrayList<Row>();
    private boolean updatingGroups;
    private boolean stoppingEditing;

    private static final class GroupItem {

        final int id;
        final String label;

        GroupItem(int id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * @param editable may this user change prices (and see costs)
     * @param changed called after each change
     * @param onDiscounts called when the user clicks the inline discounts button (may be null)
     */
    PriceTable(ExtensionContext yabs, boolean editable, Runnable changed, Runnable onDiscounts) {
        super(new BorderLayout(0, ModernTheme.px(8)));
        this.yabs = yabs;
        this.editable = editable;
        this.changed = changed;
        setOpaque(false);

        chipAll = new ChipToggle(yabs.tr("view.all"));
        chipListed = new ChipToggle(yabs.tr("view.listed"));
        chipOwn = new ChipToggle(yabs.tr("view.own"));
        ButtonGroup bg = new ButtonGroup();
        bg.add(chipAll);
        bg.add(chipListed);
        bg.add(chipOwn);
        chipAll.setSelected(true);
        chipAll.addActionListener(e -> {
            viewMode = 0;
            rebuild();
        });
        chipListed.addActionListener(e -> {
            viewMode = 1;
            rebuild();
        });
        chipOwn.addActionListener(e -> {
            viewMode = 2;
            rebuild();
        });

        filter.putClientProperty("JTextField.placeholderText", yabs.tr("search.articles"));
        filter.setToolTipText(yabs.tr("search.articles"));
        groupFilter.setPrototypeDisplayValue(new GroupItem(0, yabs.tr("filter.allGroups") + "MM"));

        discountsButton = null;
        tier = ModernTheme.keyboardFocusable(new JButton(yabs.tr("tier.add")));
        tier.setForeground(new java.awt.Color(46, 140, 80));
        tier.setFont(tier.getFont().deriveFont(Font.BOLD));
        remove = Applets.danger(ModernTheme.keyboardFocusable(new JButton(yabs.tr("price.remove"))));
        bulk = ModernTheme.keyboardFocusable(new JButton(yabs.tr("bulk.button")));

        PriceListDialogs.sameHeight(chipAll, chipListed, chipOwn, groupFilter, filter, bulk, tier, remove);

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        left.setOpaque(false);
        left.add(chipAll);
        left.add(chipListed);
        left.add(chipOwn);
        left.add(groupFilter);
        left.add(filter);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        right.setOpaque(false);
        if (editable) {
            right.add(bulk);
            right.add(tier);
            right.add(remove);
        }

        JPanel top = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(4)));
        top.setOpaque(false);
        top.add(left, BorderLayout.CENTER);
        top.add(right, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);

        table.setModel(model);
        ModernTheme.style(table);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.setDefaultRenderer(Object.class, new Renderer());
        int[] width = {90, 260, 110, 60, 70, 95, 80, 95, 130, 80};
        for (int i = 0; i < width.length && i < table.getColumnCount(); i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(width[i]));
        }
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int viewRow = table.rowAtPoint(e.getPoint());
                    int viewCol = table.columnAtPoint(e.getPoint());
                    if (viewRow >= 0 && viewCol >= 0) {
                        int modelRow = table.convertRowIndexToModel(viewRow);
                        int modelCol = table.convertColumnIndexToModel(viewCol);
                        if (modelRow >= 0 && modelRow < rows.size() && !model.isCellEditable(modelRow, modelCol)) {
                            openProduct(rows.get(modelRow));
                        }
                    }
                }
            }
        });
        if (editable) {
            table.registerKeyboardAction(e -> {
                if (!table.isEditing()) {
                    removeSelected();
                }
            }, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        }

        JScrollPane sp = new JScrollPane(table);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        add(sp, BorderLayout.CENTER);

        empty.setForeground(ModernTheme.muted());
        empty.setBorder(ModernTheme.padding(6, 0));
        summary.setFont(ModernTheme.font(-1, Font.PLAIN));
        summary.setForeground(ModernTheme.muted());
        lossWarning.setFont(ModernTheme.font(-1, Font.BOLD));
        lossWarning.setForeground(Applets.DANGER);

        JPanel footer = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
        footer.setOpaque(false);
        footer.add(summary, BorderLayout.WEST);
        footer.add(lossWarning, BorderLayout.EAST);
        footer.add(empty, BorderLayout.NORTH);
        add(footer, BorderLayout.SOUTH);
        empty.setVisible(false);

        PriceListDialogs.onType(filter, this::rebuild);
        groupFilter.addActionListener(e -> {
            if (!updatingGroups) {
                rebuild();
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> buttons());
        tier.addActionListener(e -> addTier());
        remove.addActionListener(e -> removeSelected());
        bulk.addActionListener(e -> changeSelected());
        buttons();
    }

    void focusSearch() {
        filter.requestFocusInWindow();
        filter.selectAll();
    }

    JTable table() {
        return table;
    }

    void setList(PriceList l, Catalog c) throws SQLException {
        stopEditing();
        boolean other = list == null || l == null || list.id != l.id;
        list = l;
        catalog = c;
        entries = l == null ? new HashMap<Integer, List<Entry>>() : PriceListStore.entries(PriceListStore.connection(), l.id, 0);
        populateGroups();
        if (other) {
            filter.setText("");
            viewMode = entries.isEmpty() ? 0 : 1;
            selectViewChip(viewMode);
        }
        rebuild();
    }

    private void populateGroups() {
        updatingGroups = true;
        GroupItem prev = (GroupItem) groupFilter.getSelectedItem();
        int prevId = prev == null ? 0 : prev.id;
        groupFilter.removeAllItems();
        groupFilter.addItem(new GroupItem(0, yabs.tr("filter.allGroups")));
        List<Map.Entry<Integer, String>> sorted = new ArrayList<Map.Entry<Integer, String>>(catalog.groups.entrySet());
        sorted.sort((a, b) -> a.getValue().compareToIgnoreCase(b.getValue()));
        int toSelect = 0;
        for (Map.Entry<Integer, String> e : sorted) {
            groupFilter.addItem(new GroupItem(e.getKey(), e.getValue()));
            if (e.getKey() == prevId) {
                toSelect = groupFilter.getItemCount() - 1;
            }
        }
        groupFilter.setSelectedIndex(toSelect);
        groupFilter.setVisible(!sorted.isEmpty());
        updatingGroups = false;
    }

    private void selectViewChip(int mode) {
        if (mode == 0) {
            chipAll.setSelected(true);
        } else if (mode == 1) {
            chipListed.setSelected(true);
        } else {
            chipOwn.setSelected(true);
        }
    }

    void focusPrices() {
        viewMode = 0;
        selectViewChip(0);
        rebuild();
        if (!rows.isEmpty()) {
            table.changeSelection(0, PRICE, false, false);
        }
        table.requestFocusInWindow();
    }

    void stopEditing() {
        if (stoppingEditing || !table.isEditing()) {
            return;
        }
        stoppingEditing = true;
        try {
            if (!table.getCellEditor().stopCellEditing() && table.isEditing()) {
                table.getCellEditor().cancelCellEditing();
            }
        } finally {
            stoppingEditing = false;
        }
    }

    private List<Entry> own(Article a) {
        return entries.getOrDefault(a.id, Collections.<Entry>emptyList());
    }

    static List<Row> rows(PriceList list, List<Entry> own, Article a, Map<Integer, Integer> parents) {
        List<Row> r = new ArrayList<Row>();
        NavigableMap<BigDecimal, BigDecimal> prices = PriceRules.prices(list, own, a, parents);
        if (!prices.containsKey(BigDecimal.ZERO)) {
            r.add(new Row(a, BigDecimal.ZERO, null, Source.STANDARD, false));
        }
        for (Map.Entry<BigDecimal, BigDecimal> e : prices.entrySet()) {
            //the entry this price comes from: the last one at or below the quantity
            Entry from = null;
            for (Entry x : own) {
                if (x.minimum.compareTo(e.getKey()) <= 0) {
                    from = x;
                }
            }
            Source s = PriceRules.source(list, from == null ? Collections.<Entry>emptyList() : Collections.singletonList(from), a, parents);
            BigDecimal discount = s == Source.DISCOUNT && from != null ? from.discount
                    : s == Source.GROUP ? PriceRules.groupDiscount(list, a.groupId, parents)
                    : s == Source.GENERAL ? list.discount : null;
            r.add(new Row(a, e.getKey(), e.getValue(), discount, s, from != null && from.minimum.compareTo(e.getKey()) == 0));
        }
        return r;
    }

    private boolean matchesGroup(Article a, int groupId) {
        if (groupId <= 0) {
            return true;
        }
        int g = a.groupId;
        for (int depth = 0; g > 0 && depth < 50; depth++) {
            if (g == groupId) {
                return true;
            }
            Integer up = catalog.parents.get(g);
            g = up == null || up == g ? 0 : up;
        }
        return false;
    }

    private void rebuild() {
        List<Row> selected = selected();
        int column = table.getSelectedColumn();
        rows = new ArrayList<Row>();
        int totalArticles = catalog.articles.size();
        int listedArticles = 0;
        int ownArticles = 0;
        int belowCost = 0;

        GroupItem gi = (GroupItem) groupFilter.getSelectedItem();
        int selectedGroup = gi == null ? 0 : gi.id;

        if (list != null) {
            String[] words = filter.getText().toLowerCase(Locale.ROOT).trim().split("\\s+");
            for (Article a : catalog.articles) {
                List<Entry> own = own(a);
                List<Row> r = rows(list, own, a, catalog.parents);
                boolean isListed = r.size() > 1 || r.get(0).price != null;
                boolean isOwn = !own.isEmpty();
                if (isListed) {
                    listedArticles++;
                }
                if (isOwn) {
                    ownArticles++;
                }
                for (Row row : r) {
                    if (a.cost.signum() > 0 && row.price != null && row.price.compareTo(a.cost) < 0) {
                        belowCost++;
                        break;
                    }
                }
                if (viewMode == 2 && !isOwn) {
                    continue;
                }
                if (viewMode == 1 && !isListed) {
                    continue;
                }
                if (!matchesGroup(a, selectedGroup)) {
                    continue;
                }
                if (!PriceListDialogs.matches(a.number + " " + a.name + " " + a.group, words)) {
                    continue;
                }
                rows.addAll(r);
            }
        }
        chipAll.setText(yabs.tr("view.all") + " (" + totalArticles + ")");
        chipListed.setText(yabs.tr("view.listed") + " (" + listedArticles + ")");
        chipOwn.setText(yabs.tr("view.own") + " (" + ownArticles + ")");

        model.fireTableDataChanged();
        for (Row s : selected) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).article == s.article && rows.get(i).minimum.compareTo(s.minimum) == 0) {
                    table.addRowSelectionInterval(i, i);
                    if (column >= 0) {
                        table.setColumnSelectionInterval(column, column);
                    }
                }
            }
        }
        empty.setText(yabs.tr(catalog.articles.isEmpty() ? "articles.none" : "articles.filtered"));
        empty.setVisible(list != null && rows.isEmpty());
        summary.setText(yabs.tr("prices.summary", String.valueOf(rows.size()), String.valueOf(listedArticles), String.valueOf(ownArticles)));
        lossWarning.setText(editable && belowCost > 0 ? yabs.tr("prices.belowCost", String.valueOf(belowCost)) : "");
        buttons();
    }

    private List<Row> selected() {
        List<Row> l = new ArrayList<Row>();
        for (int i : table.getSelectedRows()) {
            if (i < rows.size()) {
                l.add(rows.get(i));
            }
        }
        return l;
    }

    private void buttons() {
        List<Row> s = selected();
        tier.setEnabled(s.size() == 1);
        bulk.setEnabled(!s.isEmpty());
        remove.setEnabled(s.stream().anyMatch(r -> r.own));
    }

    private void openProduct(Row r) {
        if (r == null || r.article == null || r.article.id <= 0) {
            return;
        }
        stopEditing();
        try {
            DatabaseObject p = DatabaseObject.getObject(Context.getProduct(), r.article.id);
            if (p != null) {
                YabsViewProxy.instance().addTab(p);
            }
        } catch (Exception ex) {
            Log.Debug(PriceTable.class, ex);
            yabs.notify(yabs.tr("error", String.valueOf(ex.getMessage())));
        }
    }

    // ------------------------------------------------------------- changes
    private interface Change {

        void on(Connection c) throws SQLException;
    }

    private void change(Change x) {
        try {
            Connection c = PriceListStore.connection();
            x.on(c);
            entries = PriceListStore.entries(c, list.id, 0);
        } catch (SQLException e) {
            Log.Debug(PriceTable.class, e);
            yabs.error(yabs.tr("error", String.valueOf(e.getMessage())));
        }
        rebuild();
        SwingUtilities.invokeLater(changed);
    }

    private void type(Row r, int column, String text) {
        BigDecimal d = PriceListService.decimal(text);
        if (!text.trim().isEmpty() && (d == null || column == PRICE && d.signum() < 0 || column == DISCOUNT && !PriceListDialogs.isPercent(d))) {
            yabs.notify(yabs.tr("problem.number", text.trim()));
            return;
        }
        if (d == null && !r.own) {
            return;
        }
        final Entry e = new Entry(r.article.id, r.minimum, column == PRICE && d != null ? d.setScale(list.decimals, java.math.RoundingMode.HALF_UP) : null,
                column == DISCOUNT ? d : null);
        change(c -> PriceListStore.put(c, list.id, e));
    }

    private void addTier() {
        stopEditing();
        if (selected().size() != 1) {
            return;
        }
        Row r = selected().get(0);
        String s = (String) javax.swing.JOptionPane.showInputDialog(this, yabs.tr("tier.question", r.article.name), yabs.tr("tier.add"),
                javax.swing.JOptionPane.QUESTION_MESSAGE, null, null, "10");
        if (s == null) {
            return;
        }
        BigDecimal q = PriceListService.decimal(s);
        if (q == null || q.signum() <= 0 || q.scale() > 4) {
            yabs.notify(yabs.tr("problem.number", s));
            return;
        }
        final BigDecimal quantity = PriceListStore.plain(q);
        for (Entry e : own(r.article)) {
            if (e.minimum.compareTo(quantity) == 0) {
                yabs.notify(yabs.tr("tier.exists"));
                return;
            }
        }
        //starts with the price of the quantity so far, to be overwritten
        Map.Entry<BigDecimal, BigDecimal> now = PriceRules.prices(list, own(r.article), r.article, catalog.parents).floorEntry(quantity);
        BigDecimal price = now != null ? now.getValue() : r.article.standard(quantity).setScale(list.decimals, java.math.RoundingMode.HALF_UP);
        change(c -> PriceListStore.put(c, list.id, new Entry(r.article.id, quantity, price, null)));
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).article == r.article && rows.get(i).minimum.compareTo(quantity) == 0) {
                table.changeSelection(i, PRICE, false, false);
                table.requestFocusInWindow();
            }
        }
    }

    private void removeSelected() {
        stopEditing();
        List<Row> l = selected();
        if (l.stream().noneMatch(r -> r.own)) {
            return;
        }
        change(c -> {
            for (Row r : l) {
                if (r.own) {
                    PriceListStore.remove(c, list.id, r.article.id, r.minimum);
                }
            }
        });
    }

    private void changeSelected() {
        stopEditing();
        List<Row> l = selected();
        BulkChange b = PriceListDialogs.bulk(this, yabs, l.size());
        if (b != null) {
            change(c -> {
                for (Row r : l) {
                    Entry e = bulk(b, r, list.decimals);
                    if (e != null) {
                        PriceListStore.put(c, list.id, e);
                    }
                }
            });
        }
    }

    /**
     * @return the new entry of the row (without price and discount: removed),
     * null if nothing changes
     */
    static Entry bulk(BulkChange b, Row r, int decimals) {
        BigDecimal price = r.price != null ? r.price : r.article.standard(r.minimum);
        switch (b.what) {
            case DISCOUNT:
                return new Entry(r.article.id, r.minimum, null, b.percent);
            case CHANGE:
                return new Entry(r.article.id, r.minimum, PriceRules.discounted(price, b.percent.negate(), decimals), null);
            case FIX:
                return new Entry(r.article.id, r.minimum, price.setScale(decimals, java.math.RoundingMode.HALF_UP), null);
            default:
                return r.own ? new Entry(r.article.id, r.minimum, null, null) : null;
        }
    }

    // ------------------------------------------------------------- table
    private final class Model extends AbstractTableModel {

        private static final long serialVersionUID = 1L;

        private final String[] columns = {"col.number", "col.article", "col.group", "col.unit", "col.minimum", "col.standard", "col.discount",
            "col.price", "col.source", "col.margin"};

        @Override
        public int getRowCount() {
            return rows == null ? 0 : rows.size();
        }

        @Override
        public int getColumnCount() {
            return editable ? columns.length : columns.length - 1;
        }

        @Override
        public String getColumnName(int c) {
            return yabs.tr(columns[c]);
        }

        @Override
        public boolean isCellEditable(int row, int c) {
            return editable && (c == PRICE || c == DISCOUNT);
        }

        @Override
        public Object getValueAt(int row, int c) {
            Row r = rows.get(row);
            Article a = r.article;
            //the rows of the same product below the first one show only what differs
            boolean first = r.minimum.signum() == 0;
            BigDecimal standard = a.standard(r.minimum);
            switch (c) {
                case NUMBER:
                    return a.number;
                case NAME:
                    return a.name;
                case GROUP:
                    return a.group;
                case UNIT:
                    return a.unit;
                case FROM:
                    return first ? "" : PriceListDocument.number(r.minimum);
                case STANDARD:
                    return PriceListDocument.money(standard, 2);
                case DISCOUNT:
                    BigDecimal p = r.discount != null ? r.discount : r.price == null ? null : PriceRules.percent(standard, r.price);
                    return p == null ? "" : PriceListDocument.number(p);
                case PRICE:
                    return PriceListDocument.money(r.price, list.decimals);
                case SOURCE:
                    return yabs.tr("source." + r.source.name());
                default:
                    BigDecimal m = PriceRules.margin(r.price != null ? r.price : standard, a.cost);
                    return m == null ? "" : PriceListDocument.number(m) + " %";
            }
        }

        @Override
        public void setValueAt(Object v, int row, int c) {
            if (row < rows.size() && !String.valueOf(v).equals(String.valueOf(getValueAt(row, c)))) {
                type(rows.get(row), c, String.valueOf(v));
            }
        }
    }

    private final class Renderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean s, boolean f, int row, int column) {
            super.getTableCellRendererComponent(t, v, s, f, row, column);
            int c = t.convertColumnIndexToModel(column);
            Row r = rows.get(row);
            setHorizontalAlignment(c >= FROM && c <= PRICE || c == MARGIN ? RIGHT : LEFT);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(6), 0, ModernTheme.px(6)));
            setFont(r.own && c == (r.source == Source.DISCOUNT ? DISCOUNT : PRICE) ? t.getFont().deriveFont(Font.BOLD) : t.getFont());
            boolean loss = c == MARGIN && r.article.cost.signum() > 0 && r.price != null && r.price.compareTo(r.article.cost) < 0;
            if (!s) {
                if (loss) {
                    setForeground(Applets.DANGER);
                } else if (c == SOURCE && (r.source == Source.FIXED || r.source == Source.DISCOUNT)) {
                    setForeground(ModernTheme.accent());
                } else if (r.price == null || c == STANDARD || c == SOURCE) {
                    setForeground(ModernTheme.muted());
                } else {
                    setForeground(t.getForeground());
                }
            }
            String tip = c == NAME ? r.article.name + " \u2013 " + yabs.tr("article.open.tip")
                    : c == NUMBER ? yabs.tr("article.open.tip")
                    : c == PRICE || c == DISCOUNT ? yabs.tr("price.tip")
                    : c == SOURCE && r.source == Source.STANDARD ? yabs.tr("source.STANDARD.tip") : null;
            setToolTipText(tip);
            return this;
        }
    }
}
