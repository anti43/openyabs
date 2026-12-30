/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.ui.panels;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryCriteria2;
import mpv5.db.common.QueryHandler;
import mpv5.db.common.QueryParameter;
import mpv5.db.objects.Product;
import mpv5.db.objects.ProductGroup;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.beans.LabeledCombobox;
import mpv5.ui.beans.PrinitingComboBox;
import mpv5.ui.misc.DragNDropTreeForGroups;
import mpv5.ui.misc.DragTableHandlerForDBOs;
import mpv5.ui.misc.MPTable;
import mpv5.ui.misc.TableViewPersistenceHandler;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.utils.models.MPTableModel;
import mpv5.utils.tables.TableFormat;
import mpv5.utils.trees.TreeFormat;

/**
 * Products ("Artikel"): one view for what were "All products" and "Product
 * overview". Search, kind (products / services), supplier and manufacturer,
 * the product groups at the left (click: only this group; drag products onto
 * a group to assign them), the list with the preview of the selected product,
 * "New product" as the main action and printing. Double click opens a
 * product, Enter makes a new invoice with the selected products.
 */
public class ProductsOverview extends JPanel implements ListPanel {

    private static final long serialVersionUID = 2L;
    private final JTextField search = ModernTheme.roomy(new JTextField());
    private final ChipToggle kindAll = new ChipToggle(Messages.PRODUCTS_KIND_ALL.toString());
    private final ChipToggle kindProducts = new ChipToggle(Messages.PRODUCTS_KIND_PRODUCTS.toString());
    private final ChipToggle kindServices = new ChipToggle(Messages.PRODUCTS_KIND_SERVICES.toString());
    /**
     * Only products whose stock reached the threshold (issue #148)
     */
    private final ChipToggle belowThreshold = new ChipToggle(Messages.PRODUCTS_BELOW_THRESHOLD.toString());
    private final LabeledCombobox supplier = new LabeledCombobox();
    private final LabeledCombobox manufacturer = new LabeledCombobox();
    private final DragNDropTreeForGroups gtree = new DragNDropTreeForGroups(1);
    private java.util.Set<String> belowThresholdIds = java.util.Collections.emptySet();
    private final JTable listtable = new MPTable(this) {
        private static final long serialVersionUID = 1L;

        @Override
        public java.awt.Component prepareRenderer(javax.swing.table.TableCellRenderer renderer, int row, int column) {
            java.awt.Component c = super.prepareRenderer(renderer, row, column);
            if (!isRowSelected(row)) {
                int modelRow = convertRowIndexToModel(row);
                Object id = modelRow >= 0 && modelRow < getModel().getRowCount()
                        ? getModel().getValueAt(modelRow, 0) : null;
                if (id != null && belowThresholdIds.contains(String.valueOf(id))) {
                    c.setBackground(lowStockRowBackground());
                } else {
                    java.awt.Color alt = (row % 2 == 1)
                            ? javax.swing.UIManager.getColor("Table.alternateRowColor") : null;
                    c.setBackground(alt != null ? alt : getBackground());
                }
            }
            return c;
        }
    };
    private final JLabel count = new JLabel();
    private final PrinitingComboBox printing = new PrinitingComboBox();
    private final Timer typing = new Timer(300, e -> refresh());
    private boolean loading;

    private static java.awt.Color lowStockRowBackground() {
        return ModernTheme.blend(Applets.DANGER, ModernTheme.cardBackground(), ModernTheme.isDark() ? 0.72f : 0.84f);
    }

    public ProductsOverview() {
        super(new BorderLayout(ModernTheme.px(12), ModernTheme.px(12)));
        setName("productsoverview");
        setBackground(ModernTheme.background());
        setBorder(ModernTheme.padding(12, 14));
        typing.setRepeats(false);
        loading = true;
        add(header(), BorderLayout.NORTH);
        add(groups(), BorderLayout.WEST);
        add(listCard(), BorderLayout.CENTER);
        registerShortcuts();
        fillTree();
        loading = false;
        refresh();
    }

