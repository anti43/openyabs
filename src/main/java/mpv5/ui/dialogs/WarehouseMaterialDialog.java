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
package mpv5.ui.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.sql.Connection;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.handler.StockService;
import mpv5.handler.Warehouse;
import mpv5.handler.Warehouse.Hit;
import mpv5.handler.Warehouse.Location;
import mpv5.handler.Warehouse.Move;
import mpv5.logging.Log;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.Suggest;
import mpv5.utils.numberformat.FormatNumber;

/**
 * Books several products out of the warehouse in one step, for a document
 * (order) or without one: the list of products with location and quantity,
 * optionally taken into the document as positions right away.
 */
public final class WarehouseMaterialDialog extends JDialog {

    private static final long serialVersionUID = 1L;

    /**
     * What was done
     */
    public static final class Result {

        /**
         * Products booked out
         */
        public int booked;
        /**
         * Positions added to the document
         */
        public int billed;
        /**
         * The document (0: none)
         */
        public int itemId;
    }

    private final Result result = new Result();
    private final List<Location> locations;
    private final Rows rows = new Rows();
    private final JTable table = new JTable(rows);
    private final JTextField doc = ModernTheme.roomy(new JTextField());
    private final JLabel docInfo = new JLabel(" ");
    private final JTextField add = ModernTheme.roomy(new JTextField());
    private final JTextField note = ModernTheme.roomy(new JTextField());
    private final JCheckBox bill = new JCheckBox(tr(Messages.WAREHOUSE_MAT_BILL));
    private final JLabel booked = new JLabel(" ");
    private final JLabel empty = new JLabel();
    private final JLabel problem = new JLabel(" ");
    private final PrimaryButton ok = new PrimaryButton(tr(Messages.WAREHOUSE_MAT_BTN, 0), null);
    private final Suggest<Hit> docSuggest;
    private final Suggest<Hit> productSuggest;
    private int itemId;
    private boolean docFixed;

    /**
     * Shows the dialog
     *
     * @param parent
     * @param item the document to book for, may be null (chosen in the dialog)
     * @param productIds products to start with (e.g. selected in the
     * warehouse), may be empty
     * @return what was booked (booked 0: cancelled)
     */
    public static Result open(Component parent, Item item, List<Integer> productIds) {
        if (!Warehouse.available()) {
            Popup.notice(Messages.WAREHOUSE_TAB_TITLE + ": " + Messages.WAREHOUSE_MAT_NODB);
            return new Result();
        }
        Window owner = parent == null ? null : parent instanceof Window ? (Window) parent : SwingUtilities.getWindowAncestor(parent);
        WarehouseMaterialDialog d = new WarehouseMaterialDialog(owner, item, productIds == null ? Collections.<Integer>emptyList() : productIds);
        d.setVisible(true);
        return d.result;
    }

    private WarehouseMaterialDialog(Window owner, Item item, List<Integer> productIds) {
        super(owner, tr(Messages.WAREHOUSE_MAT_TITLE), ModalityType.APPLICATION_MODAL);
        List<Location> locs = new ArrayList<Location>();
        try {
            locs = Warehouse.locations(Warehouse.connection());
        } catch (Exception e) {
            Log.Debug(this, e);
        }
        locations = locs;

        docSuggest = new Suggest<Hit>(doc, q -> {
            try {
                return Warehouse.searchItems(Warehouse.connection(), q, 10);
            } catch (Exception e) {
                Log.Debug(this, e);
                return Collections.emptyList();
            }
        }, h -> "<b>" + esc(h.number) + "</b> " + esc(h.name) + (h.detail.isEmpty() ? "" : " · " + esc(h.detail)), this::chooseDoc);
        productSuggest = new Suggest<Hit>(add, q -> {
            try {
                return Warehouse.searchProducts(Warehouse.connection(), q, 12);
            } catch (Exception e) {
                Log.Debug(this, e);
                return Collections.emptyList();
            }
        }, h -> "<b>" + esc(h.number) + "</b> " + esc(h.name) + " <font color='" + hex(ModernTheme.muted()) + "'>"
                + esc(FormatNumber.formatDezimal(h.stock) + " " + h.measure) + "</font>", h -> {
                    addProduct(h.id);
                    SwingUtilities.invokeLater(() -> add.setText(""));
                });

        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(14, 16));
        root.add(top(), BorderLayout.NORTH);
        root.add(productList(), BorderLayout.CENTER);
        root.add(bottom(), BorderLayout.SOUTH);
        setContentPane(root);

