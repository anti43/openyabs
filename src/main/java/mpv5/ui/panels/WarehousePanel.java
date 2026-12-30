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
package mpv5.ui.panels;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.RowFilter;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.handler.StockService;
import mpv5.handler.Warehouse;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.Suggest;
import mpv5.ui.modern.Tile;
import mpv5.utils.numberformat.FormatNumber;
import mpv5.handler.Warehouse.Hit;
import mpv5.handler.Warehouse.Location;
import mpv5.handler.Warehouse.Move;
import mpv5.handler.Warehouse.Stock;
import mpv5.handler.Warehouse.Summary;

/**
 * The view of the warehouse: figures on top, the booking form on the left
 * (scan or type a product, the quantity, the location, optionally the order)
 * and on the right the stock per product and location or the movements, with
 * search, filters, CSV export and a context menu.
 * <p>
 * The stock of a product is the one YaBS keeps ({@code products.stockvalue}),
 * which its stock manager and invoices change too (see {@link Warehouse}).
 * With one location the view is a stock list with the history of every
 * product; locations and transfers show up once there is a second location.
 */
public final class WarehousePanel extends JPanel {

    private static final long serialVersionUID = 1L;
    static final Color GREEN = new Color(22, 163, 74);
    static final Color AMBER = new Color(180, 120, 0);
    private static final int MAX_MOVES = 3000;
    private static final int OUT = 0;
    private static final int IN = 1;
    private static final int TRANSFER = 2;

    private final String allLocations;

    // ------------------------------------------------------------ header
    private final JLabel subtitle = new JLabel(" ");
    private final Tile tileStock;
    private final Tile tileLow;
    private final Tile tileUnbilled;
    private final Tile tileToday;

    // ------------------------------------------------------------ booking form
    private final ChipToggle kindOut;
    private final ChipToggle kindIn;
    private final ChipToggle kindTransfer;
    private final JTextField product = ModernTheme.roomy(new JTextField());
    private final Suggest<Hit> productSuggest;
    private final JLabel productInfo = new JLabel(" ");
    private final JSpinner quantity = new JSpinner(new SpinnerNumberModel(1.0, 0.001, 1.0E9, 1.0));
    private final JComboBox<Location> from = new JComboBox<Location>();
    private final JComboBox<Location> to = new JComboBox<Location>();
    private final JLabel fromLabel = ModernTheme.fieldLabel("");
    private final JPanel toRow;
    private final JPanel fromRow = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
    private final JTextField order = ModernTheme.roomy(new JTextField());
    private final Suggest<Hit> orderSuggest;
    private final JLabel orderInfo = new JLabel(" ");
    private final JPanel orderRow;
    private final JTextField note = ModernTheme.roomy(new JTextField());
    private final JCheckBox scanMode;
    private final PrimaryButton book;
    private final JPanel lastPanel = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
    private final JLabel lastText = new JLabel();
    private int lastMoveId;
    private Product current;
    private final Timer productTyping = new Timer(250, e -> showProduct());
    private final Timer orderTyping = new Timer(250, e -> showOrder());

    // ------------------------------------------------------------ lists
    private final ChipToggle viewStock;
    private final ChipToggle viewMoves;
    private final CardLayout lists = new CardLayout();
    private final JPanel listPanel = new JPanel(lists);
    private final CardLayout filterCards = new CardLayout();
    private final JPanel filterPanel = new JPanel(filterCards);
    private final JTextField search = ModernTheme.roomy(new JTextField(16));
    private final JComboBox<Object> locationFilter = new JComboBox<Object>();
    private final JLabel count = new JLabel(" ");
    //created in the constructor: the column names need the translations
    private final StockModel stockModel;
    private final MoveModel moveModel;
    private final JTable stockTable;
    private final JTable moveTable;
    private final TableRowSorter<StockModel> stockSorter;
    private final TableRowSorter<MoveModel> moveSorter;
    private final ChipToggle stockAll;
    private final ChipToggle stockLow;
    private final ChipToggle movesAll;
    private final ChipToggle movesIn;
    private final ChipToggle movesOut;
    private final ChipToggle movesTransfer;
    private final ChipToggle movesCorrection;
    private final ChipToggle movesUnbilled;
    //edit mode: stock and minimum stock are edited in the table
    private final ChipToggle editMode;
    private final JLabel editBanner = new JLabel();
    private final Timer searchTyping = new Timer(200, e -> applyFilter());

    //the details of the selected row (a single click), right of the list
    private final JPanel details = new JPanel(new BorderLayout());
    private final JPanel detailsBody = new JPanel(new GridBagLayout());
    private int detailRow;
    //the product the details show (0: none or several)
    private int detailsProduct;

    private List<Location> locations = new ArrayList<Location>();
    private boolean loading;
    private boolean filling;

