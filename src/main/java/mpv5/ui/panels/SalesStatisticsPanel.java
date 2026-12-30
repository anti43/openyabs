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
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.RowFilter;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.globals.Constants;
import mpv5.globals.Messages;
import mpv5.handler.SalesStatistics;
import mpv5.handler.SalesStatistics.Row;
import mpv5.handler.SalesStatistics.Status;
import mpv5.handler.Warehouse;
import mpv5.logging.Log;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.Tile;
import mpv5.utils.numberformat.FormatNumber;

/**
 * Sales per product in a period, compared with the stock movements
 * (stocktaking audit: is what was sold also booked out of the warehouse?)
 */
public final class SalesStatisticsPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Color GREEN = new Color(0x2e, 0x9e, 0x5b);
    private static final Color AMBER = new Color(0xd9, 0x8c, 0x1f);
    private static SalesStatisticsPanel instance;

    private final JComboBox<String> period = new JComboBox<String>();
    private final JLabel subtitle = new JLabel(" ");
    private final Tile tileRevenue;
    private final Tile tileProducts;
    private final Tile tileDocuments;
    private final Tile tileIssues;
    private final ChipToggle all;
    private final ChipToggle issues;
    private final ChipToggle mismatch;
    private final ChipToggle other;
    private final ChipToggle corrected;
    private final ChipToggle negative;
    private final JTextField search = ModernTheme.roomy(new JTextField(16));
    private final Model model = new Model();
    private final JTable table;
    private final TableRowSorter<Model> sorter = new TableRowSorter<Model>(model);
    private final JLabel count = new JLabel(" ");
    private final JLabel note = new JLabel(" ");
    private final Timer typing = new Timer(200, e -> applyFilter());
    private boolean loading;

    private SalesStatisticsPanel() {
        super(new BorderLayout(ModernTheme.px(12), ModernTheme.px(12)));
        setName("salesstatistics");
        setBackground(ModernTheme.background());
        setBorder(ModernTheme.padding(12, 14));
        tileRevenue = new Tile(tr(Messages.SALES_TILE_REVENUE), GREEN);
        tileProducts = new Tile(tr(Messages.SALES_TILE_PRODUCTS), null);
        tileDocuments = new Tile(tr(Messages.SALES_TILE_DOCUMENTS), null);
        tileIssues = new Tile(tr(Messages.SALES_TILE_ISSUES), Applets.DANGER);
        all = new ChipToggle(tr(Messages.SALES_FILTER_ALL));
        issues = new ChipToggle(tr(Messages.SALES_FILTER_ISSUES));
        mismatch = new ChipToggle(statusText(Status.MISMATCH));
        other = new ChipToggle(statusText(Status.OTHER_DOCUMENTS));
        corrected = new ChipToggle(statusText(Status.CORRECTED));
        negative = new ChipToggle(statusText(Status.NEGATIVE));
        table = new JTable(model);

        JPanel north = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        north.setOpaque(false);
        north.add(header(), BorderLayout.NORTH);
        north.add(tiles(), BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);
        add(listCard(), BorderLayout.CENTER);
    }

    /**
     * Opens the statistics as a tab (one instance)
     */
    public static void open() {
        if (instance == null) {
            instance = new SalesStatisticsPanel();
        }
        mpv5.YabsViewProxy.instance().getIdentifierView().addOrShowTab(instance, Messages.SALES_TITLE.toString());
        instance.reload();
    }

    // ================================================================ layout
    private JComponent header() {
        JLabel title = new JLabel(tr(Messages.SALES_TITLE));
        title.setFont(ModernTheme.font(9, Font.BOLD));
        subtitle.setForeground(ModernTheme.muted());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(10), 0));
        left.setOpaque(false);
        left.add(title);
        left.add(subtitle);

        for (Messages m : new Messages[]{Messages.SALES_P_MONTH, Messages.SALES_P_LASTMONTH, Messages.SALES_P_YEAR,
            Messages.SALES_P_LASTYEAR, Messages.SALES_P_12MONTHS, Messages.SALES_P_SINCEMOVES}) {
            period.addItem(tr(m));
        }
        period.setSelectedIndex(2);
        ModernTheme.roomyCombo(period);
        period.addActionListener(e -> reload());
        JButton warehouse = ModernTheme.actionButton(new JButton(tr(Messages.WAREHOUSE_TAB_TITLE)), null);
        warehouse.addActionListener(e -> WarehousePanel.open());
        JButton export = ModernTheme.actionButton(new JButton(tr(Messages.WAREHOUSE_BTN_EXPORT)), null);
        export.setToolTipText(tr(Messages.WAREHOUSE_BTN_EXPORT_TIP));
        export.addActionListener(e -> exportCsv());
        JButton refresh = ModernTheme.actionButton(new JButton(tr(Messages.WAREHOUSE_BTN_REFRESH)), null);
        refresh.addActionListener(e -> reload());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        right.add(ModernTheme.fieldLabel(tr(Messages.SALES_PERIOD)));
        right.add(period);
        right.add(warehouse);
        right.add(export);
        right.add(refresh);
        registerExportShortcuts();
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(left, BorderLayout.WEST);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    private JComponent tiles() {
        JPanel p = new JPanel(new GridLayout(1, 0, ModernTheme.px(10), 0));
        p.setOpaque(false);
        p.add(tileRevenue.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> filter(all)));
        p.add(tileProducts.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> filter(all)));
        p.add(tileDocuments);
        p.add(tileIssues.onClick(tr(Messages.WAREHOUSE_TILE_TIP), () -> filter(issues)));
        return p;
    }

    private JComponent listCard() {
        Card card = new Card(null);
        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        chips.setOpaque(false);
        ButtonGroup g = new ButtonGroup();
        for (ChipToggle c : new ChipToggle[]{all, issues, mismatch, other, corrected, negative}) {
            g.add(c);
            chips.add(c);
            c.addActionListener(e -> applyFilter());
        }
        all.setSelected(true);
        issues.setToolTipText(tr(Messages.SALES_FILTER_ISSUES_TIP));
        mismatch.setToolTipText(statusTip(Status.MISMATCH));
        other.setToolTipText(statusTip(Status.OTHER_DOCUMENTS));
        corrected.setToolTipText(statusTip(Status.CORRECTED));
        negative.setToolTipText(statusTip(Status.NEGATIVE));

        search.putClientProperty("JTextField.placeholderText", tr(Messages.WAREHOUSE_F_SEARCH));
        search.putClientProperty("JTextField.showClearButton", true);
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
        typing.setRepeats(false);
        JPanel top = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        top.setOpaque(false);
        top.add(chips, BorderLayout.WEST);
        top.add(search, BorderLayout.EAST);
        card.addFull(top);

        ModernTheme.style(table);
        table.setRowSorter(sorter);
        table.getTableHeader().setReorderingAllowed(false);
        Cells cells = new Cells();
        table.setDefaultRenderer(Object.class, cells);
        table.setDefaultRenderer(String.class, cells);
        table.setDefaultRenderer(BigDecimal.class, cells);
        table.setDefaultRenderer(Integer.class, cells);
        table.setDefaultRenderer(LocalDate.class, cells);
        table.setDefaultRenderer(Status.class, cells);
        ModernTheme.tabLeaves(table);
        int[] w = {80, 220, 55, 75, 100, 80, 65, 100, 125, 80, 150, 115, 70, 95, 95, 175};
        for (int i = 0; i < w.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
        }
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int r = table.getSelectedRow();
                if (e.getClickCount() == 2 && e.getButton() == MouseEvent.BUTTON1 && r >= 0) {
                    openProduct(model.rows.get(table.convertRowIndexToModel(r)).productId);
                }
            }
        });
        JScrollPane sp = new JScrollPane(table);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        card.addFull(sp, 1);

        count.setForeground(ModernTheme.muted());
        note.setForeground(ModernTheme.muted());
        note.setFont(ModernTheme.font(-1, Font.PLAIN));
        JPanel bottom = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        bottom.setOpaque(false);
        bottom.add(count, BorderLayout.WEST);
        bottom.add(note, BorderLayout.CENTER);
        note.setHorizontalAlignment(SwingConstants.RIGHT);
        card.addFull(bottom);
        return card;
    }

    // ================================================================ data
    private LocalDate[] range(LocalDate firstMove) {
        LocalDate now = LocalDate.now();
        switch (period.getSelectedIndex()) {
            case 0:
                return new LocalDate[]{now.withDayOfMonth(1), now};
            case 1:
                LocalDate m = now.minusMonths(1).withDayOfMonth(1);
                return new LocalDate[]{m, m.plusMonths(1).minusDays(1)};
            case 3:
                return new LocalDate[]{now.minusYears(1).withDayOfYear(1), now.withDayOfYear(1).minusDays(1)};
            case 4:
                return new LocalDate[]{now.minusMonths(12).plusDays(1), now};
            case 5:
                return new LocalDate[]{firstMove == null ? now : firstMove, now};
            default:
                return new LocalDate[]{now.withDayOfYear(1), now};
        }
    }

    void reload() {
        if (loading || !Warehouse.available()) {
            return;
        }
        loading = true;
        new SwingWorker<Object, Void>() {
            LocalDate[] r;

            @Override
            protected Object doInBackground() {
                try {
                    java.sql.Connection conn = Warehouse.connection();
                    LocalDate first = null;
                    if (period.getSelectedIndex() == 5) {
                        first = SalesStatistics.load(conn, LocalDate.now(), LocalDate.now()).firstMove;
                    }
                    r = range(first);
                    return SalesStatistics.load(conn, r[0], r[1]);
                } catch (Exception e) {
                    return e;
                }
            }

            @Override
            protected void done() {
                loading = false;
                try {
                    Object o = get();
                    if (o instanceof Exception) {
                        Log.Debug(SalesStatisticsPanel.this, (Exception) o);
                        mpv5.ui.dialogs.Notificator.raiseNotification(((Exception) o).getMessage(), true);
                        return;
                    }
                    fill((SalesStatistics.Result) o, r);
                } catch (Exception e) {
                    Log.Debug(SalesStatisticsPanel.this, e);
                }
            }
        }.execute();
    }

    private void fill(SalesStatistics.Result result, LocalDate[] r) {
        DateTimeFormatter f = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
        subtitle.setText(r[0].format(f) + " – " + r[1].format(f));
        boolean structure = model.saleType != result.saleType;
        model.saleType = result.saleType;
        model.rows.clear();
        model.rows.addAll(result.rows);
        if (structure) {
            //the column name follows the setting; keep the widths
            for (int c = 0; c < table.getColumnCount(); c++) {
                table.getColumnModel().getColumn(c).setHeaderValue(model.getColumnName(table.convertColumnIndexToModel(c)));
            }
            table.getTableHeader().repaint();
        }
        model.fireTableDataChanged();
        int sold = 0;
        int problems = 0;
        for (Row row : result.rows) {
            if (row.sold.signum() != 0) {
                sold++;
            }
            if (row.status() != Status.OK && row.status() != Status.UNTRACKED) {
                problems++;
            }
        }
        tileRevenue.set(FormatNumber.formatLokalCurrency(result.revenue), false, tr(Messages.SALES_TILE_REVENUE_DETAIL));
        tileProducts.set(String.valueOf(sold), false, tr(Messages.SALES_TILE_PRODUCTS_DETAIL));
        tileDocuments.set(String.valueOf(result.documents), false, tr(Messages.SALES_TILE_DOCUMENTS_DETAIL));
        tileIssues.set(String.valueOf(problems), problems > 0, tr(Messages.SALES_TILE_ISSUES_DETAIL));
        String by = tr(result.saleType == Constants.TYPE_ORDER ? Messages.SALES_BY_ORDERS
                : result.saleType == mpv5.handler.Warehouse.SALE_MANUAL ? Messages.SALES_BY_MANUAL : Messages.SALES_BY_INVOICES);
        note.setText(by + " " + (result.firstMove == null ? tr(Messages.SALES_NOTE_NOMOVES)
                : tr(Messages.SALES_NOTE, result.firstMove.format(f))));
        applyFilter();
    }

    private void filter(ChipToggle chip) {
        chip.setSelected(true);
        applyFilter();
    }

    private void applyFilter() {
        typing.stop();
        String text = search.getText().trim().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(new RowFilter<Model, Integer>() {
            @Override
            public boolean include(Entry<? extends Model, ? extends Integer> e) {
                Row r = model.rows.get(e.getIdentifier());
                if (!text.isEmpty() && !(r.number + " " + r.name).toLowerCase(Locale.ROOT).contains(text)) {
                    return false;
                }
                Status s = r.status();
                if (issues.isSelected()) {
                    return s != Status.OK && s != Status.UNTRACKED;
                }
                if (mismatch.isSelected()) {
                    return r.tracked && r.difference().signum() != 0;
                }
                if (other.isSelected()) {
                    return r.outOther.signum() != 0;
                }
                if (corrected.isSelected()) {
                    return r.corrections.signum() != 0;
                }
                if (negative.isSelected()) {
                    return r.tracked && r.stock.signum() < 0;
                }
                return true;
            }
        });
        count.setText(tr(Messages.SALES_COUNT, table.getRowCount(), model.rows.size()));
    }

    private void openProduct(int id) {
        try {
            mpv5.YabsViewProxy.instance().addTab(DatabaseObject.getObject(Context.getProduct(), id));
        } catch (Exception e) {
            Log.Debug(this, e);
        }
    }

    private void registerExportShortcuts() {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PREVIEW, "sales.preview"); //NOI18N
        getActionMap().put("sales.preview", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportReport(true, false);
            }
        });
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PRINT, "sales.print"); //NOI18N
        getActionMap().put("sales.print", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportReport(false, false);
            }
        });
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PDF, "sales.pdf"); //NOI18N
        getActionMap().put("sales.pdf", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exportReport(false, true);
            }
        });
    }

    private void exportReport(boolean preview, boolean savePdf) {
        int[] sel = table.getSelectedRows();
        int[] viewRows = sel.length > 0 ? sel : new int[table.getRowCount()];
        if (sel.length == 0) {
            for (int i = 0; i < viewRows.length; i++) {
                viewRows[i] = i;
            }
        }
        if (viewRows.length == 0) {
            return;
        }
        mpv5.db.objects.Template tpl = mpv5.utils.export.JournalTemplateExport.resolveTemplate(Constants.TYPE_SALES_STATS);
        if (tpl == null) {
            return;
        }
        List<Object[]> rows = new ArrayList<Object[]>();
        BigDecimal totalRevenue = BigDecimal.ZERO;
        int totalDocs = 0;
        int totalIssues = 0;
        for (int vr : viewRows) {
            int mr = table.convertRowIndexToModel(vr);
            Row r = model.rows.get(mr);
            BigDecimal rev = r.revenue == null ? BigDecimal.ZERO : r.revenue;
            totalRevenue = totalRevenue.add(rev);
            totalDocs += r.documents;
            Status st = r.status();
            if (st != Status.OK && st != Status.UNTRACKED) {
                totalIssues++;
            }
            // 9 columns matching demo-30.odt: Nr., Artikel, Einheit, Verkauft, Ausgebucht, Differenz, Belege, Umsatz netto, Status
            rows.add(new Object[]{
                mpv5.utils.export.JournalTemplateExport.safe(r.number),
                mpv5.utils.export.JournalTemplateExport.safe(r.name),
                mpv5.utils.export.JournalTemplateExport.safe(r.measure),
                mpv5.utils.export.JournalTemplateExport.dec(r.sold),
                mpv5.utils.export.JournalTemplateExport.dec(r.outSales),
                r.tracked ? mpv5.utils.export.JournalTemplateExport.dec(r.difference()) : "",
                String.valueOf(r.documents),
                mpv5.utils.export.JournalTemplateExport.dec(rev),
                statusText(st)
            });
        }
        java.util.Map<String, Object> fields = new java.util.TreeMap<String, Object>();
        Object pItem = period.getSelectedItem();
        fields.put("report.datefrom", subtitle.getText() == null || subtitle.getText().trim().isEmpty()
                ? (pItem == null ? "" : String.valueOf(pItem)) : subtitle.getText().trim()); //NOI18N
        fields.put("report.dateto", ""); //NOI18N
        fields.put("report.filter", pItem == null ? "" : String.valueOf(pItem)); //NOI18N
        fields.put("report.count", String.valueOf(rows.size())); //NOI18N
        fields.put("report.netvalue", mpv5.utils.export.JournalTemplateExport.money(totalRevenue)); //NOI18N
        fields.put("report.documents", String.valueOf(totalDocs)); //NOI18N
        fields.put("report.issues", String.valueOf(totalIssues)); //NOI18N
        String title = Messages.TYPE_SALES_STATS.toString();
        mpv5.utils.export.JournalTemplateExport.populateReport(tpl, title, fields, rows);
        if (preview) {
            mpv5.utils.export.JournalTemplateExport.preview(tpl);
        } else if (savePdf) {
            mpv5.utils.export.JournalTemplateExport.exportFile(tpl, true, title);
        } else {
            mpv5.utils.export.JournalTemplateExport.print(tpl, title);
        }
    }

    private void exportCsv() {
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("verkaufsstatistik-" + LocalDate.now() + ".csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = fc.getSelectedFile();
        try (Writer w = new OutputStreamWriter(Files.newOutputStream(file.toPath()), StandardCharsets.UTF_8)) {
            w.write('﻿');
            List<String> cells = new ArrayList<String>();
            for (int c = 0; c < model.getColumnCount(); c++) {
                cells.add(model.getColumnName(c));
            }
            w.write(csv(cells));
            for (int r = 0; r < table.getRowCount(); r++) {
                int mr = table.convertRowIndexToModel(r);
                cells.clear();
                for (int c = 0; c < model.getColumnCount(); c++) {
                    cells.add(text(model.getValueAt(mr, c)));
                }
                w.write(csv(cells));
            }
            mpv5.utils.files.FileDirectoryHandler.open(file);
        } catch (Exception e) {
            Log.Debug(this, e);
            mpv5.ui.dialogs.Notificator.raiseNotification(e.getMessage(), true);
        }
    }

    private static String csv(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            String v = cells.get(i);
            if (v.contains(";") || v.contains("\"") || v.contains("\n")) {
                v = "\"" + v.replace("\"", "\"\"") + "\"";
            }
            sb.append(i > 0 ? ";" : "").append(v);
        }
        return sb.append("\r\n").toString();
    }

    private static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof BigDecimal) {
            return FormatNumber.formatDezimal((BigDecimal) v);
        }
        if (v instanceof Status) {
            return statusText((Status) v);
        }
        return String.valueOf(v);
    }

    static String statusText(Status s) {
        switch (s) {
            case NEGATIVE:
                return tr(Messages.SALES_S_NEGATIVE);
            case MISMATCH:
                return tr(Messages.SALES_S_MISMATCH);
            case OTHER_DOCUMENTS:
                return tr(Messages.SALES_S_OTHER);
            case CORRECTED:
                return tr(Messages.SALES_S_CORRECTED);
            case UNTRACKED:
                return tr(Messages.SALES_S_UNTRACKED);
            default:
                return tr(Messages.SALES_S_OK);
        }
    }

    static String statusTip(Status s) {
        switch (s) {
            case NEGATIVE:
                return tr(Messages.SALES_S_NEGATIVE_TIP);
            case MISMATCH:
                return tr(Messages.SALES_S_MISMATCH_TIP);
            case OTHER_DOCUMENTS:
                return tr(Messages.SALES_S_OTHER_TIP);
            case CORRECTED:
                return tr(Messages.SALES_S_CORRECTED_TIP);
            case UNTRACKED:
                return tr(Messages.SALES_S_UNTRACKED_TIP);
            default:
                return null;
        }
    }

    private static Color statusColor(Status s) {
        switch (s) {
            case NEGATIVE:
            case MISMATCH:
                return Applets.DANGER;
            case OTHER_DOCUMENTS:
            case CORRECTED:
                return AMBER;
            case UNTRACKED:
                return ModernTheme.muted();
            default:
                return GREEN;
        }
    }

    private static String tr(Messages m, Object... args) {
        return WarehousePanel.tr(m, args);
    }

    // ================================================================ table
    private static final Messages[] COLUMNS = {Messages.WAREHOUSE_C_NUMBER, Messages.WAREHOUSE_C_PRODUCT, Messages.WAREHOUSE_C_UNIT,
        Messages.SALES_C_SOLD, Messages.SALES_C_REVENUE, Messages.SALES_C_DOCUMENTS, Messages.SALES_C_CUSTOMERS,
        Messages.SALES_C_LAST, Messages.SALES_C_OUTINVOICES, Messages.SALES_C_DIFFERENCE, Messages.SALES_C_OUTOTHER,
        Messages.SALES_C_OUTMANUAL, Messages.SALES_C_IN, Messages.SALES_C_CORRECTIONS, Messages.SALES_C_STOCK, Messages.SALES_C_STATUS};

    private static final class Model extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        int saleType = Constants.TYPE_INVOICE;
        final List<Row> rows = new ArrayList<Row>();

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int c) {
            if (COLUMNS[c] == Messages.SALES_C_OUTINVOICES && saleType == Constants.TYPE_ORDER) {
                return tr(Messages.SALES_C_OUTORDERS);
            }
            return tr(COLUMNS[c]);
        }

        @Override
        public Class<?> getColumnClass(int c) {
            switch (c) {
                case 0:
                case 1:
                case 2:
                    return String.class;
                case 5:
                case 6:
                    return Integer.class;
                case 7:
                    return LocalDate.class;
                case 15:
                    return Status.class;
                default:
                    return BigDecimal.class;
            }
        }

        @Override
        public Object getValueAt(int row, int c) {
            Row r = rows.get(row);
            switch (c) {
                case 0:
                    return r.number;
                case 1:
                    return r.name;
                case 2:
                    return r.measure;
                case 3:
                    return r.sold;
                case 4:
                    return r.revenue;
                case 5:
                    return r.documents;
                case 6:
                    return r.customers;
                case 7:
                    return r.lastSale;
                case 8:
                    return r.outSales;
                case 9:
                    return r.tracked ? r.difference() : null;
                case 10:
                    return r.outOther;
                case 11:
                    return r.outManual;
                case 12:
                    return r.in;
                case 13:
                    return r.corrections;
                case 14:
                    return r.tracked ? r.stock : null;
                default:
                    return r.status();
            }
        }
    }

    private final class Cells extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;
        private final DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean sel, boolean focus, int row, int col) {
            int mc = t.convertColumnIndexToModel(col);
            Object shown = value;
            if (value instanceof BigDecimal) {
                shown = mc == 4 ? FormatNumber.formatLokalCurrency((BigDecimal) value) : ((BigDecimal) value).signum() == 0 && mc > 7
                        ? "·" : FormatNumber.formatDezimal((BigDecimal) value);
            } else if (value instanceof LocalDate) {
                shown = ((LocalDate) value).format(dates);
            } else if (value instanceof Status) {
                shown = "● " + statusText((Status) value);
            } else if (value == null && mc > 2) {
                shown = "–";
            }
            super.getTableCellRendererComponent(t, shown, sel, focus, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(8), 0, ModernTheme.px(8)));
            boolean number = value instanceof BigDecimal || value instanceof Integer || (value == null && mc > 2 && mc < 15);
            setHorizontalAlignment(number ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setFont(t.getFont());
            Row r = model.rows.get(t.convertRowIndexToModel(row));
            setToolTipText(mc == 15 ? statusTip(r.status()) : mc == 9 ? tr(Messages.SALES_C_DIFFERENCE_TIP) : null);
            if (sel) {
                return this;
            }
            Color fg = t.getForeground();
            if (value instanceof Status) {
                fg = statusColor((Status) value);
                setFont(t.getFont().deriveFont(Font.BOLD));
            } else if (mc == 9 && value instanceof BigDecimal && ((BigDecimal) value).signum() != 0) {
                fg = Applets.DANGER;
                setFont(t.getFont().deriveFont(Font.BOLD));
            } else if (mc == 10 && value instanceof BigDecimal && ((BigDecimal) value).signum() != 0
                    || mc == 13 && value instanceof BigDecimal && ((BigDecimal) value).signum() != 0) {
                fg = AMBER;
            } else if (mc == 14 && value instanceof BigDecimal && ((BigDecimal) value).signum() < 0) {
                fg = Applets.DANGER;
            } else if (shown != null && "·".equals(shown.toString()) || value == null) {
                fg = ModernTheme.muted();
            } else if (mc == 3 || mc == 4) {
                setFont(t.getFont().deriveFont(Font.BOLD));
            }
            setForeground(fg);
            return this;
        }
    }
}