        if (item != null && item.isExisting()) {
            Hit h = new Hit();
            h.id = item.__getIDS();
            h.number = item.__getCnumber();
            h.name = item.__getCname();
            chooseDoc(h);
            docFixed = true;
            doc.setEditable(false);
            setTitle(tr(Messages.WAREHOUSE_MAT_TITLE_FOR, item.__getCnumber()));
        }
        for (Integer id : productIds) {
            addProduct(id);
        }
        updateState();

        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(new Dimension(ModernTheme.px(820), ModernTheme.px(600)));
        setMinimumSize(new Dimension(ModernTheme.px(640), ModernTheme.px(460)));
        setLocationRelativeTo(owner);
        SwingUtilities.invokeLater(() -> (doc.isEditable() && rows.list.isEmpty() ? doc : add).requestFocusInWindow());
    }

    // ================================================================ layout
    private JComponent top() {
        Card card = new Card(null);
        JLabel intro = new JLabel("<html>" + esc(tr(Messages.WAREHOUSE_MAT_INTRO)) + "</html>");
        intro.setForeground(ModernTheme.muted());
        card.addFull(intro);
        doc.putClientProperty("JTextField.placeholderText", tr(Messages.WAREHOUSE_MAT_DOC_SEARCH));
        docInfo.setForeground(ModernTheme.muted());
        JPanel docPanel = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
        docPanel.setOpaque(false);
        docPanel.add(doc, BorderLayout.CENTER);
        docPanel.add(docInfo, BorderLayout.SOUTH);
        doc.getDocument().addDocumentListener(changes(() -> {
            if (!docFixed && (itemId > 0 && !doc.getText().trim().isEmpty())) {
                //typed over the chosen document
                itemId = 0;
                docInfo.setText(" ");
                updateState();
            } else if (doc.getText().trim().isEmpty()) {
                itemId = 0;
                updateState();
            }
        }));
        card.row(Card.field(tr(Messages.WAREHOUSE_MAT_DOC), docPanel, 2), Card.field(tr(Messages.WAREHOUSE_MAT_NOTE), note, 1));
        return card;
    }

    private JComponent productList() {
        Card card = new Card(tr(Messages.WAREHOUSE_MAT_LIST));
        add.putClientProperty("JTextField.placeholderText", tr(Messages.WAREHOUSE_MAT_ADD_HINT));
        //Enter with a number or EAN (scanner): the product directly
        add.addActionListener(e -> {
            String code = add.getText().trim();
            if (code.isEmpty()) {
                return;
            }
            Product p = StockService.find(code, true);
            if (p != null) {
                productSuggest.hide();
                addProduct(p.__getIDS());
                productSuggest.setText("");
            }
        });
        JButton remove = new JButton(tr(Messages.WAREHOUSE_MAT_REMOVE));
        remove.addActionListener(e -> removeSelected());
        JPanel addRow = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
        addRow.setOpaque(false);
        addRow.add(add, BorderLayout.CENTER);
        addRow.add(remove, BorderLayout.EAST);
        card.row(Card.field(tr(Messages.WAREHOUSE_MAT_ADD), addRow));

        ModernTheme.style(table);
        table.setSurrendersFocusOnKeystroke(true);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.getTableHeader().setReorderingAllowed(false);
        DefaultTableCellRenderer right = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
                Component c = super.getTableCellRendererComponent(t, v instanceof BigDecimal ? FormatNumber.formatDezimal((BigDecimal) v) : v,
                        sel, focus, row, col);
                setHorizontalAlignment(SwingConstants.RIGHT);
                if (!sel) {
                    Row r = rows.list.get(row);
                    c.setForeground(t.convertColumnIndexToModel(col) == Rows.STOCK && r.stockHere().compareTo(r.quantity) < 0
                            ? Applets.DANGER : t.getForeground());
                }
                return c;
            }
        };
        table.getColumnModel().getColumn(Rows.QTY).setCellRenderer(right);
        table.getColumnModel().getColumn(Rows.STOCK).setCellRenderer(right);
        JTextField qtyEditor = new JTextField();
        qtyEditor.setHorizontalAlignment(JTextField.RIGHT);
        DefaultCellEditor qe = new DefaultCellEditor(qtyEditor);
        qe.setClickCountToStart(1);
        table.getColumnModel().getColumn(Rows.QTY).setCellEditor(qe);
        JComboBox<Location> locBox = new JComboBox<Location>(locations.toArray(new Location[0]));
        table.getColumnModel().getColumn(Rows.LOCATION).setCellEditor(new DefaultCellEditor(locBox));
        int[] w = {110, 260, 150, 80, 70, 90};
        for (int i = 0; i < w.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
        }
        if (locations.size() < 2) {
            TableColumn c = table.getColumnModel().getColumn(Rows.LOCATION);
            table.removeColumn(c);
        }
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "remove");
        table.getActionMap().put("remove", new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                removeSelected();
            }
        });
        JScrollPane sp = new JScrollPane(table);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        empty.setText("<html><div style='text-align:center'>" + esc(tr(Messages.WAREHOUSE_MAT_EMPTY)) + "</div></html>");
        empty.setHorizontalAlignment(SwingConstants.CENTER);
        empty.setForeground(ModernTheme.muted());
        JPanel holder = new JPanel(new java.awt.CardLayout());
        holder.setOpaque(false);
        holder.add(sp, "table");
        holder.add(empty, "empty");
        card.addFull(holder, 1);
        rows.addTableModelListener(e -> {
            ((java.awt.CardLayout) holder.getLayout()).show(holder, rows.list.isEmpty() ? "empty" : "table");
            updateState();
        });
        ((java.awt.CardLayout) holder.getLayout()).show(holder, "empty");
        booked.setForeground(ModernTheme.muted());
        card.addFull(booked);
        return card;
    }

    private JComponent bottom() {
        problem.setForeground(Applets.DANGER);
        bill.setOpaque(false);
        bill.setToolTipText(tr(Messages.WAREHOUSE_MAT_BILL_TIP));
        JButton cancel = new JButton(Messages.WAREHOUSE_MAT_CANCEL.toString());
        cancel.addActionListener(e -> dispose());
        ok.addActionListener(e -> book());
        ok.getActionMap().put("yabs.primary", new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                book();
            }
        });
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        right.add(cancel);
        right.add(ok);
        JPanel left = new JPanel(new BorderLayout());
        left.setOpaque(false);
        left.add(bill, BorderLayout.NORTH);
        left.add(problem, BorderLayout.SOUTH);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(left, BorderLayout.CENTER);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    // ============================================================ behaviour
    private void chooseDoc(Hit h) {
        if (h == null) {
            return;
        }
        boolean fixed = docFixed;
        docFixed = true;
        docSuggest.setText(h.number);
        docFixed = fixed;
        itemId = h.id;
        docInfo.setText(h.name + (h.detail.isEmpty() ? "" : " · " + h.detail));
        updateState();
    }

    private void addProduct(int productId) {
        for (Row r : rows.list) {
            if (r.productId == productId) {
                r.quantity = r.quantity.add(BigDecimal.ONE);
                int i = rows.list.indexOf(r);
                rows.fireTableRowsUpdated(i, i);
                select(i);
                return;
            }
        }
        try {
            Product p = (Product) DatabaseObject.getObject(Context.getProduct(), productId);
            Row r = new Row();
            r.productId = productId;
            r.number = s(p.__getCnumber());
            r.name = s(p.__getCname());
            r.measure = s(p.__getMeasure());
            r.stock = Warehouse.stockOf(Warehouse.connection(), productId);
            //where most of it is, else the main location
            r.location = locations.isEmpty() ? null : locations.get(0);
            BigDecimal best = BigDecimal.ZERO;
            for (Location l : locations) {
                BigDecimal q = r.stock.getOrDefault(l.id, BigDecimal.ZERO);
                if (q.compareTo(best) > 0) {
                    best = q;
                    r.location = l;
                }
            }
            rows.list.add(r);
            rows.fireTableRowsInserted(rows.list.size() - 1, rows.list.size() - 1);
            select(rows.list.size() - 1);
        } catch (Exception e) {
            Log.Debug(this, e);
            problem.setText(e.getMessage());
        }
    }

    private void select(int row) {
        int v = table.convertRowIndexToView(row);
        if (v >= 0) {
            table.setRowSelectionInterval(v, v);
            table.scrollRectToVisible(table.getCellRect(v, 0, true));
        }
    }

    private void removeSelected() {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        int[] sel = table.getSelectedRows();
        List<Row> gone = new ArrayList<Row>();
        for (int v : sel) {
            gone.add(rows.list.get(table.convertRowIndexToModel(v)));
        }
        rows.list.removeAll(gone);
        rows.fireTableDataChanged();
    }

    private void updateState() {
        int n = 0;
        for (Row r : rows.list) {
            if (r.quantity.signum() > 0) {
                n++;
            }
        }
        ok.setText(tr(Messages.WAREHOUSE_MAT_BTN, n));
        ok.setEnabled(n > 0);
        bill.setEnabled(itemId > 0);
        if (itemId <= 0) {
            bill.setSelected(false);
            if (!docFixed) {
                docInfo.setText(doc.getText().trim().isEmpty() ? tr(Messages.WAREHOUSE_MAT_DOC_NONE) : docInfo.getText());
            }
            booked.setText(" ");
            return;
        }
        try {
            List<Move> moves = Warehouse.movesFor(Warehouse.connection(), itemId);
            int out = 0;
            int open = 0;
            for (Move m : moves) {
                if (Warehouse.OUT.equals(m.kind)) {
                    out++;
                    if (!m.billed) {
                        open++;
                    }
                }
            }
            booked.setText(out == 0 ? " " : tr(Messages.WAREHOUSE_MAT_BOOKED, out, open));
        } catch (Exception e) {
            Log.Debug(this, e);
        }
    }

    private void book() {
        if (table.isEditing()) {
            table.getCellEditor().stopCellEditing();
        }
        if (!docFixed && !doc.getText().trim().isEmpty() && itemId == 0) {
            try {
                itemId = Warehouse.findItem(Warehouse.connection(), doc.getText());
            } catch (Exception e) {
                Log.Debug(this, e);
            }
            if (itemId == 0) {
                problem.setText(tr(Messages.WAREHOUSE_ERR_ORDER, doc.getText().trim()));
                return;
            }
        }
        //less there than taken: ask once for all
        List<String> short_ = new ArrayList<String>();
        for (Row r : rows.list) {
            if (r.quantity.signum() > 0 && r.stockHere().compareTo(r.quantity) < 0) {
                short_.add(r.name + " (" + FormatNumber.formatDezimal(r.stockHere()) + ")");
            }
        }
        if (!short_.isEmpty() && JOptionPane.showConfirmDialog(this, tr(Messages.WAREHOUSE_MAT_ASK_SHORT, String.join(", ", short_)),
                getTitle(), JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            Connection conn = Warehouse.connection();
            int user = User.getCurrentUser().__getIDS();
            for (Row r : rows.list) {
                if (r.quantity.signum() <= 0) {
                    continue;
                }
                int loc = r.location != null ? r.location.id : Warehouse.mainLocation(conn, null);
                Warehouse.book(conn, r.productId, loc, r.quantity, Warehouse.OUT, user, itemId, note.getText().trim());
                mpv5.ui.panels.WarehousePanel.stockChanged(r.productId, true);
                result.booked++;
            }
            result.itemId = itemId;
            if (bill.isSelected() && itemId > 0) {
                Item item = (Item) DatabaseObject.getObject(Context.getInvoice(), itemId);
                result.billed = Warehouse.billInto(conn, item);
            }
            mpv5.ui.panels.WarehousePanel.refreshIfOpen();
            Notificator.raiseNotification(result.billed > 0 ? tr(Messages.WAREHOUSE_MAT_DONE_BILLED, result.booked, result.billed)
                    : tr(Messages.WAREHOUSE_MAT_DONE, result.booked), true);
            dispose();
        } catch (Exception e) {
            Log.Debug(this, e);
            problem.setText(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    // ============================================================== model
    private static final class Row {

        int productId;
        String number = "";
        String name = "";
        String measure = "";
        Location location;
        BigDecimal quantity = BigDecimal.ONE;
        Map<Integer, BigDecimal> stock = new HashMap<Integer, BigDecimal>();

        BigDecimal stockHere() {
            if (location == null) {
                BigDecimal t = BigDecimal.ZERO;
                for (BigDecimal b : stock.values()) {
                    t = t.add(b);
                }
                return t;
            }
            return stock.getOrDefault(location.id, BigDecimal.ZERO);
        }
    }

    private final class Rows extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        static final int NUMBER = 0;
        static final int NAME = 1;
        static final int LOCATION = 2;
        static final int QTY = 3;
        static final int MEASURE = 4;
        static final int STOCK = 5;
        final List<Row> list = new ArrayList<Row>();

        @Override
        public int getRowCount() {
            return list.size();
        }

        @Override
        public int getColumnCount() {
            return 6;
        }

        @Override
        public String getColumnName(int c) {
            switch (c) {
                case NUMBER:
                    return Messages.WAREHOUSE_MAT_C_NUMBER.toString();
                case NAME:
                    return Messages.WAREHOUSE_MAT_C_NAME.toString();
                case LOCATION:
                    return Messages.WAREHOUSE_MAT_C_LOCATION.toString();
                case QTY:
                    return Messages.WAREHOUSE_MAT_C_QTY.toString();
                case MEASURE:
                    return Messages.WAREHOUSE_MAT_C_MEASURE.toString();
                default:
                    return Messages.WAREHOUSE_MAT_C_STOCK.toString();
            }
        }

        @Override
        public boolean isCellEditable(int r, int c) {
            return c == QTY || c == LOCATION;
        }

        @Override
        public Object getValueAt(int r, int c) {
            Row x = list.get(r);
            switch (c) {
                case NUMBER:
                    return x.number;
                case NAME:
                    return x.name;
                case LOCATION:
                    return x.location;
                case QTY:
                    return x.quantity;
                case MEASURE:
                    return x.measure;
                default:
                    return x.stockHere();
            }
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            Row x = list.get(r);
            if (c == LOCATION && v instanceof Location) {
                x.location = (Location) v;
            } else if (c == QTY) {
                BigDecimal q = parse(String.valueOf(v));
                if (q != null && q.signum() >= 0) {
                    x.quantity = q;
                }
            }
            fireTableRowsUpdated(r, r);
        }
    }

    // ============================================================ helpers
    /**
     * Reads 1,5 / 1.5 / 1.000,5 / 1,000.5
     */
    public static BigDecimal parse(String text) {
        String t = text == null ? "" : text.trim().replace(" ", "").replace(" ", "");
        if (t.isEmpty()) {
            return null;
        }
        int comma = t.lastIndexOf(',');
        int dot = t.lastIndexOf('.');
        if (comma >= 0 && dot >= 0) {
            t = comma > dot ? t.replace(".", "").replace(',', '.') : t.replace(",", "");
        } else if (comma >= 0) {
            t = t.replace(',', '.');
        }
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static javax.swing.event.DocumentListener changes(Runnable r) {
        return new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                r.run();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                r.run();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                r.run();
            }
        };
    }

    private static String tr(Messages m, Object... args) {
        String t = m.toString();
        return args.length == 0 ? t : MessageFormat.format(t, args);
    }

    private static String s(String v) {
        return v == null ? "" : v;
    }

    private static String esc(String v) {
        return v == null ? "" : v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String hex(java.awt.Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }
}