    public WarehousePanel() {
        super(new BorderLayout(ModernTheme.px(12), ModernTheme.px(12)));
        this.allLocations = tr(Messages.WAREHOUSE_FILTER_ALLLOCATIONS);
        stockModel = new StockModel();
        moveModel = new MoveModel();
        stockTable = new FitTable(stockModel);
        moveTable = new FitTable(moveModel);
        stockSorter = new TableRowSorter<StockModel>(stockModel);
        moveSorter = new TableRowSorter<MoveModel>(moveModel);
        setName("warehouse");
        setBackground(ModernTheme.background());
        setBorder(ModernTheme.padding(12, 14));

        tileStock = new Tile(tr(Messages.WAREHOUSE_TILE_STOCK), null);
        tileLow = new Tile(tr(Messages.WAREHOUSE_TILE_LOW), Applets.DANGER);
        tileUnbilled = new Tile(tr(Messages.WAREHOUSE_TILE_UNBILLED), AMBER);
        tileToday = new Tile(tr(Messages.WAREHOUSE_TILE_TODAY), GREEN);

        kindOut = new ChipToggle(tr(Messages.WAREHOUSE_KIND_OUT));
        kindIn = new ChipToggle(tr(Messages.WAREHOUSE_KIND_IN));
        kindTransfer = new ChipToggle(tr(Messages.WAREHOUSE_KIND_TRANSFER));
        scanMode = new JCheckBox(tr(Messages.WAREHOUSE_F_SCANMODE), setting(SCAN_MODE, true));
        book = new PrimaryButton(tr(Messages.WAREHOUSE_BTN_BOOK_OUT), null);
        productSuggest = new Suggest<Hit>(product, this::findProducts,
                h -> "<b>" + esc(h.number) + "</b>&nbsp; " + esc(h.name)
                + "&nbsp; <font color='" + hex(ModernTheme.muted()) + "'>"
                + esc(FormatNumber.formatDezimal(h.stock)) + " " + esc(h.measure)
                + (h.detail.isEmpty() ? "" : " · " + esc(h.detail)) + "</font>",
                h -> {
                    productSuggest().setText(h.number);
                    showProduct();
                    quantity.requestFocusInWindow();
                });
        orderSuggest = new Suggest<Hit>(order, this::findItems,
                h -> "<b>" + esc(h.number) + "</b>&nbsp; " + esc(Item.getTypeString(h.type))
                + "&nbsp; <font color='" + hex(ModernTheme.muted()) + "'>" + esc(h.detail)
                + (h.name.isEmpty() ? "" : " · " + esc(h.name)) + "</font>",
                h -> {
                    orderSuggest().setText(h.number);
                    showOrder();
                    note.requestFocusInWindow();
                });
        toRow = labeled(tr(Messages.WAREHOUSE_F_TARGET), to);
        orderRow = new JPanel(new BorderLayout(0, ModernTheme.px(2)));

        viewStock = new ChipToggle(tr(Messages.WAREHOUSE_T_STOCK));
        viewMoves = new ChipToggle(tr(Messages.WAREHOUSE_T_MOVES));
        stockAll = new ChipToggle(tr(Messages.WAREHOUSE_FILTER_ALL));
        stockLow = new ChipToggle(tr(Messages.WAREHOUSE_FILTER_LOW));
        movesAll = new ChipToggle(tr(Messages.WAREHOUSE_FILTER_ALL));
        movesIn = new ChipToggle(tr(Messages.WAREHOUSE_KIND_IN));
        movesOut = new ChipToggle(tr(Messages.WAREHOUSE_KIND_OUT));
        movesTransfer = new ChipToggle(tr(Messages.WAREHOUSE_KIND_TRANSFER));
        movesCorrection = new ChipToggle(tr(Messages.WAREHOUSE_KIND_CORRECTION));
        movesUnbilled = new ChipToggle(tr(Messages.WAREHOUSE_FILTER_UNBILLED));
        editMode = new ChipToggle("✎ " + tr(Messages.WAREHOUSE_EDIT));

        JPanel north = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        north.setOpaque(false);
        north.add(header(), BorderLayout.NORTH);
        north.add(tiles(), BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);
        //the list on the left, the booking and the details of the selected row on the right
        add(bookingCard(), BorderLayout.EAST);
        add(listCard(), BorderLayout.CENTER);
        keys();
        setKind(OUT);

        //read again when the tab is shown (stock may have changed in YaBS meanwhile)
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                reload();
            }
        });
    }

    private Suggest<Hit> productSuggest() {
        return productSuggest;
    }

    private Suggest<Hit> orderSuggest() {
        return orderSuggest;
    }

    // ================================================================ layout
    private JComponent header() {
        JLabel title = new JLabel(tr(Messages.WAREHOUSE_TAB_TITLE));
        title.setFont(ModernTheme.font(9, Font.BOLD));
        subtitle.setForeground(ModernTheme.muted());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(10), 0));
        left.setOpaque(false);
        left.add(title);
        left.add(subtitle);

        JButton locs = ModernTheme.actionButton(new JButton(tr(Messages.WAREHOUSE_BTN_LOCATIONS) + " ▾"), null);
        locs.addActionListener(e -> locationMenu().show(locs, 0, locs.getHeight()));
        JButton stockManager = ModernTheme.actionButton(new JButton(tr(Messages.WAREHOUSE_BTN_STOCKMANAGER)), null);
        stockManager.setToolTipText(tr(Messages.WAREHOUSE_BTN_STOCKMANAGER_TIP));
        stockManager.addActionListener(e -> openStockManager());
        JButton refresh = ModernTheme.actionButton(new JButton(tr(Messages.WAREHOUSE_BTN_REFRESH)), null);
        refresh.setToolTipText(tr(Messages.WAREHOUSE_BTN_REFRESH) + " (F5)");
        refresh.addActionListener(e -> reload());
        JButton sales = ModernTheme.actionButton(new JButton(tr(Messages.SALES_TITLE)), null);
        sales.setToolTipText(tr(Messages.SALES_NAV_TIP));
        sales.addActionListener(e -> SalesStatisticsPanel.open());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        right.add(sales);
        right.add(stockManager);
        right.add(locs);
        right.add(refresh);

        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(left, BorderLayout.WEST);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    private JComponent tiles() {
        JPanel p = new JPanel(new GridLayout(1, 0, ModernTheme.px(10), 0));
        p.setOpaque(false);
        p.add(tileStock.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> showStock(stockAll)));
        p.add(tileLow.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> showStock(stockLow)));
        p.add(tileUnbilled.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> showMoves(movesUnbilled, "")));
        p.add(tileToday.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> showMoves(movesAll, "")));
        return p;
    }

    private JComponent bookingCard() {
        Card card = new Card(tr(Messages.WAREHOUSE_CARD_BOOK));

        ButtonGroup g = new ButtonGroup();
        JPanel kinds = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        kinds.setOpaque(false);
        ChipToggle[] chips = {kindOut, kindIn, kindTransfer};
        for (int i = 0; i < chips.length; i++) {
            final int k = i;
            g.add(chips[i]);
            kinds.add(chips[i]);
            chips[i].addActionListener(e -> setKind(k));
        }
        kindOut.setToolTipText(tr(Messages.WAREHOUSE_KIND_OUT_TIP) + " (Alt+1)");
        kindIn.setToolTipText(tr(Messages.WAREHOUSE_KIND_IN_TIP) + " (Alt+2)");
        kindTransfer.setToolTipText(tr(Messages.WAREHOUSE_KIND_TRANSFER_TIP) + " (Alt+3)");
        card.addFull(kinds);

        product.putClientProperty("JTextField.placeholderText", tr(Messages.WAREHOUSE_F_PRODUCT_HINT));
        product.putClientProperty("JTextField.showClearButton", true);
        product.setToolTipText(tr(Messages.WAREHOUSE_F_PRODUCT_TIP));
        product.getDocument().addDocumentListener(changes(() -> productTyping.restart()));
        product.addActionListener(e -> {
            if (scanMode.isSelected()) {
                book();
            } else {
                showProduct();
                quantity.requestFocusInWindow();
            }
        });
        productTyping.setRepeats(false);
        productInfo.setVerticalAlignment(SwingConstants.TOP);
        productInfo.setVisible(false);
        orderInfo.setVisible(false);
        JPanel productRow = labeled(tr(Messages.WAREHOUSE_F_PRODUCT) + " (F2)", product);
        card.addFull(productRow);
        card.addFull(productInfo);

        JComponent qEditor = quantity.getEditor();
        if (qEditor instanceof JSpinner.DefaultEditor) {
            JTextField tf = ((JSpinner.DefaultEditor) qEditor).getTextField();
            tf.setColumns(5);
            tf.setHorizontalAlignment(SwingConstants.RIGHT);
            tf.addActionListener(e -> book());
        }
        ModernTheme.roomyCombo(from);
        ModernTheme.roomyCombo(to);
        from.addActionListener(e -> {
            if (!filling) {
                showProduct();
            }
        });
        JPanel qRow = new JPanel(new GridBagLayout());
        qRow.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 0.35;
        qRow.add(labeled(tr(Messages.WAREHOUSE_F_QUANTITY), quantity), c);
        c.gridx = 1;
        c.weightx = 0.65;
        c.insets = new Insets(0, ModernTheme.px(10), 0, 0);
        fromRow.setOpaque(false);
        fromRow.add(fromLabel, BorderLayout.NORTH);
        fromRow.add(from, BorderLayout.CENTER);
        qRow.add(fromRow, c);
        card.addFull(qRow);

        JButton swap = new JButton("⇅");
        swap.setToolTipText(tr(Messages.WAREHOUSE_BTN_SWAP));
        swap.addActionListener(e -> {
            Object a = from.getSelectedItem();
            from.setSelectedItem(to.getSelectedItem());
            to.setSelectedItem(a);
        });
        toRow.add(swap, BorderLayout.EAST);
        card.addFull(toRow);

        order.putClientProperty("JTextField.placeholderText", tr(Messages.WAREHOUSE_F_ORDER_HINT));
        order.putClientProperty("JTextField.showClearButton", true);
        order.getDocument().addDocumentListener(changes(() -> orderTyping.restart()));
        order.addActionListener(e -> note.requestFocusInWindow());
        orderTyping.setRepeats(false);
        orderRow.setOpaque(false);
        orderRow.add(labeled(tr(Messages.WAREHOUSE_F_ORDER), order), BorderLayout.CENTER);
        orderRow.add(orderInfo, BorderLayout.SOUTH);
        card.addFull(orderRow);

        note.addActionListener(e -> book());
        card.addFull(labeled(tr(Messages.WAREHOUSE_F_NOTE), note));

        scanMode.setOpaque(false);
        scanMode.setToolTipText(tr(Messages.WAREHOUSE_F_SCANMODE_TIP));
        scanMode.addActionListener(e -> setSetting(SCAN_MODE, scanMode.isSelected()));
        card.addFull(scanMode);

        book.addActionListener(e -> book());
        book.setToolTipText(tr(Messages.WAREHOUSE_BTN_BOOK_TIP));
        card.addFull(book);

        lastPanel.setOpaque(false);
        lastPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, ModernTheme.border()), ModernTheme.padding(6, 0)));
        lastText.setForeground(ModernTheme.muted());
        JButton undo = new JButton(tr(Messages.WAREHOUSE_BTN_UNDO));
        undo.setToolTipText(tr(Messages.WAREHOUSE_BTN_UNDO_TIP));
        undo.addActionListener(e -> undo(lastMoveId, true));
        lastPanel.add(lastText, BorderLayout.CENTER);
        lastPanel.add(undo, BorderLayout.EAST);
        lastPanel.setVisible(false);
        card.addFull(lastPanel);
        //the details of the selected row: in the same card, below the form
        card.addFull(detailsPane());

        card.setPreferredSize(null);
        //follows the width of the column, scrolls down when the details are long
        JPanel holder = new WidthPanel();
        holder.setOpaque(false);
        holder.add(card, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(holder, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
            private static final long serialVersionUID = 1L;

            @Override
            public java.awt.Dimension getPreferredSize() {
                return new java.awt.Dimension(ModernTheme.px(370), ModernTheme.px(100));
            }
        };
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        return sp;
    }

    private JComponent listCard() {
        Card card = new Card(null);

        ButtonGroup views = new ButtonGroup();
        views.add(viewStock);
        views.add(viewMoves);
        viewStock.setSelected(true);
        viewStock.addActionListener(e -> switchView());
        viewMoves.addActionListener(e -> switchView());
        JPanel seg = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        seg.setOpaque(false);
        seg.add(viewStock);
        seg.add(viewMoves);

        search.putClientProperty("JTextField.placeholderText", tr(Messages.WAREHOUSE_F_SEARCH));
        search.putClientProperty("JTextField.showClearButton", true);
        search.setToolTipText(tr(Messages.WAREHOUSE_F_SEARCH) + " (Ctrl+F)");
        search.getDocument().addDocumentListener(changes(() -> searchTyping.restart()));
        searchTyping.setRepeats(false);
        ModernTheme.roomyCombo(locationFilter);
        locationFilter.addActionListener(e -> {
            if (!filling) {
                applyFilter();
            }
        });
        JButton export = new JButton(tr(Messages.WAREHOUSE_BTN_EXPORT));
        export.setToolTipText(tr(Messages.WAREHOUSE_BTN_EXPORT_TIP));
        export.addActionListener(e -> exportCsv());
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        tools.setOpaque(false);
        tools.add(search);
        tools.add(locationFilter);
        tools.add(editMode);
        tools.add(export);
        registerExportShortcuts();
        editMode.setToolTipText(tr(Messages.WAREHOUSE_EDIT_TIP));
        editMode.addActionListener(e -> editModeChanged());

        JPanel top = new JPanel(new BorderLayout(ModernTheme.px(10), ModernTheme.px(8)));
        top.setOpaque(false);
        top.add(seg, BorderLayout.WEST);
        top.add(tools, BorderLayout.EAST);
        filterPanel.setOpaque(false);
        filterPanel.add(chips(stockAll, stockLow), "stock");
        filterPanel.add(chips(movesAll, movesIn, movesOut, movesTransfer, movesCorrection, movesUnbilled), "moves");
        stockLow.setToolTipText(tr(Messages.WAREHOUSE_FILTER_LOW_TIP));
        movesCorrection.setToolTipText(tr(Messages.WAREHOUSE_KIND_CORRECTION_TIP));
        movesUnbilled.setToolTipText(tr(Messages.WAREHOUSE_FILTER_UNBILLED_TIP));
        top.add(filterPanel, BorderLayout.SOUTH);
        card.addFull(top);

        table(stockTable, stockSorter);
        table(moveTable, moveSorter);
        stockTable.addMouseListener(popup(true));
        moveTable.addMouseListener(popup(false));
        //short columns keep their width, product and note take what is left
        int[] w = {80, 110, 85, 210, 120, 95, 80, 115, 160, 85};
        int[] min = {78, 105, 70, 160, 90, 80, 60, 105, 60, 70};
        for (int i = 0; i < w.length; i++) {
            moveTable.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
            moveTable.getColumnModel().getColumn(i).setMinWidth(ModernTheme.px(min[i]));
        }
        listPanel.setOpaque(false);
        listPanel.add(scroll(stockTable), "stock");
        listPanel.add(scroll(moveTable), "moves");
        stockTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateDetails();
                fillFromSelection();
            }
        });
        moveTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateDetails();
                fillFromSelection();
            }
        });
        editBanner.setText("<html>" + esc(tr(Messages.WAREHOUSE_EDIT_BANNER)) + "</html>");
        editBanner.setOpaque(true);
        editBanner.setBackground(ModernTheme.accentSoft());
        editBanner.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.accent()),
                ModernTheme.padding(6, 10)));
        editBanner.setVisible(false);
        card.addFull(editBanner);
        stockTable.setDefaultEditor(BigDecimal.class, new NumberEditor());
        card.addFull(listPanel, 1);

        count.setForeground(ModernTheme.muted());
        JLabel hint = new JLabel(tr(Messages.WAREHOUSE_LIST_HINT));
        hint.setForeground(ModernTheme.muted());
        hint.setFont(ModernTheme.font(-1, Font.PLAIN));
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(count, BorderLayout.WEST);
        bottom.add(hint, BorderLayout.EAST);
        card.addFull(bottom);
        return card;
    }

    private JPanel chips(ChipToggle... chips) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        p.setOpaque(false);
        ButtonGroup g = new ButtonGroup();
        for (ChipToggle c : chips) {
            g.add(c);
            p.add(c);
            c.addActionListener(e -> applyFilter());
        }
        chips[0].setSelected(true);
        return p;
    }

    private void table(JTable t, TableRowSorter<?> sorter) {
        ModernTheme.style(t);
        t.setRowSorter(sorter);
        t.setAutoCreateColumnsFromModel(true);
        Cells cells = new Cells();
        t.setDefaultRenderer(Object.class, cells);
        t.setDefaultRenderer(String.class, cells);
        t.setDefaultRenderer(BigDecimal.class, cells);
        t.setDefaultRenderer(LocalDate.class, cells);
        t.getTableHeader().setReorderingAllowed(false);
        ModernTheme.tabLeaves(t);
        t.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open");
        t.getActionMap().put("open", new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                defaultAction(t);
            }
        });
    }

    private JScrollPane scroll(JTable t) {
        JScrollPane sp = new JScrollPane(t, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        return sp;
    }

    private JPanel labeled(String label, JComponent field) {
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
        p.setOpaque(false);
        p.add(ModernTheme.fieldLabel(label), BorderLayout.NORTH);
        p.add(field, BorderLayout.CENTER);
        return p;
    }

    private static DocumentListener changes(Runnable r) {
        return new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                r.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                r.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                r.run();
            }
        };
    }

    private void keys() {
        key(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "reload", this::reload);
        key(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "product", () -> {
            product.requestFocusInWindow();
            product.selectAll();
        });
        key(KeyStroke.getKeyStroke(KeyEvent.VK_F, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "search", () -> {
            search.requestFocusInWindow();
            search.selectAll();
        });
        key(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, java.awt.event.InputEvent.CTRL_DOWN_MASK), "book", this::book);
        key(KeyStroke.getKeyStroke(KeyEvent.VK_1, java.awt.event.InputEvent.ALT_DOWN_MASK), "kind1", () -> setKind(OUT));
        key(KeyStroke.getKeyStroke(KeyEvent.VK_2, java.awt.event.InputEvent.ALT_DOWN_MASK), "kind2", () -> setKind(IN));
        key(KeyStroke.getKeyStroke(KeyEvent.VK_3, java.awt.event.InputEvent.ALT_DOWN_MASK), "kind3", () -> setKind(TRANSFER));
    }

    private void key(KeyStroke k, String name, Runnable r) {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(k, "warehouse." + name);
        getActionMap().put("warehouse." + name, new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                r.run();
            }
        });
    }

    // ================================================================ form
    private int kind() {
        return kindTransfer.isSelected() ? TRANSFER : kindIn.isSelected() ? IN : OUT;
    }

    private void setKind(int k) {
        (k == TRANSFER ? kindTransfer : k == IN ? kindIn : kindOut).setSelected(true);
        toRow.setVisible(k == TRANSFER);
        orderRow.setVisible(k != TRANSFER);
        fromLabel.setText(tr(k == TRANSFER ? Messages.WAREHOUSE_F_FROM : Messages.WAREHOUSE_F_LOCATION));
        book.setText(tr(k == TRANSFER ? Messages.WAREHOUSE_BTN_BOOK_TRANSFER : k == IN ? Messages.WAREHOUSE_BTN_BOOK_IN
                : Messages.WAREHOUSE_BTN_BOOK_OUT));
        book.setColor(k == TRANSFER ? ModernTheme.accent() : k == IN ? GREEN : Applets.DANGER);
        if (k == TRANSFER && to.getSelectedItem() == from.getSelectedItem() && to.getItemCount() > 1) {
            to.setSelectedIndex(from.getSelectedIndex() == 0 ? 1 : 0);
        }
        revalidate();
        repaint();
    }

    private List<Hit> findProducts(String text) {
        try {
            return Warehouse.searchProducts(Warehouse.connection(), text, 12);
        } catch (Exception e) {
            Log.Debug(this, e);
            return Collections.emptyList();
        }
    }

    private List<Hit> findItems(String text) {
        try {
            return Warehouse.searchItems(Warehouse.connection(), text, 12);
        } catch (Exception e) {
            Log.Debug(this, e);
            return Collections.emptyList();
        }
    }

    /**
     * Shows the product of the field: name, unit and its stock per location
     */
    private void showProduct() {
        productTyping.stop();
        showProduct0();
        productInfoVisibility();
    }

    /**
     * The short info below the product field is left out while the details
     * below show the same product
     */
    private void productInfoVisibility() {
        boolean same = current != null && details.isVisible() && detailsProduct == current.__getIDS();
        productInfo.setVisible(!same && !productInfo.getText().trim().isEmpty());
    }

    private void showProduct0() {
        String text = product.getText().trim();
        if (text.isEmpty()) {
            current = null;
            productInfo.setText(" ");
            return;
        }
        Product p = StockService.find(text, true);
        current = p;
        if (p == null) {
            productInfo.setText("<html><font color='" + hex(Applets.DANGER) + "'>" + esc(tr(Messages.WAREHOUSE_ERR_PRODUCT, text))
                    + "</font></html>");
            return;
        }
        StringBuilder sb = new StringBuilder("<html><b>").append(esc(p.__getCname())).append("</b><br>")
                .append("<font color='").append(hex(ModernTheme.muted())).append("'>")
                .append(esc(p.__getCnumber())).append(" · ").append(esc(p.__getMeasure()));
        try {
            Map<Integer, BigDecimal> at = Warehouse.stockOf(Warehouse.connection(), p.__getIDS());
            BigDecimal total = p.__getStockvalue() == null ? BigDecimal.ZERO : p.__getStockvalue();
            sb.append("<br>").append(esc(tr(Messages.WAREHOUSE_INFO_TOTAL))).append(": <b>").append(FormatNumber.formatDezimal(total))
                    .append("</b>");
            if (p.__getThresholdvalue() != null && p.__getThresholdvalue().signum() > 0) {
                sb.append(" · ").append(esc(tr(Messages.WAREHOUSE_INFO_MIN))).append(": ").append(FormatNumber.formatDezimal(p.__getThresholdvalue()));
            }
            for (Location l : locations.size() > 1 ? locations : Collections.<Location>emptyList()) {
                BigDecimal q = at.get(l.id);
                if (q != null) {
                    Location sel = (Location) from.getSelectedItem();
                    boolean here = sel != null && sel.id == l.id;
                    sb.append("<br>").append(here ? "<b>" : "").append("• ").append(esc(l.name)).append(": ")
                            .append(FormatNumber.formatDezimal(q)).append(here ? "</b>" : "");
                }
            }
            if (p.__getIntinventorytype() != 1) {
                sb.append("<br><i>").append(esc(tr(Messages.WAREHOUSE_INFO_UNTRACKED))).append("</i>");
            }
        } catch (Exception e) {
            Log.Debug(this, e);
        }
        productInfo.setText(sb.append("</font></html>").toString());
    }

    private void showOrder() {
        orderTyping.stop();
        showOrder0();
        orderInfo.setVisible(!orderInfo.getText().trim().isEmpty());
    }

    private void showOrder0() {
        String text = order.getText().trim();
        if (text.isEmpty()) {
            orderInfo.setText(" ");
            return;
        }
        try {
            int id = Warehouse.findItem(Warehouse.connection(), text);
            if (id == 0) {
                orderInfo.setText("<html><font color='" + hex(Applets.DANGER) + "'>" + esc(tr(Messages.WAREHOUSE_ERR_ORDER, text)) + "</font></html>");
                return;
            }
            Item item = (Item) DatabaseObject.getObject(Context.getInvoice(), id);
            String contact = "";
            try {
                contact = DatabaseObject.getObject(Context.getContact(), item.__getContactsids()).__getCname();
            } catch (Exception ignore) {
                //no contact
            }
            orderInfo.setText("<html><font color='" + hex(ModernTheme.muted()) + "'>" + esc(Item.getTypeString(item.__getInttype()))
                    + " " + esc(item.__getCnumber()) + (contact.isEmpty() ? "" : " · " + esc(contact)) + "</font></html>");
        } catch (Exception e) {
            Log.Debug(this, e);
            orderInfo.setText(" ");
        }
    }

    /**
     * Puts a product (and a location) into the form
     */
    /**
     * A single click on a row fills the booking form with its product and
     * location (the kind stays, the focus stays in the list)
     */
    private void fillFromSelection() {
        JTable t = viewStock.isSelected() ? stockTable : moveTable;
        if (t.getSelectedRowCount() != 1) {
            return;
        }
        int row = t.getSelectedRow();
        String number;
        int loc;
        if (t == stockTable) {
            StockRow r = stockModel.rows.get(t.convertRowIndexToModel(row));
            int col = t.getSelectedColumn() < 0 ? -1 : t.convertColumnIndexToModel(t.getSelectedColumn());
            number = r.number;
            loc = stockModel.locationOf(col, r);
        } else {
            Move m = moveModel.rows.get(t.convertRowIndexToModel(row));
            number = m.productNumber;
            loc = m.locationId;
        }
        if (number.equals(product.getText().trim()) && from.getSelectedItem() != null
                && ((Location) from.getSelectedItem()).id == loc) {
            return;
        }
        productSuggest.setText(number);
        productSuggest.hide();
        filling = true;
        try {
            for (int i = 0; i < from.getItemCount(); i++) {
                if (from.getItemAt(i).id == loc) {
                    from.setSelectedIndex(i);
                }
            }
        } finally {
            filling = false;
        }
        showProduct();
    }

    private void prefill(int kind, String productNumber, int locationId) {
        setKind(kind);
        productSuggest.setText(productNumber);
        for (int i = 0; i < from.getItemCount(); i++) {
            if (from.getItemAt(i).id == locationId) {
                from.setSelectedIndex(i);
            }
        }
        showProduct();
        quantity.requestFocusInWindow();
        JComponent ed = quantity.getEditor();
        if (ed instanceof JSpinner.DefaultEditor) {
            ((JSpinner.DefaultEditor) ed).getTextField().selectAll();
        }
    }

    private BigDecimal quantity() {
        try {
            quantity.commitEdit();
        } catch (java.text.ParseException e) {
            return null;
        }
        Object v = quantity.getValue();
        return v instanceof Number ? new BigDecimal(v.toString()).stripTrailingZeros() : null;
    }

    private void book() {
        productSuggest.hide();
        orderSuggest.hide();
        String code = product.getText().trim();
        if (code.isEmpty()) {
            product.requestFocusInWindow();
            return;
        }
        Product p = StockService.find(code, true);
        if (p == null) {
            popup(tr(Messages.WAREHOUSE_ERR_PRODUCT, code));
            product.requestFocusInWindow();
            product.selectAll();
            return;
        }
        BigDecimal q = quantity();
        if (q == null || q.signum() <= 0) {
            popup(tr(Messages.WAREHOUSE_ERR_QUANTITY));
            return;
        }
        Location loc = (Location) from.getSelectedItem();
        if (loc == null) {
            popup(tr(Messages.WAREHOUSE_ERR_LOCATION));
            return;
        }
        int k = kind();
        try {
            Connection conn = Warehouse.connection();
            int user = User.getCurrentUser().__getIDS();
            if (k != IN) {
                //more than is there: ask (the stock may simply not have been booked in)
                BigDecimal here = Warehouse.stockOf(conn, p.__getIDS()).getOrDefault(loc.id, BigDecimal.ZERO);
                if (here.compareTo(q) < 0 && JOptionPane.showConfirmDialog(this,
                        tr(Messages.WAREHOUSE_ASK_NEGATIVE, FormatNumber.formatDezimal(here), loc.name, p.__getCname()),
                        tr(Messages.WAREHOUSE_TAB_TITLE), JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
                    return;
                }
            }
            String text;
            if (k == TRANSFER) {
                Location target = (Location) to.getSelectedItem();
                if (target == null || target.id == loc.id) {
                    popup(tr(Messages.WAREHOUSE_ERR_TARGET));
                    return;
                }
                int[] ids = Warehouse.transfer(conn, p.__getIDS(), loc.id, target.id, q, user, note.getText());
                lastMoveId = ids[0];
                text = tr(Messages.WAREHOUSE_LAST_TRANSFER, FormatNumber.formatDezimal(q), p.__getCname(), loc.name, target.name);
            } else {
                int itemId = Warehouse.findItem(conn, order.getText());
                if (!order.getText().trim().isEmpty() && itemId == 0) {
                    popup(tr(Messages.WAREHOUSE_ERR_ORDER, order.getText()));
                    return;
                }
                lastMoveId = Warehouse.book(conn, p.__getIDS(), loc.id, q,
                        k == OUT ? Warehouse.OUT : Warehouse.IN, user, itemId, note.getText());
                text = tr(k == OUT ? Messages.WAREHOUSE_LAST_OUT : Messages.WAREHOUSE_LAST_IN, FormatNumber.formatDezimal(q), p.__getCname(), loc.name);
                stockChanged(p.__getIDS(), k == OUT);
            }
            lastText.setText("<html>" + esc(text) + "</html>");
            lastPanel.setVisible(true);
            notify(tr(Messages.WAREHOUSE_BOOKED, text));
            productSuggest.setText("");
            current = null;
            productInfo.setText(" ");
            productInfo.setVisible(false);
            quantity.setValue(1.0);
            product.requestFocusInWindow();
            reload();
        } catch (Exception e) {
            Log.Debug(this, e);
            error(e.getMessage());
        }
    }

    /**
     * The stock of the product was changed in the database: YaBS reads it
     * again, and warns as it does itself when the minimum stock is reached
     */
    public static void stockChanged(int productId, boolean warn) {
        DatabaseObject.uncacheObject(Context.getProduct(), productId);
        if (!warn) {
            return;
        }
        try {
            Product fresh = (Product) DatabaseObject.getObject(Context.getProduct(), productId);
            if (fresh.__getThresholdvalue() != null && fresh.__getThresholdvalue().signum() > 0 && fresh.isBelowThreshold()) {
                Notificator.raiseNotification(Messages.INVENTORY_STOCK_TRESHOLD + fresh.toString(), true, true, fresh);
            }
        } catch (Exception e) {
            Log.Debug(WarehousePanel.class, e);
        }
    }

    private void undo(int moveId, boolean last) {
        if (moveId <= 0) {
            return;
        }
        try {
            int productId = Warehouse.undo(Warehouse.connection(), moveId);
            if (productId > 0) {
                stockChanged(productId, false);
            }
            if (last || moveId == lastMoveId) {
                lastMoveId = 0;
                lastPanel.setVisible(false);
            }
            notify(tr(Messages.WAREHOUSE_UNDONE));
            reload();
        } catch (Exception e) {
            Log.Debug(this, e);
            error(tr(Messages.WAREHOUSE_ERR_UNDO, e.getMessage()));
        }
    }

    // ================================================================ locations
    private JPopupMenu locationMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem add = new JMenuItem(tr(Messages.WAREHOUSE_BTN_ADDLOCATION) + "…");
        add.setToolTipText(tr(Messages.WAREHOUSE_MENU_ADDLOCATION_TIP));
        add.addActionListener(e -> addLocation());
        m.add(add);
        JMenu rename = new JMenu(tr(Messages.WAREHOUSE_BTN_RENAMELOCATION));
        JMenu delete = new JMenu(tr(Messages.WAREHOUSE_BTN_DELETELOCATION));
        for (Location l : locations) {
            JMenuItem r = new JMenuItem(l.name + "…");
            r.addActionListener(e -> renameLocation(l));
            rename.add(r);
            if (!l.main) {
                JMenuItem d = new JMenuItem(l.name);
                d.addActionListener(e -> deleteLocation(l));
                delete.add(d);
            }
        }
        rename.setEnabled(!locations.isEmpty());
        delete.setEnabled(locations.size() > 1);
        m.add(rename);
        m.add(delete);
        m.addSeparator();
        javax.swing.JCheckBoxMenuItem start = new javax.swing.JCheckBoxMenuItem(tr(Messages.WAREHOUSE_SETTINGS_OPENONSTART),
                openOnStart());
        start.setToolTipText(tr(Messages.WAREHOUSE_SETTINGS_OPENONSTART_TIP));
        start.addActionListener(e -> setSetting(OPEN_ON_START, start.isSelected()));
        m.add(start);
        //global: which documents reduce the stock
        JMenu reduce = new JMenu(tr(Messages.WAREHOUSE_SETTINGS_REDUCE));
        reduce.setToolTipText(tr(Messages.WAREHOUSE_SETTINGS_REDUCE_TIP));
        ButtonGroup bg = new ButtonGroup();
        int current = Warehouse.saleDocumentType();
        for (int type : new int[]{mpv5.globals.Constants.TYPE_INVOICE, mpv5.globals.Constants.TYPE_ORDER, Warehouse.SALE_MANUAL}) {
            javax.swing.JRadioButtonMenuItem r = new javax.swing.JRadioButtonMenuItem(tr(type == mpv5.globals.Constants.TYPE_ORDER
                    ? Messages.WAREHOUSE_SETTINGS_REDUCE_ORDERS : type == Warehouse.SALE_MANUAL
                    ? Messages.WAREHOUSE_SETTINGS_REDUCE_MANUAL : Messages.WAREHOUSE_SETTINGS_REDUCE_INVOICES), type == current);
            r.setToolTipText(tr(type == mpv5.globals.Constants.TYPE_ORDER ? Messages.WAREHOUSE_SETTINGS_REDUCE_ORDERS_TIP
                    : type == Warehouse.SALE_MANUAL ? Messages.WAREHOUSE_SETTINGS_REDUCE_MANUAL_TIP : Messages.WAREHOUSE_SETTINGS_REDUCE_INVOICES_TIP));
            r.addActionListener(e -> {
                Warehouse.setSaleDocumentType(type);
                notify(tr(Messages.WAREHOUSE_SETTINGS_REDUCE_DONE, r.getText()));
            });
            bg.add(r);
            reduce.add(r);
        }
        m.add(reduce);
        return m;
    }

    private void addLocation() {
        String name = JOptionPane.showInputDialog(this, tr(Messages.WAREHOUSE_ASK_LOCATIONNAME), tr(Messages.WAREHOUSE_BTN_ADDLOCATION),
                JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        try {
            Warehouse.addLocation(Warehouse.connection(), name);
            reload();
        } catch (Exception e) {
            error(e.getMessage());
        }
    }

    private void renameLocation(Location loc) {
        Object name = JOptionPane.showInputDialog(this, tr(Messages.WAREHOUSE_ASK_LOCATIONNAME), tr(Messages.WAREHOUSE_BTN_RENAMELOCATION),
                JOptionPane.PLAIN_MESSAGE, null, null, loc.name);
        if (name == null || name.toString().trim().isEmpty()) {
            return;
        }
        try {
            Warehouse.renameLocation(Warehouse.connection(), loc.id, name.toString());
            reload();
        } catch (Exception e) {
            error(e.getMessage());
        }
    }

    private void deleteLocation(Location loc) {
        if (JOptionPane.showConfirmDialog(this, tr(Messages.WAREHOUSE_ASK_DELETELOCATION, loc.name), tr(Messages.WAREHOUSE_BTN_DELETELOCATION),
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            if (!Warehouse.deleteLocation(Warehouse.connection(), loc.id)) {
                popup(tr(loc.main ? Messages.WAREHOUSE_ERR_MAINLOCATION : Messages.WAREHOUSE_ERR_LOCATIONUSED, loc.name));
            }
            reload();
        } catch (Exception e) {
            error(e.getMessage());
        }
    }

    private void openStockManager() {
        Stockmanager sm = Stockmanager.instanceOf();
        mpv5.YabsViewProxy.instance().getIdentifierView().addOrShowTab(sm, Messages.STOCK_MANAGER.toString());
        sm.start();
    }

    // ================================================================ data
    /**
     * Everything the view shows, read in the background
     */
    private static final class Data {

        List<Location> locations;
        List<Move> moves;
        List<Stock> stock;
        Summary summary;
        Exception error;
    }

    void reload() {
        if (loading || !Warehouse.available()) {
            return;
        }
        loading = true;
        background(() -> {
            Data d = new Data();
            try {
                Connection conn = Warehouse.connection();
                d.locations = Warehouse.locations(conn);
                d.moves = Warehouse.moves(conn, 0, MAX_MOVES);
                d.stock = Warehouse.stock(conn);
                d.summary = Warehouse.summary(conn, LocalDate.now());
            } catch (Exception e) {
                d.error = e;
            }
            return d;
        }, d -> {
            loading = false;
            if (d.error != null) {
                Log.Debug(this, d.error);
                error(d.error.getMessage());
                return;
            }
            fill(d);
        });
    }

    private void fill(Data d) {
        filling = true;
        try {
            locations = d.locations;
            fillLocations(from);
            fillLocations(to);
            Object f = locationFilter.getSelectedItem();
            locationFilter.removeAllItems();
            locationFilter.addItem(allLocations);
            for (Location l : locations) {
                locationFilter.addItem(l);
                if (f instanceof Location && ((Location) f).id == l.id) {
                    locationFilter.setSelectedItem(l);
                }
            }
            if (to.getItemCount() > 1 && to.getSelectedItem() == from.getSelectedItem()) {
                to.setSelectedIndex(from.getSelectedIndex() == 0 ? 1 : 0);
            }
        } finally {
            filling = false;
        }
        int selStock = selectedStock() == null ? 0 : selectedStock().productId;
        int selMove = selectedMove() == null ? 0 : selectedMove().id;
        moveModel.set(d.moves);
        stockModel.set(locations, d.stock);
        multiple(locations.size() > 1);

        Summary s = d.summary;
        subtitle.setText(tr(Messages.WAREHOUSE_SUBTITLE, s.locations, d.moves.size() >= MAX_MOVES ? MAX_MOVES + "+" : d.moves.size()));
        tileStock.set(s.productsInStock, tr(Messages.WAREHOUSE_TILE_STOCK_DETAIL, s.locations));
        tileLow.set(s.belowMinimum, tr(Messages.WAREHOUSE_TILE_LOW_DETAIL));
        tileUnbilled.set(s.unbilled, tr(Messages.WAREHOUSE_TILE_UNBILLED_DETAIL));
        tileToday.set(s.today, LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)));
        applyFilter();
        reselect(selStock, selMove);
        if (current != null) {
            showProduct();
        }
    }

    private void fillLocations(JComboBox<Location> box) {
        Object sel = box.getSelectedItem();
        box.removeAllItems();
        for (Location l : locations) {
            box.addItem(l);
            if (sel instanceof Location && ((Location) sel).id == l.id) {
                box.setSelectedItem(l);
            }
        }
    }

    // ================================================================ lists
    private void editModeChanged() {
        if (stockTable.isEditing() && !editMode.isSelected()) {
            stockTable.getCellEditor().stopCellEditing();
        }
        editBanner.setVisible(editMode.isSelected());
        stockTable.repaint();
        revalidate();
    }

    /**
     * Edit mode: a new stock at a location (booked as correction) or a new
     * minimum stock
     */
    private void editCell(StockRow r, int col, BigDecimal value) {
        try {
            Connection conn = Warehouse.connection();
            if (stockModel.isMinColumn(col)) {
                if (value.signum() < 0) {
                    return;
                }
                Warehouse.setThreshold(conn, r.productId, value);
                r.threshold = value;
            } else {
                int loc = stockModel.locationOf(col, r);
                BigDecimal before = Warehouse.nz(r.at.get(loc));
                int id = Warehouse.setStock(conn, r.productId, loc, value, User.getCurrentUser().__getIDS(),
                        tr(Messages.WAREHOUSE_EDIT_NOTE));
                if (id == 0) {
                    return;
                }
                r.total = r.total.add(value.subtract(before));
                if (value.signum() == 0) {
                    r.at.remove(loc);
                } else {
                    r.at.put(loc, value);
                }
            }
            stockChanged(r.productId, false);
            int i = stockModel.rows.indexOf(r);
            if (i >= 0) {
                stockModel.fireTableRowsUpdated(i, i);
            }
            reload();
        } catch (Exception e) {
            Log.Debug(this, e);
            error(e.getMessage());
        }
    }

    private void switchView() {
        boolean stock = viewStock.isSelected();
        editMode.setVisible(stock);
        if (!stock && editMode.isSelected()) {
            editMode.setSelected(false);
            editModeChanged();
        }
        lists.show(listPanel, stock ? "stock" : "moves");
        filterCards.show(filterPanel, stock ? "stock" : "moves");
        applyFilter();
        updateDetails();
    }

    private void showStock(ChipToggle filter) {
        viewStock.setSelected(true);
        filter.setSelected(true);
        locationFilter.setSelectedIndex(0);
        switchView();
    }

    private void showMoves(ChipToggle filter, String text) {
        viewMoves.setSelected(true);
        filter.setSelected(true);
        locationFilter.setSelectedIndex(0);
        search.setText(text);
        switchView();
    }

    private void applyFilter() {
        searchTyping.stop();
        final String[] words = search.getText().trim().toLowerCase(Locale.ROOT).split("\\s+");
        Object lf = locationFilter.getSelectedItem();
        final int loc = lf instanceof Location ? ((Location) lf).id : 0;
        if (viewStock.isSelected()) {
            stockSorter.setRowFilter(new RowFilter<StockModel, Integer>() {
                @Override
                public boolean include(Entry<? extends StockModel, ? extends Integer> e) {
                    StockRow r = stockModel.rows.get(e.getIdentifier());
                    if (stockLow.isSelected() && !r.low()) {
                        return false;
                    }
                    if (loc > 0 && !r.at.containsKey(loc)) {
                        return false;
                    }
                    return matches(words, r.number, r.name, r.measure);
                }
            });
            count.setText(tr(Messages.WAREHOUSE_COUNT_STOCK, stockTable.getRowCount()));
        } else {
            moveSorter.setRowFilter(new RowFilter<MoveModel, Integer>() {
                @Override
                public boolean include(Entry<? extends MoveModel, ? extends Integer> e) {
                    Move m = moveModel.rows.get(e.getIdentifier());
                    if ((movesIn.isSelected() && !Warehouse.IN.equals(m.kind))
                            || (movesOut.isSelected() && !Warehouse.OUT.equals(m.kind))
                            || (movesTransfer.isSelected() && !Warehouse.TRANSFER.equals(m.kind))
                            || (movesCorrection.isSelected() && !Warehouse.CORRECTION.equals(m.kind))
                            || (movesUnbilled.isSelected() && !(Warehouse.OUT.equals(m.kind) && m.itemId > 0 && !m.billed))) {
                        return false;
                    }
                    if (loc > 0 && m.locationId != loc) {
                        return false;
                    }
                    return matches(words, m.productNumber, m.productName, m.locationName, m.userName, m.itemNumber, m.note, m.date);
                }
            });
            count.setText(tr(Messages.WAREHOUSE_COUNT_MOVES, moveTable.getRowCount()));
        }
    }

    private static boolean matches(String[] words, String... values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            sb.append(v == null ? "" : v.toLowerCase(Locale.ROOT)).append('\u0001');
        }
        String all = sb.toString();
        for (String w : words) {
            if (!w.isEmpty() && !all.contains(w)) {
                return false;
            }
        }
        return true;
    }

    private MouseAdapter popup(boolean stock) {
        return new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                maybe(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybe(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && e.getButton() == MouseEvent.BUTTON1) {
                    defaultAction((JTable) e.getSource());
                }
            }

            private void maybe(MouseEvent e) {
                if (!e.isPopupTrigger()) {
                    return;
                }
                JTable t = (JTable) e.getSource();
                int row = t.rowAtPoint(e.getPoint());
                if (row < 0) {
                    return;
                }
                if (!t.isRowSelected(row)) {
                    t.setRowSelectionInterval(row, row);
                }
                if (t.getSelectedRowCount() > 1) {
                    multiMenu(stock).show(t, e.getX(), e.getY());
                    return;
                }
                int col = t.columnAtPoint(e.getPoint());
                JPopupMenu m = stock ? stockMenu(stockModel.rows.get(t.convertRowIndexToModel(row)), t.convertColumnIndexToModel(col))
                        : moveMenu(moveModel.rows.get(t.convertRowIndexToModel(row)));
                m.show(t, e.getX(), e.getY());
            }
        };
    }

    /**
     * Double click or Enter: stock: open the product; movement: open the
     * document (or the product)
     */
    private void defaultAction(JTable t) {
        int row = t.getSelectedRow();
        if (row < 0) {
            return;
        }
        if (editMode != null && editMode.isSelected() && t == stockTable) {
            return;
        }
        if (t == stockTable) {
            StockRow r = stockModel.rows.get(t.convertRowIndexToModel(row));
            open(Context.getProduct(), r.productId);
        } else {
            Move m = moveModel.rows.get(t.convertRowIndexToModel(row));
            open(m.itemId > 0 ? Context.getInvoice() : Context.getProduct(), m.itemId > 0 ? m.itemId : m.productId);
        }
    }

    private JPopupMenu stockMenu(StockRow r, int col) {
        int loc = stockModel.locationOf(col, r);
        JPopupMenu m = new JPopupMenu();
        item(m, tr(Messages.WAREHOUSE_KIND_OUT) + "…", () -> prefill(OUT, r.number, loc));
        item(m, tr(Messages.WAREHOUSE_KIND_IN) + "…", () -> prefill(IN, r.number, loc));
        if (locations.size() > 1) {
            item(m, tr(Messages.WAREHOUSE_KIND_TRANSFER) + "…", () -> prefill(TRANSFER, r.number, loc));
        }
        m.addSeparator();
        item(m, tr(Messages.WAREHOUSE_MENU_MOVES), () -> showMoves(movesAll, r.number));
        item(m, tr(Messages.WAREHOUSE_MENU_OPENPRODUCT), () -> open(Context.getProduct(), r.productId));
        m.add(mpv5.ui.modern.NewDocumentMenu.subMenu(() -> product(r.productId)));
        return m;
    }

    private JPopupMenu moveMenu(Move mv) {
        JPopupMenu m = new JPopupMenu();
        item(m, tr(Messages.WAREHOUSE_MENU_OPENPRODUCT), () -> open(Context.getProduct(), mv.productId));
        m.add(mpv5.ui.modern.NewDocumentMenu.subMenu(() -> product(mv.productId)));
        JMenuItem doc = item(m, tr(Messages.WAREHOUSE_MENU_OPENDOCUMENT, mv.itemNumber), () -> open(Context.getInvoice(), mv.itemId));
        doc.setEnabled(mv.itemId > 0);
        m.addSeparator();
        int kind = Warehouse.IN.equals(mv.kind) ? IN : Warehouse.TRANSFER.equals(mv.kind) ? TRANSFER : OUT;
        item(m, tr(Messages.WAREHOUSE_MENU_AGAIN), () -> {
            prefill(kind, mv.productNumber, kind == TRANSFER && mv.quantity.signum() > 0 ? 0 : mv.locationId);
            if (kind != TRANSFER) {
                orderSuggest.setText(mv.itemNumber);
                showOrder();
            }
        });
        item(m, tr(Messages.WAREHOUSE_MENU_MOVES), () -> showMoves(movesAll, mv.productNumber));
        m.addSeparator();
        JMenuItem cancel = item(m, tr(Messages.WAREHOUSE_MENU_CANCEL), () -> cancel(mv));
        cancel.setEnabled(!mv.billed);
        if (mv.billed) {
            cancel.setToolTipText(tr(Messages.WAREHOUSE_MENU_CANCEL_BILLED));
        }
        return m;
    }

    /**
     * @return the products of the selected rows (stock or movements), each
     * once, in the order of the list
     */
    private List<Integer> selectedProductIds() {
        java.util.LinkedHashSet<Integer> ids = new java.util.LinkedHashSet<Integer>();
        if (viewStock.isSelected()) {
            for (int v : stockTable.getSelectedRows()) {
                ids.add(stockModel.rows.get(stockTable.convertRowIndexToModel(v)).productId);
            }
        } else {
            for (int v : moveTable.getSelectedRows()) {
                ids.add(moveModel.rows.get(moveTable.convertRowIndexToModel(v)).productId);
            }
        }
        return new ArrayList<Integer>(ids);
    }

    /**
     * @return the selected products (for "Create ▾")
     */
    private List<DatabaseObject> selectedProducts() {
        List<DatabaseObject> list = new ArrayList<DatabaseObject>();
        for (int id : selectedProductIds()) {
            list.addAll(product(id));
        }
        return list;
    }

    /**
     * Several rows selected: the actions for all of them
     */
    private JPopupMenu multiMenu(boolean stock) {
        JPopupMenu m = new JPopupMenu();
        item(m, tr(Messages.WAREHOUSE_MULTI_BOOK), this::bookSelected).setToolTipText(tr(Messages.WAREHOUSE_MULTI_BOOK_TIP));
        m.add(mpv5.ui.modern.NewDocumentMenu.subMenu(this::selectedProducts));
        return m;
    }

    /**
     * Books the selected products out in one step
     */
    private void bookSelected() {
        List<Integer> ids = selectedProductIds();
        mpv5.ui.dialogs.WarehouseMaterialDialog.open(this, null, ids);
    }

    /**
     * @return the product as a list (for "Create ▾"), empty if it is gone
     */
    private List<DatabaseObject> product(int id) {
        try {
            return Collections.singletonList(DatabaseObject.getObject(Context.getProduct(), id));
        } catch (Exception e) {
            Log.Debug(this, e);
            return Collections.emptyList();
        }
    }

    private JMenuItem item(JPopupMenu m, String text, Runnable r) {
        JMenuItem i = new JMenuItem(text);
        i.addActionListener(e -> r.run());
        m.add(i);
        return i;
    }

    private void open(Context ctx, int id) {
        if (id <= 0) {
            return;
        }
        try {
            mpv5.YabsViewProxy.instance().addTab(DatabaseObject.getObject(ctx, id));
        } catch (Exception e) {
            Log.Debug(this, e);
            error(e.getMessage());
        }
    }

    // ================================================================ details
    private JComponent detailsPane() {
        detailsBody.setOpaque(false);
        detailsBody.setBorder(ModernTheme.padding(10, 12));
        details.setBackground(ModernTheme.blend(ModernTheme.cardBackground(), ModernTheme.background(), 0.5f));
        details.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        details.add(detailsBody, BorderLayout.CENTER);
        details.setVisible(false);
        return details;
    }

    private StockRow selectedStock() {
        int r = stockTable.getSelectedRow();
        return r < 0 ? null : stockModel.rows.get(stockTable.convertRowIndexToModel(r));
    }

    private Move selectedMove() {
        int r = moveTable.getSelectedRow();
        return r < 0 ? null : moveModel.rows.get(moveTable.convertRowIndexToModel(r));
    }

    /**
     * Selects the same product and movement again after the lists were read
     */
    private void reselect(int productId, int moveId) {
        for (int i = 0; productId > 0 && i < stockModel.rows.size(); i++) {
            if (stockModel.rows.get(i).productId == productId) {
                int v = stockTable.convertRowIndexToView(i);
                if (v >= 0) {
                    stockTable.setRowSelectionInterval(v, v);
                }
            }
        }
        for (int i = 0; moveId > 0 && i < moveModel.rows.size(); i++) {
            if (moveModel.rows.get(i).id == moveId) {
                int v = moveTable.convertRowIndexToView(i);
                if (v >= 0) {
                    moveTable.setRowSelectionInterval(v, v);
                }
            }
        }
        updateDetails();
    }

    private void updateDetails() {
        detailsBody.removeAll();
        detailRow = 0;
        detailsProduct = 0;
        boolean shown = false;
        int several = (viewStock.isSelected() ? stockTable : moveTable).getSelectedRowCount();
        if (several > 1) {
            multiDetails();
            shown = true;
        } else if (viewStock.isSelected()) {
            StockRow r = selectedStock();
            if (r != null) {
                stockDetails(r);
                shown = true;
            }
        } else {
            Move m = selectedMove();
            if (m != null) {
                moveDetails(m);
                shown = true;
            }
        }
        details.setVisible(shown);
        productInfoVisibility();
        details.revalidate();
        details.repaint();
    }

    private void stockDetails(StockRow r) {
        String ean = "";
        try {
            Product p = (Product) DatabaseObject.getObject(Context.getProduct(), r.productId);
            ean = p.__getEan() == null ? "" : p.__getEan();
        } catch (Exception e) {
            Log.Debug(this, e);
        }
        detailsProduct = r.productId;
        detailHeader(r.name, r.number + " · " + r.measure + (ean.isEmpty() ? "" : " · EAN " + ean));
        if (r.low()) {
            detailAdd(badge(tr(Messages.WAREHOUSE_FILTER_LOW), Applets.DANGER));
        }
        JPanel figures = new JPanel(new GridLayout(1, 0, ModernTheme.px(8), 0));
        figures.setOpaque(false);
        figures.add(figure(tr(Messages.WAREHOUSE_C_TOTAL), FormatNumber.formatDezimal(r.total) + " " + r.measure, r.low() ? Applets.DANGER : null));
        figures.add(figure(tr(Messages.WAREHOUSE_C_MIN), r.threshold.signum() == 0 ? "–" : FormatNumber.formatDezimal(r.threshold), null));
        //as wide as the pane (GridBag would drop it to its minimum size when the preferred width does not fit)
        figures.setPreferredSize(new java.awt.Dimension(ModernTheme.px(100), figures.getPreferredSize().height));
        detailAdd(figures);
        //the actions first: visible without scrolling
        //booking: the form above is filled already
        List<JComponent> actions = new ArrayList<JComponent>();
        actions.add(action(tr(Messages.WAREHOUSE_MENU_OPENPRODUCT), () -> open(Context.getProduct(), r.productId)));
        actions.add(action(tr(Messages.WAREHOUSE_MENU_MOVES), () -> showMoves(movesAll, r.number)));
        actions.add(mpv5.ui.modern.NewDocumentMenu.button(() -> product(r.productId)));
        detailActions(actions.toArray(new JComponent[0]));

        detailSection(tr(Messages.WAREHOUSE_T_STOCK));
        BigDecimal max = BigDecimal.ZERO;
        for (BigDecimal q : r.at.values()) {
            max = max.max(q.abs());
        }
        for (Location l : locations) {
            BigDecimal q = r.at.get(l.id);
            if (q != null) {
                detailAdd(bar(l.name, q, max, ModernTheme.accent()));
            }
        }
        if (r.at.isEmpty()) {
            detailAdd(muted(tr(Messages.WAREHOUSE_DETAILS_NOSTOCK)));
        }

        detailSection(tr(Messages.WAREHOUSE_DETAILS_RECENT));
        int n = 0;
        for (Move m : moveModel.rows) {
            if (m.productId == r.productId && n++ < 8) {
                detailAdd(moveLine(m));
            }
        }
        if (n == 0) {
            detailAdd(muted(tr(Messages.WAREHOUSE_DETAILS_NOMOVES)));
        } else if (n > 8) {
            detailAdd(link(tr(Messages.WAREHOUSE_DETAILS_ALLMOVES, n), () -> showMoves(movesAll, r.number)));
        }


    }

    private void multiDetails() {
        List<Integer> ids = selectedProductIds();
        detailHeader(tr(Messages.WAREHOUSE_MULTI_SELECTED, ids.size()), "");
        detailActions(action(tr(Messages.WAREHOUSE_MULTI_BOOK), this::bookSelected),
                mpv5.ui.modern.NewDocumentMenu.button(this::selectedProducts));
        detailSection(tr(Messages.WAREHOUSE_MAT_LIST));
        int n = 0;
        if (viewStock.isSelected()) {
            for (int v : stockTable.getSelectedRows()) {
                StockRow r = stockModel.rows.get(stockTable.convertRowIndexToModel(v));
                if (n++ < 15) {
                    detailAdd(muted(r.number + " " + r.name + " · " + FormatNumber.formatDezimal(r.total) + " " + r.measure));
                }
            }
        } else {
            java.util.Set<Integer> seen = new java.util.HashSet<Integer>();
            for (int v : moveTable.getSelectedRows()) {
                Move m = moveModel.rows.get(moveTable.convertRowIndexToModel(v));
                if (seen.add(m.productId) && n++ < 15) {
                    detailAdd(muted(m.productNumber + " " + m.productName));
                }
            }
        }
        if (n > 15) {
            detailAdd(muted("+ " + (n - 15)));
        }
        detailAdd(muted(tr(Messages.WAREHOUSE_MULTI_HINT)), ModernTheme.px(10));
    }

    private void moveDetails(Move m) {
        Color c = colorOf(m.kind);
        String q = (m.quantity.signum() > 0 ? "+" : "") + FormatNumber.formatDezimal(m.quantity);
        detailHeader(m.productName, m.productNumber);
        JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(8), 0));
        head.setOpaque(false);
        head.add(badge(kindText(m.kind), c));
        JLabel qty = new JLabel(q);
        qty.setFont(ModernTheme.font(6, Font.BOLD));
        qty.setForeground(m.quantity.signum() < 0 ? Applets.DANGER : GREEN);
        head.add(qty);
        detailAdd(head);
        int kind = Warehouse.IN.equals(m.kind) ? IN : Warehouse.TRANSFER.equals(m.kind) ? TRANSFER : OUT;
        List<JComponent> actions = new ArrayList<JComponent>();
        if (m.itemId > 0) {
            actions.add(action(tr(Messages.WAREHOUSE_MENU_OPENDOCUMENT, m.itemNumber), () -> open(Context.getInvoice(), m.itemId)));
        }
        actions.add(action(tr(Messages.WAREHOUSE_MENU_OPENPRODUCT), () -> open(Context.getProduct(), m.productId)));
        actions.add(mpv5.ui.modern.NewDocumentMenu.button(() -> product(m.productId)));
        actions.add(action(tr(Messages.WAREHOUSE_MENU_AGAIN), () -> {
            prefill(kind, m.productNumber, kind == TRANSFER && m.quantity.signum() > 0 ? 0 : m.locationId);
            if (kind != TRANSFER) {
                orderSuggest.setText(m.itemNumber);
                showOrder();
            }
        }));
        if (!m.billed) {
            JButton cancel = action(tr(Messages.WAREHOUSE_MENU_CANCEL), () -> cancel(m));
            cancel.setForeground(Applets.DANGER);
            actions.add(cancel);
        }
        detailActions(actions.toArray(new JComponent[0]));

        String date = m.date;
        try {
            date = LocalDate.parse(m.date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
        } catch (Exception ignore) {
            //as stored
        }
        detailSection(tr(Messages.WAREHOUSE_DETAILS_BOOKING));
        detailAdd(keyValue(tr(Messages.WAREHOUSE_C_DATE), date));
        detailAdd(keyValue(tr(Messages.WAREHOUSE_C_LOCATION), m.locationName));
        if (Warehouse.TRANSFER.equals(m.kind)) {
            Move other = partner(m);
            if (other != null) {
                detailAdd(keyValue(tr(m.quantity.signum() < 0 ? Messages.WAREHOUSE_F_TARGET : Messages.WAREHOUSE_F_FROM), other.locationName));
            }
        }
        detailAdd(keyValue(tr(Messages.WAREHOUSE_C_USER), m.userName));
        if (m.itemId > 0) {
            detailAdd(keyValue(tr(Messages.WAREHOUSE_C_ORDER), Item.getTypeString(m.itemType) + " " + m.itemNumber));
            detailAdd(keyValue(tr(Messages.WAREHOUSE_C_BILLED), m.billed ? tr(Messages.WAREHOUSE_DETAILS_BILLED) : tr(Messages.WAREHOUSE_OPEN)));
        }
        if (!m.note.isEmpty()) {
            detailAdd(keyValue(tr(Messages.WAREHOUSE_C_NOTE), m.note));
        }

        StockRow now = null;
        for (StockRow r : stockModel.rows) {
            if (r.productId == m.productId) {
                now = r;
            }
        }
        if (now != null) {
            detailSection(tr(Messages.WAREHOUSE_DETAILS_NOW));
            BigDecimal here = now.at.get(m.locationId);
            detailAdd(keyValue(m.locationName, here == null ? "–" : FormatNumber.formatDezimal(here)));
            detailAdd(keyValue(tr(Messages.WAREHOUSE_C_TOTAL), FormatNumber.formatDezimal(now.total) + " " + now.measure));
        }


    }

    /**
     * @return the other half of a transfer, null if not loaded
     */
    private Move partner(Move m) {
        for (Move o : moveModel.rows) {
            if (m.pairId > 0 && o.id == m.pairId) {
                return o;
            }
        }
        return null;
    }

    private void cancel(Move mv) {
        if (JOptionPane.showConfirmDialog(this, tr(Messages.WAREHOUSE_ASK_CANCEL, mv.productName), tr(Messages.WAREHOUSE_MENU_CANCEL),
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION) {
            undo(mv.id, false);
        }
    }

    private void detailHeader(String title, String sub) {
        JLabel close = new JLabel("✕");
        close.setForeground(ModernTheme.muted());
        close.setToolTipText(tr(Messages.WAREHOUSE_DETAILS_CLOSE));
        close.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        close.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                stockTable.clearSelection();
                moveTable.clearSelection();
            }
        });
        JLabel t = new JLabel("<html>" + esc(title) + "</html>");
        t.setFont(ModernTheme.font(3, Font.BOLD));
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(2)));
        p.setOpaque(false);
        p.add(t, BorderLayout.CENTER);
        p.add(close, BorderLayout.EAST);
        p.add(muted(sub), BorderLayout.SOUTH);
        detailAdd(p);
    }

    private void detailSection(String title) {
        JLabel l = new JLabel(title.toUpperCase(Locale.ROOT));
        l.setFont(ModernTheme.font(-2, Font.BOLD));
        l.setForeground(ModernTheme.muted());
        l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ModernTheme.border()),
                BorderFactory.createEmptyBorder(ModernTheme.px(8), 0, 0, 0)));
        detailAdd(l, ModernTheme.px(10));
    }

    private void detailActions(JComponent... buttons) {
        //two columns of buttons of the same size
        JPanel p = new JPanel(new GridLayout(0, 2, ModernTheme.px(6), ModernTheme.px(6)));
        p.setOpaque(false);
        for (JComponent b : buttons) {
            if (b instanceof JButton) {
                ((JButton) b).setHorizontalAlignment(SwingConstants.CENTER);
                //narrow margins: the labels fit in half the width of the pane
                ((JButton) b).setMargin(new Insets(ModernTheme.px(6), ModernTheme.px(4), ModernTheme.px(6), ModernTheme.px(4)));
            }
            p.add(b);
        }
        detailSection(tr(Messages.WAREHOUSE_DETAILS_ACTIONS));
        detailAdd(p);
    }

    private void detailAdd(JComponent c) {
        detailAdd(c, ModernTheme.px(6));
    }

    private void detailAdd(JComponent c, int top) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = detailRow++;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.anchor = GridBagConstraints.NORTHWEST;
        g.insets = new Insets(detailRow == 1 ? 0 : top, 0, 0, 0);
        detailsBody.add(c, g);
    }

    private JLabel muted(String text) {
        JLabel l = new JLabel("<html>" + esc(text) + "</html>");
        l.setForeground(ModernTheme.muted());
        return l;
    }

    private JComponent keyValue(String key, String value) {
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        p.setOpaque(false);
        JLabel k = new JLabel(key);
        k.setForeground(ModernTheme.muted());
        JLabel v = new JLabel("<html><div style='text-align:right'>" + esc(value) + "</div></html>");
        v.setHorizontalAlignment(SwingConstants.RIGHT);
        p.add(k, BorderLayout.WEST);
        p.add(v, BorderLayout.CENTER);
        return p;
    }

    private JComponent figure(String title, String value, Color color) {
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
        p.setBackground(ModernTheme.cardBackground());
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border()), ModernTheme.padding(6, 8)));
        JLabel t = new JLabel(title);
        t.setFont(ModernTheme.font(-1, Font.BOLD));
        t.setForeground(ModernTheme.muted());
        JLabel v = new JLabel(value);
        v.setFont(ModernTheme.font(3, Font.BOLD));
        if (color != null) {
            v.setForeground(color);
        }
        p.add(t, BorderLayout.NORTH);
        p.add(v, BorderLayout.CENTER);
        return p;
    }

    private static JComponent badge(String text, Color color) {
        JLabel l = new JLabel(text) {
            private static final long serialVersionUID = 1L;

            @Override
            protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(ModernTheme.blend(color, ModernTheme.cardBackground(), 0.85f));
                g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
                g2.dispose();
                super.paintComponent(g);
            }
        };
        l.setForeground(color);
        l.setFont(ModernTheme.font(-1, Font.BOLD));
        l.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(2), ModernTheme.px(8), ModernTheme.px(2), ModernTheme.px(8)));
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        p.setOpaque(false);
        p.add(l);
        return p;
    }

    /**
     * A location with its stock and a bar relative to the largest stock
     */
    private static JComponent bar(String name, BigDecimal q, BigDecimal max, Color color) {
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(3)));
        p.setOpaque(false);
        JLabel n = new JLabel(name);
        JLabel v = new JLabel(FormatNumber.formatDezimal(q));
        v.setFont(v.getFont().deriveFont(Font.BOLD));
        if (q.signum() < 0) {
            v.setForeground(Applets.DANGER);
        }
        final float ratio = max.signum() == 0 ? 0f : Math.min(1f, q.abs().floatValue() / max.floatValue());
        JComponent track = new JComponent() {
            private static final long serialVersionUID = 1L;

            @Override
            protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                int h = getHeight();
                g2.setColor(ModernTheme.blend(ModernTheme.border(), ModernTheme.cardBackground(), 0.4f));
                g2.fillRoundRect(0, 0, getWidth(), h, h, h);
                g2.setColor(q.signum() < 0 ? Applets.DANGER : color);
                g2.fillRoundRect(0, 0, Math.max(h, Math.round(getWidth() * ratio)), h, h, h);
                g2.dispose();
            }
        };
        track.setPreferredSize(new java.awt.Dimension(10, ModernTheme.px(6)));
        p.add(n, BorderLayout.CENTER);
        p.add(v, BorderLayout.EAST);
        p.add(track, BorderLayout.SOUTH);
        return p;
    }

    private JComponent moveLine(Move m) {
        String date = m.date;
        try {
            date = LocalDate.parse(m.date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT));
        } catch (Exception ignore) {
            //as stored
        }
        Color c = colorOf(m.kind);
        JLabel l = new JLabel("<html><font color='" + hex(c) + "'>●</font> " + esc(date) + " &nbsp;<b>"
                + (m.quantity.signum() > 0 ? "+" : "") + esc(FormatNumber.formatDezimal(m.quantity)) + "</b> "
                + esc(m.locationName) + (m.itemNumber.isEmpty() ? "" : " · " + esc(m.itemNumber)) + "</html>");
        l.setToolTipText(kindText(m.kind) + (m.note.isEmpty() ? "" : ": " + m.note) + " (" + m.userName + ")");
        return l;
    }

    private JButton action(String text, Runnable r) {
        JButton b = ModernTheme.actionButton(new JButton(text), null);
        b.setToolTipText(text);
        b.addActionListener(e -> r.run());
        return b;
    }

    private JComponent link(String text, Runnable r) {
        JLabel l = new JLabel("<html><u>" + esc(text) + "</u></html>");
        l.setForeground(ModernTheme.accent());
        l.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        l.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                r.run();
            }
        });
        return l;
    }

    // ================================================================ export
    private void registerExportShortcuts() {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PREVIEW, "warehouse.preview"); //NOI18N
        getActionMap().put("warehouse.preview", new AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportReport(true, false);
            }
        });
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PRINT, "warehouse.print"); //NOI18N
        getActionMap().put("warehouse.print", new AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportReport(false, false);
            }
        });
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PDF, "warehouse.pdf"); //NOI18N
        getActionMap().put("warehouse.pdf", new AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportReport(false, true);
            }
        });
    }

    private void exportReport(boolean preview, boolean savePdf) {
        if (viewStock.isSelected()) {
            exportStockReport(preview, savePdf);
        } else {
            exportMovesReport(preview, savePdf);
        }
    }

    private void exportStockReport(boolean preview, boolean savePdf) {
        int[] sel = stockTable.getSelectedRows();
        int[] viewRows = sel.length > 0 ? sel : allRows(stockTable);
        if (viewRows.length == 0) {
            return;
        }
        mpv5.db.objects.Template tpl = mpv5.utils.export.JournalTemplateExport.resolveTemplate(mpv5.globals.Constants.TYPE_WAREHOUSE_STOCK);
        if (tpl == null) {
            return;
        }
        List<Object[]> rows = new ArrayList<Object[]>();
        BigDecimal totalQty = BigDecimal.ZERO;
        int lowCount = 0;
        for (int vr : viewRows) {
            int mr = stockTable.convertRowIndexToModel(vr);
            StockRow r = stockModel.rows.get(mr);
            BigDecimal qty = r.total == null ? BigDecimal.ZERO : r.total;
            BigDecimal min = r.threshold == null ? BigDecimal.ZERO : r.threshold;
            BigDecimal diff = min.signum() > 0 ? qty.subtract(min) : null;
            boolean isLow = min.signum() > 0 && qty.compareTo(min) < 0;
            if (isLow) {
                lowCount++;
            }
            totalQty = totalQty.add(qty);
            // 7 columns matching demo-28.odt: Nr., Artikel, Einheit, Bestand, Mindestbestand, Differenz, Status
            rows.add(new Object[]{
                mpv5.utils.export.JournalTemplateExport.safe(r.number),
                mpv5.utils.export.JournalTemplateExport.safe(r.name),
                mpv5.utils.export.JournalTemplateExport.safe(r.measure),
                mpv5.utils.export.JournalTemplateExport.dec(qty),
                min.signum() == 0 ? "" : mpv5.utils.export.JournalTemplateExport.dec(min),
                diff == null ? "" : mpv5.utils.export.JournalTemplateExport.dec(diff),
                isLow ? "Unter Minimum" : "OK"
            });
        }
        Map<String, Object> fields = new java.util.TreeMap<String, Object>();
        Object locItem = locationFilter.getSelectedItem();
        fields.put("report.filter", locItem == null ? Messages.ALL.toString() : String.valueOf(locItem)); //NOI18N
        fields.put("report.count", String.valueOf(rows.size())); //NOI18N
        fields.put("report.totalqty", mpv5.utils.export.JournalTemplateExport.dec(totalQty)); //NOI18N
        fields.put("report.lowcount", String.valueOf(lowCount)); //NOI18N
        String title = Messages.TYPE_WAREHOUSE_STOCK.toString();
        mpv5.utils.export.JournalTemplateExport.populateReport(tpl, title, fields, rows);
        dispatchReport(tpl, title, preview, savePdf);
    }

    private void exportMovesReport(boolean preview, boolean savePdf) {
        int[] sel = moveTable.getSelectedRows();
        int[] viewRows = sel.length > 0 ? sel : allRows(moveTable);
        if (viewRows.length == 0) {
            return;
        }
        mpv5.db.objects.Template tpl = mpv5.utils.export.JournalTemplateExport.resolveTemplate(mpv5.globals.Constants.TYPE_WAREHOUSE_MOVES);
        if (tpl == null) {
            return;
        }
        List<Object[]> rows = new ArrayList<Object[]>();
        BigDecimal totalQty = BigDecimal.ZERO;
        String minDate = null;
        String maxDate = null;
        DateTimeFormatter fmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT);
        for (int vr : viewRows) {
            int mr = moveTable.convertRowIndexToModel(vr);
            Move m = moveModel.rows.get(mr);
            BigDecimal qty = m.quantity == null ? BigDecimal.ZERO : m.quantity;
            totalQty = totalQty.add(qty);
            String dateStr = m.date == null ? "" : m.date;
            if (!dateStr.isEmpty()) {
                if (minDate == null || dateStr.compareTo(minDate) < 0) {
                    minDate = dateStr;
                }
                if (maxDate == null || dateStr.compareTo(maxDate) > 0) {
                    maxDate = dateStr;
                }
                try {
                    dateStr = LocalDate.parse(dateStr).format(fmt);
                } catch (Exception ignored) {
                }
            }
            // 9 columns matching demo-29.odt: Datum, Art, Nr., Artikel, Lagerort, Menge, Benutzer, Beleg, Notiz
            rows.add(new Object[]{
                dateStr,
                kindText(m.kind),
                mpv5.utils.export.JournalTemplateExport.safe(m.productNumber),
                mpv5.utils.export.JournalTemplateExport.safe(m.productName),
                mpv5.utils.export.JournalTemplateExport.safe(m.locationName),
                mpv5.utils.export.JournalTemplateExport.dec(qty),
                mpv5.utils.export.JournalTemplateExport.safe(m.userName),
                mpv5.utils.export.JournalTemplateExport.safe(m.itemNumber),
                mpv5.utils.export.JournalTemplateExport.safe(m.note)
            });
        }
        Map<String, Object> fields = new java.util.TreeMap<String, Object>();
        Object locItem = locationFilter.getSelectedItem();
        fields.put("report.filter", locItem == null ? Messages.ALL.toString() : String.valueOf(locItem)); //NOI18N
        fields.put("report.datefrom", formatIsoShort(minDate, fmt)); //NOI18N
        fields.put("report.dateto", formatIsoShort(maxDate, fmt)); //NOI18N
        fields.put("report.count", String.valueOf(rows.size())); //NOI18N
        fields.put("report.totalqty", mpv5.utils.export.JournalTemplateExport.dec(totalQty)); //NOI18N
        String title = Messages.TYPE_WAREHOUSE_MOVES.toString();
        mpv5.utils.export.JournalTemplateExport.populateReport(tpl, title, fields, rows);
        dispatchReport(tpl, title, preview, savePdf);
    }

    private static int[] allRows(JTable t) {
        int[] r = new int[t.getRowCount()];
        for (int i = 0; i < r.length; i++) {
            r[i] = i;
        }
        return r;
    }

    private static String formatIsoShort(String iso, DateTimeFormatter fmt) {
        if (iso == null || iso.isEmpty()) {
            return "";
        }
        try {
            return LocalDate.parse(iso).format(fmt);
        } catch (Exception ignored) {
            return iso;
        }
    }

    private static void dispatchReport(mpv5.db.objects.Template tpl, String title, boolean preview, boolean savePdf) {
        if (preview) {
            mpv5.utils.export.JournalTemplateExport.preview(tpl);
        } else if (savePdf) {
            mpv5.utils.export.JournalTemplateExport.exportFile(tpl, true, title);
        } else {
            mpv5.utils.export.JournalTemplateExport.print(tpl, title);
        }
    }

    private void exportCsv() {
        JTable t = viewStock.isSelected() ? stockTable : moveTable;
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File((viewStock.isSelected() ? "lager-bestand-" : "lager-buchungen-") + LocalDate.now() + ".csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = fc.getSelectedFile();
        try (Writer w = new OutputStreamWriter(Files.newOutputStream(f.toPath()), StandardCharsets.UTF_8)) {
            w.write('﻿'); //Excel reads UTF-8 with it
            TableModel m = t.getModel();
            List<String> cells = new ArrayList<String>();
            for (int c = 0; c < m.getColumnCount(); c++) {
                cells.add(m.getColumnName(c));
            }
            w.write(csvLine(cells));
            for (int r = 0; r < t.getRowCount(); r++) {
                int mr = t.convertRowIndexToModel(r);
                cells.clear();
                for (int c = 0; c < m.getColumnCount(); c++) {
                    Object v = m.getValueAt(mr, c);
                    cells.add(v == null ? "" : v instanceof BigDecimal ? FormatNumber.formatDezimal((BigDecimal) v)
                            : v instanceof Kind ? ((Kind) v).text : String.valueOf(v));
                }
                w.write(csvLine(cells));
            }
            notify(tr(Messages.WAREHOUSE_EXPORTED, t.getRowCount(), f.getName()));
            mpv5.utils.files.FileDirectoryHandler.open(f);
        } catch (Exception e) {
            Log.Debug(this, e);
            error(e.getMessage());
        }
    }

    private static String csvLine(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(';');
            }
            String v = cells.get(i);
            if (v.contains(";") || v.contains("\"") || v.contains("\n")) {
                v = "\"" + v.replace("\"", "\"\"") + "\"";
            }
            sb.append(v);
        }
        return sb.append("\r\n").toString();
    }

    // ================================================================ models
    /**
     * A product with its stock at each location
     */
    private static final class StockRow {

        int productId;
        String number = "";
        String name = "";
        String measure = "";
        final Map<Integer, BigDecimal> at = new LinkedHashMap<Integer, BigDecimal>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal threshold = BigDecimal.ZERO;

        boolean low() {
            return threshold.signum() > 0 && total.compareTo(threshold) <= 0;
        }
    }

    /**
     * Product no., product, unit, one column per location (with more than
     * one), total, minimum
     */
    private final class StockModel extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        final List<StockRow> rows = new ArrayList<StockRow>();
        private List<Location> locs = new ArrayList<Location>();
        private int main;

        void set(List<Location> locations, List<Stock> stock) {
            //one location: no column for it, the total says it all
            List<Location> shown = locations.size() > 1 ? locations : Collections.<Location>emptyList();
            boolean structure = !sameLocations(shown);
            locs = new ArrayList<Location>(shown);
            main = locations.isEmpty() ? 0 : locations.get(0).id;
            Map<Integer, StockRow> map = new LinkedHashMap<Integer, StockRow>();
            for (Stock s : stock) {
                StockRow r = row(map, s);
                if (s.quantity.signum() != 0) {
                    r.at.put(s.locationId, s.quantity);
                }
            }
            rows.clear();
            rows.addAll(map.values());
            rows.sort((a, b) -> a.number.compareToIgnoreCase(b.number));
            if (structure) {
                fireTableStructureChanged();
                widths();
            } else {
                fireTableDataChanged();
            }
        }

        private boolean sameLocations(List<Location> other) {
            if (other.size() != locs.size()) {
                return false;
            }
            for (int i = 0; i < other.size(); i++) {
                if (other.get(i).id != locs.get(i).id || !other.get(i).name.equals(locs.get(i).name)) {
                    return false;
                }
            }
            return true;
        }

        private StockRow row(Map<Integer, StockRow> map, Stock s) {
            StockRow r = map.get(s.productId);
            if (r == null) {
                r = new StockRow();
                r.productId = s.productId;
                r.number = s.productNumber;
                r.name = s.productName;
                r.measure = s.measure;
                r.total = s.total;
                r.threshold = s.threshold;
                map.put(s.productId, r);
            }
            return r;
        }

        private void widths() {
            if (stockTable.getColumnModel().getColumnCount() < 3) {
                return;
            }
            stockTable.getColumnModel().getColumn(0).setPreferredWidth(ModernTheme.px(90));
            stockTable.getColumnModel().getColumn(1).setPreferredWidth(ModernTheme.px(220));
            stockTable.getColumnModel().getColumn(1).setMinWidth(ModernTheme.px(140));
            stockTable.getColumnModel().getColumn(2).setPreferredWidth(ModernTheme.px(50));
            stockTable.getColumnModel().getColumn(0).setMinWidth(ModernTheme.px(75));
            for (int i = 3; i < stockTable.getColumnModel().getColumnCount(); i++) {
                stockTable.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(95));
                stockTable.getColumnModel().getColumn(i).setMinWidth(ModernTheme.px(80));
            }
        }

        /**
         * @return the location of a column, else the first location with
         * stock, else the main location
         */
        int locationOf(int col, StockRow r) {
            int i = col - 3;
            if (i >= 0 && i < locs.size()) {
                return locs.get(i).id;
            }
            for (Map.Entry<Integer, BigDecimal> e : r.at.entrySet()) {
                if (e.getValue().signum() > 0) {
                    return e.getKey();
                }
            }
            return main;
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 3 + locs.size() + 2;
        }

        @Override
        public String getColumnName(int c) {
            if (c < 3) {
                return tr(c == 0 ? Messages.WAREHOUSE_C_NUMBER : c == 1 ? Messages.WAREHOUSE_C_PRODUCT : Messages.WAREHOUSE_C_UNIT);
            }
            int i = c - 3;
            if (i < locs.size()) {
                return locs.get(i).name;
            }
            return tr(c == getColumnCount() - 2 ? Messages.WAREHOUSE_C_TOTAL : Messages.WAREHOUSE_C_MIN);
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c < 3 ? String.class : BigDecimal.class;
        }

        @Override
        public Object getValueAt(int row, int c) {
            StockRow r = rows.get(row);
            switch (c) {
                case 0:
                    return r.number;
                case 1:
                    return r.name;
                case 2:
                    return r.measure;
                default:
            }
            int i = c - 3;
            if (i < locs.size()) {
                return r.at.get(locs.get(i).id);
            }
            if (c == getColumnCount() - 2) {
                return r.total;
            }
            return r.threshold.signum() == 0 ? null : r.threshold;
        }

        boolean isTotalColumn(int c) {
            return c == getColumnCount() - 2;
        }

        boolean isMinColumn(int c) {
            return c == getColumnCount() - 1;
        }

        /**
         * Edit mode: the stock per location (the total with one location) and
         * the minimum stock
         */
        @Override
        public boolean isCellEditable(int row, int c) {
            if (!editMode.isSelected() || c < 3) {
                return false;
            }
            return c - 3 < locs.size() || isMinColumn(c) || (isTotalColumn(c) && locs.isEmpty());
        }

        @Override
        public void setValueAt(Object value, int row, int c) {
            if (value instanceof BigDecimal && row < rows.size()) {
                editCell(rows.get(row), c, (BigDecimal) value);
            }
        }
    }

    /**
     * Edits a number of the stock list: 1,5 or 1.5, empty is 0
     */
    private final class NumberEditor extends javax.swing.DefaultCellEditor {

        private static final long serialVersionUID = 1L;
        private BigDecimal value;

        NumberEditor() {
            super(new JTextField());
            ((JTextField) getComponent()).setHorizontalAlignment(SwingConstants.RIGHT);
            setClickCountToStart(2);
        }

        @Override
        public Component getTableCellEditorComponent(JTable t, Object v, boolean sel, int row, int col) {
            JTextField f = (JTextField) super.getTableCellEditorComponent(t, v, sel, row, col);
            f.setText(v instanceof BigDecimal ? FormatNumber.formatDezimal((BigDecimal) v) : "");
            f.setBorder(BorderFactory.createLineBorder(ModernTheme.accent()));
            f.selectAll();
            return f;
        }

        @Override
        public boolean stopCellEditing() {
            JTextField f = (JTextField) getComponent();
            String text = f.getText().trim();
            value = text.isEmpty() ? BigDecimal.ZERO : mpv5.ui.dialogs.WarehouseMaterialDialog.parse(text);
            if (value == null) {
                f.setBorder(BorderFactory.createLineBorder(Applets.DANGER));
                return false;
            }
            return super.stopCellEditing();
        }

        @Override
        public Object getCellEditorValue() {
            return value;
        }
    }

    /**
     * The kind of a movement as shown (colored)
     */
    private static final class Kind implements Comparable<Kind> {

        final String text;
        final Color color;

        Kind(String text, Color color) {
            this.text = text;
            this.color = color;
        }

        @Override
        public int compareTo(Kind o) {
            return text.compareTo(o.text);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    private final class MoveModel extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        final List<Move> rows = new ArrayList<Move>();
        private final Messages[] cols = {Messages.WAREHOUSE_C_DATE, Messages.WAREHOUSE_C_KIND, Messages.WAREHOUSE_C_NUMBER,
            Messages.WAREHOUSE_C_PRODUCT, Messages.WAREHOUSE_C_LOCATION, Messages.WAREHOUSE_C_QUANTITY, Messages.WAREHOUSE_C_USER,
            Messages.WAREHOUSE_C_ORDER, Messages.WAREHOUSE_C_NOTE, Messages.WAREHOUSE_C_BILLED};

        void set(List<Move> moves) {
            rows.clear();
            rows.addAll(moves);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int c) {
            return tr(cols[c]);
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c == 0 ? LocalDate.class : c == 5 ? BigDecimal.class : c == 1 ? Kind.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int c) {
            Move m = rows.get(row);
            switch (c) {
                case 0:
                    try {
                        return LocalDate.parse(m.date);
                    } catch (Exception e) {
                        return null;
                    }
                case 1:
                    return new Kind(kindText(m.kind), colorOf(m.kind));
                case 2:
                    return m.productNumber;
                case 3:
                    return m.productName;
                case 4:
                    return m.locationName;
                case 5:
                    return m.quantity;
                case 6:
                    return m.userName;
                case 7:
                    return m.itemNumber;
                case 8:
                    return m.note;
                default:
                    return m.billed ? "✓" : Warehouse.OUT.equals(m.kind) && m.itemId > 0 ? tr(Messages.WAREHOUSE_OPEN) : "";
            }
        }
    }

    static Color colorOf(String kind) {
        if (Warehouse.IN.equals(kind)) {
            return GREEN;
        }
        if (Warehouse.OUT.equals(kind)) {
            return Applets.DANGER;
        }
        if (Warehouse.CORRECTION.equals(kind)) {
            return AMBER;
        }
        return ModernTheme.accent();
    }

    /**
     * Numbers right aligned (negative red, empty as a dash), the kind of a
     * movement colored, low stock rows tinted
     */
    private final class Cells extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;
        private final DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean sel, boolean focus, int row, int col) {
            Object shown = value;
            if (value instanceof BigDecimal) {
                shown = FormatNumber.formatDezimal((BigDecimal) value);
            } else if (value instanceof LocalDate) {
                shown = ((LocalDate) value).format(dates);
            } else if (value instanceof Kind) {
                shown = "● " + ((Kind) value).text;
            }
            super.getTableCellRendererComponent(t, shown, sel, focus, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(8), 0, ModernTheme.px(8)));
            int mc = t.convertColumnIndexToModel(col);
            boolean number = t.getModel().getColumnClass(mc) == BigDecimal.class;
            setHorizontalAlignment(number ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setFont(t.getFont());
            if (number && value == null) {
                setText("–");
            }
            if (sel) {
                return this;
            }
            Color fg = t.getForeground();
            Color bg = row % 2 == 1 && javax.swing.UIManager.getColor("Table.alternateRowColor") != null
                    ? javax.swing.UIManager.getColor("Table.alternateRowColor") : t.getBackground();
            if (value == null && number) {
                fg = ModernTheme.muted();
            } else if (value instanceof Kind) {
                fg = ((Kind) value).color;
            } else if (value instanceof BigDecimal && ((BigDecimal) value).signum() < 0) {
                fg = Applets.DANGER;
            } else if (t == moveTable && value instanceof BigDecimal) {
                fg = GREEN;
            }
            if (t == stockTable) {
                StockRow r = stockModel.rows.get(t.convertRowIndexToModel(row));
                if (r.low()) {
                    bg = ModernTheme.blend(Applets.DANGER, ModernTheme.cardBackground(), ModernTheme.isDark() ? 0.72f : 0.86f);
                }
                if (stockModel.isTotalColumn(mc)) {
                    setFont(t.getFont().deriveFont(Font.BOLD));
                }
                if (stockModel.isCellEditable(t.convertRowIndexToModel(row), mc)) {
                    bg = ModernTheme.blend(ModernTheme.accent(), bg, ModernTheme.isDark() ? 0.8f : 0.88f);
                }
            }
            setForeground(fg);
            setBackground(bg);
            return this;
        }
    }

    private static final class WidthPanel extends JPanel implements javax.swing.Scrollable {

        private static final long serialVersionUID = 1L;

        WidthPanel() {
            super(new BorderLayout());
        }

        @Override
        public java.awt.Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle r, int o, int d) {
            return ModernTheme.px(16);
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle r, int o, int d) {
            return r.height;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /**
     * Fills the width when the columns fit, else keeps their widths and
     * scrolls sideways (instead of squeezing the product name to nothing)
     */
    private static final class FitTable extends JTable {

        private static final long serialVersionUID = 1L;

        FitTable(TableModel m) {
            super(m);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return getParent() == null || getPreferredSize().width <= getParent().getWidth();
        }
    }

    // ================================================================ YaBS
    /**
     * User settings (scan mode, open on start)
     */
    static final String SCAN_MODE = "org.openyabs.warehouse$scanmode";
    static final String OPEN_ON_START = "org.openyabs.warehouse$openonstart";
    private static WarehousePanel instance;

    /**
     * @return the one view of the warehouse
     */
    public static synchronized WarehousePanel instanceOf() {
        if (instance == null) {
            instance = new WarehousePanel();
        }
        return instance;
    }

    /**
     * Opens the warehouse as a tab (or shows the open one)
     */
    public static void open() {
        WarehousePanel p = instanceOf();
        mpv5.YabsViewProxy.instance().getIdentifierView().addOrShowTab(p, Messages.WAREHOUSE_TAB_TITLE.toString());
        p.reload();
    }

    /**
     * Opens the warehouse with a withdrawal for a document (order) prepared:
     * scan or type the products, they are booked for it
     *
     * @param documentNumber the number of the order (or other document)
     */
    public static void bookFor(String documentNumber) {
        Item item = null;
        try {
            int id = Warehouse.findItem(Warehouse.connection(), documentNumber);
            if (id > 0) {
                item = (Item) DatabaseObject.getObject(Context.getInvoice(), id);
            }
        } catch (Exception e) {
            Log.Debug(WarehousePanel.class, e);
        }
        mpv5.ui.dialogs.WarehouseMaterialDialog.open(mpv5.YabsViewProxy.instance().getIdentifierFrame(), item, null);
    }

    /**
     * Reads the warehouse view again if it was opened
     */
    public static synchronized void refreshIfOpen() {
        if (instance != null) {
            instance.reload();
        }
    }

    /**
     * @return true if the user wants the warehouse opened when YaBS starts
     * (off unless switched on)
     */
    public static boolean openOnStart() {
        return setting(OPEN_ON_START, false);
    }

    static boolean setting(String key, boolean fallback) {
        try {
            mpv5.data.PropertyStore p = User.getCurrentUser().getProperties();
            return p.hasProperty(key) ? Boolean.parseBoolean(p.getProperty(key)) : fallback;
        } catch (Exception e) {
            Log.Debug(WarehousePanel.class, e);
            return fallback;
        }
    }

    static void setSetting(String key, boolean value) {
        try {
            User.getCurrentUser().getProperties().changeProperty(key, String.valueOf(value));
            User.getCurrentUser().saveProperties();
        } catch (Exception e) {
            Log.Debug(WarehousePanel.class, e);
        }
    }

    /**
     * @return the text, its {0} ... filled with the arguments
     */
    static String tr(Messages m, Object... args) {
        String t = m.toString();
        return args.length == 0 ? t : java.text.MessageFormat.format(t, args);
    }

    static String kindText(String kind) {
        return tr(Warehouse.IN.equals(kind) ? Messages.WAREHOUSE_KIND_IN : Warehouse.OUT.equals(kind) ? Messages.WAREHOUSE_KIND_OUT
                : Warehouse.TRANSFER.equals(kind) ? Messages.WAREHOUSE_KIND_TRANSFER : Messages.WAREHOUSE_KIND_CORRECTION);
    }

    private static void popup(String message) {
        Notificator.raiseNotification(message, true);
    }

    private static void error(String message) {
        Notificator.raiseNotification(message, true);
    }

    private static void notify(String message) {
        try {
            mpv5.YabsViewProxy.instance().addMessage(message);
        } catch (Exception e) {
            Log.Debug(WarehousePanel.class, e);
        }
    }

    /**
     * Runs the work in the background, then the result on the event thread
     */
    private static <T> void background(java.util.function.Supplier<T> work, java.util.function.Consumer<T> then) {
        new javax.swing.SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() {
                return work.get();
            }

            @Override
            protected void done() {
                try {
                    then.accept(get());
                } catch (Exception e) {
                    Log.Debug(WarehousePanel.class, e);
                }
            }
        }.execute();
    }

    /**
     * Locations, transfers and the location filter only with more than one
     * location
     */
    private void multiple(boolean on) {
        kindTransfer.setVisible(on);
        if (!on && kindTransfer.isSelected()) {
            setKind(OUT);
        }
        fromRow.setVisible(on);
        locationFilter.setVisible(on);
        movesTransfer.setVisible(on);
        //the location column of the movements
        javax.swing.table.TableColumnModel cm = moveTable.getColumnModel();
        if (locationColumn == null) {
            locationColumn = cm.getColumn(moveTable.convertColumnIndexToView(4));
        }
        boolean shown = false;
        for (int i = 0; i < cm.getColumnCount(); i++) {
            shown |= cm.getColumn(i) == locationColumn;
        }
        if (on && !shown) {
            cm.addColumn(locationColumn);
            cm.moveColumn(cm.getColumnCount() - 1, 4);
        } else if (!on && shown) {
            cm.removeColumn(locationColumn);
        }
    }

    private javax.swing.table.TableColumn locationColumn;

    // ================================================================ helpers
    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }
}