    // ------------------------------------------------------------------ layout
    private JComponent header() {
        JLabel title = new JLabel(Messages.PRODUCTS_TITLE.toString());
        title.setFont(ModernTheme.font(9, Font.BOLD));
        count.setForeground(ModernTheme.muted());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(10), 0));
        left.setOpaque(false);
        left.add(title);
        left.add(count);

        //a new product: green, in the filter card on the right
        PrimaryButton add = new PrimaryButton(Messages.NEW_PRODUCT.toString(), "/images/16/add.png");
        add.setColor(new java.awt.Color(22, 163, 74));
        add.addActionListener(e -> mpv5.YabsViewProxy.instance().getIdentifierView()
                .addTab(DatabaseObject.getObject(Context.getProduct()), Messages.NEW_PRODUCT));
        printing.init(listtable);
        printing.setTemplateActions(
                this::previewSelected,
                () -> exportList(false, true),
                () -> exportList(false, false));
        printing.setOpaque(false);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        right.add(add);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(left, BorderLayout.WEST);

        //filters
        search.putClientProperty("JTextField.placeholderText", Messages.PRODUCTS_SEARCH.toString());
        search.putClientProperty("JTextField.showClearButton", true);
        search.setToolTipText(Messages.PRODUCTS_SEARCH_TIP.toString());
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                typing.restart();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                typing.restart();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                typing.restart();
            }
        });
        search.addActionListener(e -> refresh());
        ButtonGroup g = new ButtonGroup();
        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        chips.setOpaque(false);
        for (ChipToggle c : new ChipToggle[]{kindAll, kindProducts, kindServices}) {
            g.add(c);
            chips.add(c);
            c.addActionListener(e -> refresh());
        }
        kindAll.setSelected(true);
        belowThreshold.setToolTipText(Messages.PRODUCTS_BELOW_THRESHOLD_TIP.toString());
        belowThreshold.addActionListener(e -> refresh());
        chips.add(belowThreshold);
        for (LabeledCombobox c : new LabeledCombobox[]{supplier, manufacturer}) {
            c.setSearchEnabled(true);
            c.setEditable(true);
            c.getComboBox().addActionListener(e -> refresh());
        }
        ModernTheme.roomyCombo(supplier);
        ModernTheme.roomyCombo(manufacturer);
        supplier.setContext(Context.getSupplier());
        manufacturer.setContext(Context.getManufacturer());
        supplier.setSelectedIndex(-1);
        manufacturer.setSelectedIndex(-1);
        JButton reset = new JButton(Messages.PRODUCTS_RESET.toString());
        reset.putClientProperty("JButton.buttonType", "toolBarButton");
        reset.setForeground(ModernTheme.accent());
        reset.addActionListener(e -> resetFilters());

        Card filters = new Card(null)
                .row(Card.field(Messages.PRODUCTS_SEARCH_LABEL.toString(), search, 3), Card.field(Messages.PRODUCTS_KIND.toString(), chips, 2))
                .row(Card.field(Messages.PRODUCTS_SUPPLIER.toString(), supplier.getComboBox()),
                        Card.field(Messages.PRODUCTS_MANUFACTURER.toString(), manufacturer.getComboBox()),
                        Card.field(null, reset), Card.field(null, right));

        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        p.setOpaque(false);
        p.add(top, BorderLayout.NORTH);
        p.add(filters, BorderLayout.CENTER);
        return p;
    }

    private JComponent groups() {
        gtree.setLargeModel(true);
        gtree.setContainerToNotify(this);
        gtree.addTreeSelectionListener(e -> refresh());
        JScrollPane sp = new JScrollPane(gtree);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        Card c = new Card(Messages.PRODUCTS_GROUPS.toString())
                .addFull(sp, 1)
                .addFull(Applets.hint(Messages.PRODUCTS_GROUPS_HINT.toString()));
        c.setPreferredSize(new Dimension(ModernTheme.px(240), ModernTheme.px(300)));
        return c;
    }

    private JComponent listCard() {
        new DragTableHandlerForDBOs(listtable, Context.getProduct());
        listtable.setAutoCreateRowSorter(true);
        listtable.setDragEnabled(true);
        listtable.setFillsViewportHeight(true);
        listtable.setSelectionMode(javax.swing.ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        ModernTheme.style(listtable);
        ((MPTable) listtable).setPersistanceHandler(new TableViewPersistenceHandler((MPTable) listtable, this));
        //double click opens the product
        listtable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    openSelected();
                }
            }
        });
        JScrollPane sp = new JScrollPane(listtable);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        JPanel host = new JPanel(new BorderLayout());
        host.setOpaque(false);
        host.add(sp, BorderLayout.CENTER);
        //the preview of the selected product at the right, its "New invoice" button above the list
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        buttons.setOpaque(false);
        ProductPreview.attach(listtable, 0, host, buttons);
        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(buttons, BorderLayout.WEST);
        host.add(north, BorderLayout.NORTH);
        //the export: below the table, on the left
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        bottom.setOpaque(false);
        bottom.add(printing);
        return new Card(null).addFull(host, 1).addFull(bottom);
    }

    // ------------------------------------------------------------------ data
    private void fillTree() {
        ArrayList<ProductGroup> data = null;
        try {
            data = DatabaseObject.getObjects(Context.getProductGroup());
        } catch (NodataFoundException ex) {
            Log.Debug(this, ex.getMessage());
        }
        ProductGroup g;
        try {
            g = (ProductGroup) DatabaseObject.getObject(Context.getProductGroup(), 1);
        } catch (NodataFoundException ex) {
            g = new ProductGroup(Messages.GROUPNAMES.toString());
            g.setIDS(-1);
        }
        gtree.setModel(ProductGroup.toTreeModel(data, g));
        SwingUtilities.invokeLater(() -> TreeFormat.expandTree(gtree));
    }

    public JTextField getSearchField() {
        return search;
    }

    private void resetFilters() {
        loading = true;
        try {
            search.setText("");
            kindAll.setSelected(true);
            belowThreshold.setSelected(false);
            supplier.setSelectedIndex(-1);
            manufacturer.setSelectedIndex(-1);
            gtree.clearSelection();
        } finally {
            loading = false;
        }
        refresh();
    }

    private void openSelected() {
        int v = listtable.getSelectedRow();
        if (v < 0) {
            return;
        }
        try {
            Object id = listtable.getModel().getValueAt(listtable.convertRowIndexToModel(v), 0);
            mpv5.YabsViewProxy.instance().getIdentifierView().addTab(
                    DatabaseObject.getObject(Context.getProduct(), Integer.valueOf(String.valueOf(id))));
        } catch (Exception ex) {
            Log.Debug(this, ex.getMessage());
        }
    }

    private void registerShortcuts() {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PREVIEW, "products.preview"); //NOI18N
        getActionMap().put("products.preview", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                previewSelected();
            }
        });
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PRINT, "products.print"); //NOI18N
        getActionMap().put("products.print", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportList(false, false);
            }
        });
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PDF, "products.pdf"); //NOI18N
        getActionMap().put("products.pdf", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportList(false, true);
            }
        });
    }

    void previewSelected() {
        if (listtable.getSelectedRowCount() == 1) {
            int v = listtable.getSelectedRow();
            try {
                Object id = listtable.getModel().getValueAt(listtable.convertRowIndexToModel(v), 0);
                DatabaseObject dob = DatabaseObject.getObject(Context.getProduct(), Integer.valueOf(String.valueOf(id)));
                mpv5.ui.toolbars.RecordActions.preview(dob);
                return;
            } catch (Exception ex) {
                Log.Debug(this, ex.getMessage());
            }
        }
        exportList(true, false);
    }

    private void exportList(boolean preview, boolean savePdf) {
        int[] selected = listtable.getSelectedRows();
        int[] rowsToExport = selected.length > 0 ? selected : new int[listtable.getRowCount()];
        if (selected.length == 0) {
            for (int i = 0; i < rowsToExport.length; i++) {
                rowsToExport[i] = i;
            }
        }
        if (rowsToExport.length == 0) {
            return;
        }
        mpv5.db.objects.Template tpl = mpv5.utils.export.JournalTemplateExport.resolveTemplate(mpv5.globals.Constants.TYPE_PRODUCT_LIST_REPORT);
        if (tpl == null) {
            return;
        }
        List<Object[]> rows = new ArrayList<Object[]>();
        java.math.BigDecimal totalNet = java.math.BigDecimal.ZERO;
        java.math.BigDecimal totalTax = java.math.BigDecimal.ZERO;
        javax.swing.table.TableModel tm = listtable.getModel();
        for (int vr : rowsToExport) {
            int mr = listtable.convertRowIndexToModel(vr);
            Object idObj = tm.getValueAt(mr, 0);
            if (idObj == null) {
                continue;
            }
            try {
                Product p = (Product) DatabaseObject.getObject(Context.getProduct(), Integer.valueOf(String.valueOf(idObj)));
                java.math.BigDecimal buy = p.__getInternalnetvalue() == null ? java.math.BigDecimal.ZERO : p.__getInternalnetvalue();
                java.math.BigDecimal net = p.__getExternalnetvalue() == null ? java.math.BigDecimal.ZERO : p.__getExternalnetvalue();
                java.math.BigDecimal taxPct = mpv5.db.objects.Tax.getTaxValue(p.__getTaxids());
                java.math.BigDecimal taxAmt = taxPct == null ? java.math.BigDecimal.ZERO
                        : net.multiply(taxPct).divide(new java.math.BigDecimal("100"), 2, java.math.RoundingMode.HALF_UP); //NOI18N
                totalNet = totalNet.add(net);
                totalTax = totalTax.add(taxAmt);
                String grp = mpv5.utils.export.JournalTemplateExport.lookupName(Context.getGroup(), p.__getGroupsids());
                // 9 columns matching demo-27.odt: Nr., Bezeichnung, Typ, Warengruppe, Menge / Einheit, EK netto, VK netto, USt. %, Gesamt netto
                rows.add(new Object[]{
                    mpv5.utils.export.JournalTemplateExport.safe(p.__getCnumber()),
                    mpv5.utils.export.JournalTemplateExport.safe(p.__getCname()),
                    Product.getTypeString(p.__getInttype()),
                    grp,
                    mpv5.utils.export.JournalTemplateExport.safe(p.__getMeasure()),
                    mpv5.utils.export.JournalTemplateExport.dec(buy),
                    mpv5.utils.export.JournalTemplateExport.dec(net),
                    taxPct == null ? "" : mpv5.utils.export.JournalTemplateExport.dec(taxPct) + " %", //NOI18N
                    mpv5.utils.export.JournalTemplateExport.dec(net)
                });
            } catch (Exception ex) {
                Log.Debug(this, ex.getMessage());
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        String title = Messages.PRODUCTS_TITLE.toString();
        java.util.Map<String, Object> fields = new java.util.TreeMap<String, Object>();
        fields.put("report.title", title); //NOI18N
        fields.put("report.group", Messages.ALL.toString()); //NOI18N
        fields.put("report.count", String.valueOf(rows.size())); //NOI18N
        fields.put("report.netvalue", mpv5.utils.export.JournalTemplateExport.money(totalNet)); //NOI18N
        fields.put("report.taxvalue", mpv5.utils.export.JournalTemplateExport.money(totalTax)); //NOI18N
        fields.put("report.grosvalue", mpv5.utils.export.JournalTemplateExport.money(totalNet.add(totalTax))); //NOI18N
        mpv5.utils.export.JournalTemplateExport.populateReport(tpl, title, fields, rows);
        if (preview) {
            mpv5.utils.export.JournalTemplateExport.preview(tpl);
        } else if (savePdf) {
            mpv5.utils.export.JournalTemplateExport.exportFile(tpl, true, title);
        } else {
            mpv5.utils.export.JournalTemplateExport.print(tpl, title);
        }
    }

    /**
     * The list again with all filters: search (every word; "-word" excludes),
     * kind, supplier, manufacturer and the selected product group
     */
    @Override
    public void refresh() {
        if (loading) {
            return;
        }
        typing.stop();
        QueryCriteria2 qc = new QueryCriteria2();
        String text = search.getText() == null ? "" : search.getText().trim();
        if (!text.isEmpty()) {
            List<List<QueryParameter>> ps = new ArrayList<List<QueryParameter>>();
            List<QueryParameter> not = new ArrayList<QueryParameter>();
            for (String word : text.split("\\s+")) {
                ArrayList<QueryParameter> psx = new ArrayList<QueryParameter>();
                ps.add(psx);
                for (String en : new Product().getStringVars()) {
                    if (!word.startsWith("-")) {
                        psx.add(new QueryParameter(Context.getProduct(), en, word, QueryParameter.LIKE));
                    } else if (word.length() > 1) {
                        not.add(new QueryParameter(Context.getProduct(), en, word.substring(1), QueryParameter.NOTLIKE));
                    }
                }
            }
            for (List<QueryParameter> p : ps) {
                if (!p.isEmpty()) {
                    qc.or(p);
                }
            }
            if (!not.isEmpty()) {
                qc.and(not);
            }
        }
        if (!kindAll.isSelected()) {
            qc.and(new QueryParameter(Context.getProduct(), "inttype",
                    kindServices.isSelected() ? Product.TYPE_SERVICE : Product.TYPE_PRODUCT, QueryParameter.EQUALS));
        }
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) gtree.getLastSelectedPathComponent();
        if (node != null && !node.isRoot() && node.getUserObject() instanceof ProductGroup) {
            qc.and(new QueryParameter(Context.getProduct(), "productgroupsids",
                    ((ProductGroup) node.getUserObject()).__getIDS(), QueryParameter.EQUALS));
        }
        Integer s = selectedId(supplier);
        if (s != null) {
            qc.and(new QueryParameter(Context.getProduct(), "suppliersids", s, QueryParameter.EQUALS));
        }
        Integer m = selectedId(manufacturer);
        if (m != null) {
            qc.and(new QueryParameter(Context.getProduct(), "manufacturersids", m, QueryParameter.EQUALS));
        }
        Context c = Context.getProduct();
        c.addReference(Context.getContact().getDbIdentity(), "ids", "suppliersids");
        c.addReference(Context.getGroup());
        String[] header = ProductPreview.productColumns();
        Object[][] data;
        try {
            data = QueryHandler.instanceOf().clone(c).select(Context.DETAILS_PRODUCTS, qc).getData();
        } catch (NodataFoundException ex) {
            data = new Object[0][header.length];
        }
        belowThresholdIds = queryBelowThresholdIds();
        if (belowThreshold.isSelected()) {
            data = filterByIds(data, belowThresholdIds);
        }
        int typeCol = 3;
        int notInInventoryCol = header.length - 1;
        for (Object[] row : data) {
            if (row != null && row.length > notInInventoryCol) {
                int type = parseProductType(row[typeCol]);
                String label = Product.getTypeString(type);
                row[typeCol] = label != null ? label : Product.getTypeString(Product.TYPE_PRODUCT);
                row[notInInventoryCol] = isNotInInventory(type, row[notInInventoryCol]);
            }
        }
        Class<?>[] types = new Class<?>[header.length];
        java.util.Arrays.fill(types, Object.class);
        types[notInInventoryCol] = Boolean.class;
        listtable.setModel(new MPTableModel(data, header, types));
        //the internal id is not shown
        TableFormat.stripColumn(listtable, 0);
        count.setText(String.format(Messages.PRODUCTS_COUNT.toString(), data.length));
    }

    private static int parseProductType(Object inttypeValue) {
        if (inttypeValue instanceof Number) {
            return ((Number) inttypeValue).intValue();
        }
        if (inttypeValue != null) {
            try {
                return Integer.parseInt(String.valueOf(inttypeValue).trim());
            } catch (NumberFormatException ignore) {
                // default to product
            }
        }
        return Product.TYPE_PRODUCT;
    }

    /**
     * @param inttype product type ({@link Product#TYPE_PRODUCT} / {@link Product#TYPE_SERVICE})
     * @param intinventorytypeValue raw DB value of {@code products.intinventorytype}
     * @return {@code true} for services or when inventory tracking is disabled ("Not in inventory")
     */
    static boolean isNotInInventory(int inttype, Object intinventorytypeValue) {
        if (inttype == Product.TYPE_SERVICE) {
            return true;
        }
        if (intinventorytypeValue == null) {
            return true;
        }
        if (intinventorytypeValue instanceof Boolean) {
            return !(Boolean) intinventorytypeValue;
        }
        if (intinventorytypeValue instanceof Number) {
            return ((Number) intinventorytypeValue).intValue() != 1;
        }
        return !"1".equals(String.valueOf(intinventorytypeValue).trim());
    }

    /**
     * @return ids of products whose stock reached the threshold:
     * products with inventory and the stock at or below the threshold
     * (without a threshold: used up, 0 or less)
     */
    private static java.util.Set<String> queryBelowThresholdIds() {
        java.util.Set<String> ids = new java.util.HashSet<String>();
        try {
            Object[][] rows = QueryHandler.getConnection().freeSelectQuery(
                    "SELECT ids FROM " + Context.getProduct().getDbIdentity()
                    + " WHERE inttype = " + Product.TYPE_PRODUCT
                    + " AND intinventorytype = 1 AND thresholdvalue > 0 AND stockvalue <= thresholdvalue",
                    mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
            if (rows != null) {
                for (Object[] r : rows) {
                    ids.add(String.valueOf(r[0]));
                }
            }
        } catch (Exception ex) {
            Log.Debug(ProductsOverview.class, ex.getMessage());
        }
        return ids;
    }

    private static Object[][] filterByIds(Object[][] data, java.util.Set<String> ids) {
        List<Object[]> l = new ArrayList<Object[]>();
        for (Object[] r : data) {
            if (r != null && r.length > 0 && ids.contains(String.valueOf(r[0]))) {
                l.add(r);
            }
        }
        return l.toArray(new Object[0][]);
    }

    private static Integer selectedId(LabeledCombobox c) {
        try {
            if (c.getComboBox().getSelectedIndex() >= 0 && c.getSelectedItem() != null) {
                return Integer.valueOf(c.getSelectedItem().getId());
            }
        } catch (Exception e) {
            //typed text that is no contact
        }
        return null;
    }

    @Override
    public void flush() {
        refresh();
    }
}
