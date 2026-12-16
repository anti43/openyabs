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
package org.openyabs.handwerk;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.handler.ItemService;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import org.openyabs.handwerk.HandwerkStore.ItemMeta;
import org.openyabs.handwerk.HandwerkStore.Measurement;

/**
 * The site measurement (Aufmaß) of a document: per position of the document
 * the measured places with their calculation (e.g. 2*(4,5+3,2)*2,6 - 1,2*2,1);
 * the sums become the quantities of the positions. Printable as a
 * measurement sheet for the customer to sign.
 */
final class MeasurementDialog {

    private static final Color GREEN = new Color(0x2e, 0x9e, 0x5b);

    private final ExtensionContext yabs;
    private final Item item;
    private final ItemMeta meta;
    private final JDialog d;
    /**
     * the positions of the document; index 0 in the table may be "without
     * position" (only when there are such lines)
     */
    private final List<Pos> positions = new ArrayList<Pos>();
    private List<Measurement> all = new ArrayList<Measurement>();
    private final PosModel posModel = new PosModel();
    private final LineModel lineModel = new LineModel();
    private final JTable posTable;
    private final JTable lineTable;
    private final JLabel lineTitle = new JLabel(" ");
    private final JLabel lineSum = new JLabel(" ");
    private final JTextField place = ModernTheme.roomy(new JTextField(16));
    private final JTextField formula = ModernTheme.roomy(new JTextField(22));
    private final JLabel result = new JLabel("= ");
    private final JButton assign;
    private final JPanel entry = new JPanel(new GridBagLayout());
    private JSplitPane split;
    private boolean changed;

    /**
     * A position of the document (subItem null: lines without position)
     */
    private static final class Pos {

        SubItem sub;
        int number;
        BigDecimal measured = BigDecimal.ZERO;
        int lines;

        int id() {
            return sub == null ? 0 : sub.__getIDS();
        }
    }

    /**
     * @return true if quantities of the document were changed
     */
    static boolean open(Component parent, Item item, ExtensionContext yabs) {
        return new MeasurementDialog(parent, item, yabs).show();
    }

    MeasurementDialog(Component parent, Item item, ExtensionContext yabs) {
        this.yabs = yabs;
        this.item = item;
        this.meta = HandwerkStore.loadItemMetaSafe(item.__getIDS());
        posTable = new JTable(posModel);
        lineTable = new JTable(lineModel);
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        d = new JDialog(owner, yabs.tr("meas.dialog.title", item.__getCnumber()), JDialog.ModalityType.APPLICATION_MODAL);
        assign = ModernTheme.actionButton(new JButton(yabs.tr("meas.assign") + " ▾"), null);
        build();
        reload(-1);
        HandwerkUi.fit(d, owner, 1100, 700);
        d.validate();
        split.setDividerLocation(0.46);
    }

    private boolean show() {
        d.setVisible(true);
        return changed;
    }

    // ================================================================ layout
    private void build() {
        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(12, 14));

        JLabel title = new JLabel(yabs.tr("meas.heading", Item.getTypeString(item.__getInttype()), item.__getCnumber()));
        title.setFont(ModernTheme.font(6, Font.BOLD));
        JLabel intro = new JLabel("<html>" + esc(yabs.tr("meas.intro")) + "</html>");
        intro.setForeground(ModernTheme.muted());
        JPanel head = new JPanel(new BorderLayout(0, ModernTheme.px(4)));
        head.setOpaque(false);
        head.add(title, BorderLayout.NORTH);
        head.add(intro, BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);

        //positions
        ModernTheme.style(posTable);
        posTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        posTable.setDefaultRenderer(Object.class, new PosCells());
        posTable.getTableHeader().setReorderingAllowed(false);
        posTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showLines();
            }
        });
        int[] w = {40, 240, 55, 95, 85, 90};
        for (int i = 0; i < w.length; i++) {
            posTable.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
        }
        Card left = new Card(yabs.tr("meas.positions"));
        JScrollPane posScroll = scroll(posTable);
        posScroll.setPreferredSize(new java.awt.Dimension(ModernTheme.px(620), ModernTheme.px(200)));
        left.addFull(posScroll, 1);

        //lines of the selected position
        ModernTheme.style(lineTable);
        lineTable.setDefaultRenderer(Object.class, new LineCells());
        lineTable.getTableHeader().setReorderingAllowed(false);
        lineTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        int[] lw = {85, 190, 260, 95};
        for (int i = 0; i < lw.length; i++) {
            lineTable.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(lw[i]));
        }
        lineTitle.setFont(ModernTheme.font(2, Font.BOLD));
        lineSum.setFont(ModernTheme.font(1, Font.BOLD));

        place.putClientProperty("JTextField.placeholderText", yabs.tr("meas.place.hint"));
        formula.putClientProperty("JTextField.placeholderText", "2*(4,50+3,20)*2,60 - 1,20*2,10");
        formula.setToolTipText(yabs.tr("meas.formula.tip"));
        result.setFont(ModernTheme.font(2, Font.BOLD));
        result.setPreferredSize(new java.awt.Dimension(ModernTheme.px(130), formula.getPreferredSize().height));
        result.setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(8), 0, 0));
        formula.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                preview();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                preview();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                preview();
            }
        });
        PrimaryButton add = new PrimaryButton(yabs.tr("common.add"), null);
        add.addActionListener(e -> addLine());
        formula.addActionListener(e -> addLine());
        place.addActionListener(e -> formula.requestFocusInWindow());
        entry.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.fill = GridBagConstraints.HORIZONTAL;
        g.anchor = GridBagConstraints.SOUTHWEST;
        g.weightx = 0.4;
        entry.add(labeled(yabs.tr("meas.col.place"), place), g);
        g.weightx = 0.6;
        g.insets = new Insets(0, ModernTheme.px(8), 0, 0);
        entry.add(labeled(yabs.tr("meas.col.formula"), formula), g);
        g.weightx = 0;
        entry.add(labeled(" ", result), g);
        entry.add(add, g);

        JButton delete = ModernTheme.actionButton(new JButton(yabs.tr("common.delete")), null);
        delete.addActionListener(e -> deleteLines());
        lineTable.getInputMap(JComponent.WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke("DELETE"), "meas.delete");
        lineTable.getActionMap().put("meas.delete", new javax.swing.AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                deleteLines();
            }
        });
        assign.setToolTipText(yabs.tr("meas.assign.tip"));
        assign.addActionListener(e -> assignMenu().show(assign, 0, assign.getHeight()));

        JPanel lineHead = new JPanel(new BorderLayout());
        lineHead.setOpaque(false);
        lineHead.add(lineTitle, BorderLayout.WEST);
        lineHead.add(lineSum, BorderLayout.EAST);
        JPanel lineFoot = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        lineFoot.setOpaque(false);
        lineFoot.add(delete);
        lineFoot.add(assign);
        JLabel help = new JLabel(yabs.tr("meas.edit.hint"));
        help.setForeground(ModernTheme.muted());
        help.setFont(ModernTheme.font(-1, Font.PLAIN));
        lineFoot.add(help);

        Card right = new Card(null);
        right.addFull(lineHead);
        right.addFull(entry);
        right.addFull(scroll(lineTable), 1);
        right.addFull(lineFoot);

        JComponent leftPanel = cardPanel(left);
        JComponent rightPanel = cardPanel(right);
        leftPanel.setMinimumSize(new java.awt.Dimension(ModernTheme.px(300), 0));
        rightPanel.setMinimumSize(new java.awt.Dimension(ModernTheme.px(400), 0));
        split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, rightPanel);
        split.setResizeWeight(0.45);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setOpaque(false);
        root.add(split, BorderLayout.CENTER);

        //actions
        JButton print = ModernTheme.actionButton(new JButton(yabs.tr("meas.print")), null);
        print.setToolTipText(yabs.tr("meas.print.tip"));
        print.addActionListener(e -> print());
        JButton close = ModernTheme.actionButton(new JButton(yabs.tr("common.close")), null);
        close.addActionListener(e -> d.dispose());
        PrimaryButton apply = new PrimaryButton(yabs.tr("meas.apply"), null);
        apply.setToolTipText(yabs.tr("meas.apply.tip"));
        apply.addActionListener(e -> apply());
        JPanel actions = new JPanel(new BorderLayout());
        actions.setOpaque(false);
        JPanel l = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        l.setOpaque(false);
        l.add(print);
        JPanel r = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        r.setOpaque(false);
        r.add(close);
        r.add(apply);
        actions.add(l, BorderLayout.WEST);
        actions.add(r, BorderLayout.EAST);
        root.add(actions, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), javax.swing.KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private static JComponent cardPanel(Card c) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(ModernTheme.cardBackground());
        p.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        p.add(c, BorderLayout.CENTER);
        return p;
    }

    private static JScrollPane scroll(JTable t) {
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        sp.setPreferredSize(new java.awt.Dimension(ModernTheme.px(300), ModernTheme.px(200)));
        return sp;
    }

    private static JPanel labeled(String label, JComponent c) {
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
        p.setOpaque(false);
        p.add(ModernTheme.fieldLabel(label), BorderLayout.NORTH);
        p.add(c, BorderLayout.CENTER);
        return p;
    }

    // ================================================================ data
    /**
     * Reads positions and lines again
     *
     * @param selectId the position to select (-1: keep the selection)
     */
    private void reload(int selectId) {
        int keep = selectId >= 0 ? selectId : selectedPos() == null ? -1 : selectedPos().id();
        all = new ArrayList<Measurement>(HandwerkStore.loadMeasurementsForItemSafe(item.__getIDS()));
        positions.clear();
        SubItem[] subs = item.getSubitems();
        Map<Integer, Pos> byId = new LinkedHashMap<Integer, Pos>();
        if (subs != null) {
            int n = 0;
            for (SubItem s : subs) {
                Pos p = new Pos();
                p.sub = s;
                p.number = ++n;
                byId.put(s.__getIDS(), p);
            }
        }
        Pos none = new Pos();
        for (Measurement m : all) {
            Pos p = byId.get(m.subItemId);
            if (p == null) {
                p = none;
            }
            p.measured = p.measured.add(m.computedQty == null ? BigDecimal.ZERO : m.computedQty);
            p.lines++;
        }
        if (none.lines > 0) {
            positions.add(none);
        }
        positions.addAll(byId.values());
        posModel.fireTableDataChanged();
        int row = -1;
        for (int i = 0; i < positions.size(); i++) {
            if (positions.get(i).id() == keep && (keep != 0 || positions.get(i).sub == null)) {
                row = i;
            }
        }
        if (row < 0) {
            //the first position with lines, else the first position
            for (int i = 0; i < positions.size() && row < 0; i++) {
                if (positions.get(i).lines > 0 && positions.get(i).sub != null) {
                    row = i;
                }
            }
        }
        for (int i = 0; i < positions.size() && row < 0; i++) {
            if (positions.get(i).sub != null) {
                row = i;
            }
        }
        if (row < 0 && !positions.isEmpty()) {
            row = 0;
        }
        if (row >= 0) {
            posTable.setRowSelectionInterval(row, row);
        }
        showLines();
    }

    private Pos selectedPos() {
        int r = posTable.getSelectedRow();
        return r < 0 || r >= positions.size() ? null : positions.get(r);
    }

    private void showLines() {
        Pos p = selectedPos();
        lineModel.rows.clear();
        if (p != null) {
            lineModel.rows.addAll(linesOf(p));
        }
        lineModel.fireTableDataChanged();
        if (p == null) {
            lineTitle.setText(yabs.tr("meas.noPositions"));
            lineSum.setText(" ");
        } else {
            lineTitle.setText(p.sub == null ? yabs.tr("meas.withoutPosition")
                    : p.number + ". " + shorten(posText(p.sub), 60));
            lineSum.setText(yabs.tr("meas.sumOf", fmt(p.measured), unit(p)));
        }
        entry.setVisible(p != null && p.sub != null);
        assign.setVisible(p != null);
        preview();
    }

    private Pos positionOf(Measurement m) {
        for (Pos p : positions) {
            if (p.sub != null && p.id() == m.subItemId) {
                return p;
            }
        }
        return null;
    }

    private void preview() {
        String f = formula.getText().trim();
        if (f.isEmpty()) {
            result.setText("= ");
            result.setForeground(ModernTheme.muted());
            return;
        }
        try {
            BigDecimal v = MeasurementEvaluator.evaluate(f);
            Pos p = selectedPos();
            result.setText("= " + fmt(v) + (p == null ? "" : " " + unit(p)));
            result.setForeground(GREEN);
        } catch (Exception e) {
            result.setText("= ?");
            result.setForeground(Applets.DANGER);
        }
    }

    private void addLine() {
        Pos p = selectedPos();
        if (p == null || p.sub == null) {
            return;
        }
        BigDecimal v;
        try {
            v = MeasurementEvaluator.evaluate(formula.getText());
        } catch (Exception e) {
            yabs.error(yabs.tr("meas.formula.invalid", e.getMessage()));
            formula.requestFocusInWindow();
            return;
        }
        Measurement m = new Measurement();
        m.siteId = meta.siteId;
        m.itemId = item.__getIDS();
        m.subItemId = p.id();
        m.ordinalNo = String.valueOf(p.number);
        m.workDate = LocalDate.now().toString();
        m.description = place.getText().trim();
        m.formula = formula.getText().trim();
        m.computedQty = v;
        m.unit = unit(p);
        try {
            HandwerkStore.saveMeasurement(HandwerkStore.connection(), m);
        } catch (Exception e) {
            Log.Debug(MeasurementDialog.class, e);
            yabs.error(e.getMessage());
            return;
        }
        formula.setText("");
        place.requestFocusInWindow();
        place.selectAll();
        reload(p.id());
    }

    private void deleteLines() {
        int[] rows = lineTable.getSelectedRows();
        if (rows.length == 0) {
            return;
        }
        if (JOptionPane.showConfirmDialog(d, yabs.tr("meas.delete.ask", rows.length), yabs.tr("common.delete"),
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            for (int r : rows) {
                HandwerkStore.deleteMeasurement(HandwerkStore.connection(), lineModel.rows.get(lineTable.convertRowIndexToModel(r)).id);
            }
        } catch (Exception e) {
            Log.Debug(MeasurementDialog.class, e);
            yabs.error(e.getMessage());
        }
        reload(-1);
    }

    /**
     * Moves the selected lines to another position
     */
    private JPopupMenu assignMenu() {
        JPopupMenu menu = new JPopupMenu();
        for (Pos p : positions) {
            if (p.sub == null) {
                continue;
            }
            JMenuItem i = new JMenuItem(p.number + ". " + shorten(posText(p.sub), 50) + " (" + unit(p) + ")");
            i.addActionListener(e -> {
                int[] rows = lineTable.getSelectedRows();
                if (rows.length == 0) {
                    yabs.notify(yabs.tr("meas.assign.none"));
                    return;
                }
                try {
                    for (int r : rows) {
                        Measurement m = lineModel.rows.get(lineTable.convertRowIndexToModel(r));
                        m.subItemId = p.id();
                        m.ordinalNo = String.valueOf(p.number);
                        m.unit = unit(p);
                        HandwerkStore.saveMeasurement(HandwerkStore.connection(), m);
                    }
                } catch (Exception ex) {
                    Log.Debug(MeasurementDialog.class, ex);
                    yabs.error(ex.getMessage());
                }
                reload(p.id());
            });
            menu.add(i);
        }
        return menu;
    }

    /**
     * The sums into the quantities of the positions (after a confirmation
     * with old and new quantity)
     */
    private void apply() {
        List<Pos> changes = new ArrayList<Pos>();
        StringBuilder sb = new StringBuilder("<html><table cellpadding='2'>");
        for (Pos p : positions) {
            if (p.sub == null || p.lines == 0) {
                continue;
            }
            BigDecimal now = p.sub.__getQuantityvalue() == null ? BigDecimal.ZERO : p.sub.__getQuantityvalue();
            BigDecimal next = p.measured.setScale(3, RoundingMode.HALF_UP);
            if (now.compareTo(next) == 0) {
                continue;
            }
            changes.add(p);
            sb.append("<tr><td>").append(p.number).append(".</td><td>").append(esc(shorten(posText(p.sub), 45)))
                    .append("</td><td align='right'>").append(esc(fmt(now))).append("</td><td>→</td><td align='right'><b>")
                    .append(esc(fmt(next))).append("</b> ").append(esc(unit(p))).append("</td></tr>");
        }
        sb.append("</table></html>");
        if (changes.isEmpty()) {
            yabs.notify(yabs.tr("meas.apply.nothing"));
            return;
        }
        Object[] msg = {yabs.tr("meas.apply.ask", changes.size()), new JLabel(sb.toString())};
        if (JOptionPane.showConfirmDialog(d, msg, yabs.tr("meas.apply"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            for (Pos p : changes) {
                p.sub.setQuantityvalue(p.measured.setScale(3, RoundingMode.HALF_UP));
                SubItem.calculate(p.sub);
                p.sub.save(true);
            }
            ItemService.updateTotals(item);
            item.save(true);
            changed = true;
            yabs.refreshView(item);
            yabs.notify(yabs.tr("meas.applied.n", changes.size()));
        } catch (Exception e) {
            Log.Debug(MeasurementDialog.class, e);
            yabs.error(e.getMessage());
        }
        reload(-1);
    }

    // ================================================================ print
    /**
     * The measurement sheet through the YaBS templates (template "Handwerk -
     * Aufmaßblatt", imported if missing) as PDF; without LibreOffice or on an
     * error printed directly
     */
    private void print() {
        mpv5.db.objects.Template t;
        try {
            t = sheetTemplate();
        } catch (Exception e) {
            Log.Debug(MeasurementDialog.class, e);
            t = null;
        }
        if (t == null || !(mpv5.globals.LocalSettings.getBooleanProperty(mpv5.globals.LocalSettings.OFFICE_USE)
                || mpv5.globals.LocalSettings.getBooleanProperty(mpv5.globals.LocalSettings.OFFICE_ALT))) {
            printHtml();
            return;
        }
        final mpv5.db.objects.Template template = t;
        d.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        yabs.background(() -> {
            try {
                return exportSheet(template);
            } catch (Exception e) {
                Log.Debug(MeasurementDialog.class, e);
                return null;
            }
        }, file -> {
            d.setCursor(java.awt.Cursor.getDefaultCursor());
            if (file != null && file.exists()) {
                yabs.openFile(file);
            } else {
                yabs.notify(yabs.tr("meas.print.fallback"));
                printHtml();
            }
        });
    }

    /**
     * @return the sheet template in the language of YaBS, imported if missing
     */
    mpv5.db.objects.Template sheetTemplate() throws Exception {
        String lang = yabs.language();
        String name = lang != null && lang.toLowerCase(java.util.Locale.ROOT).startsWith("de")
                ? HandwerkPlugin.SHEET_DE : HandwerkPlugin.SHEET_EN;
        mpv5.db.objects.Template t = mpv5.handler.TemplateImportService.findTemplateByName(name);
        return t != null ? t : HandwerkPlugin.importSheet(name);
    }

    /**
     * Fills the sheet template
     *
     * @return the PDF
     */
    java.io.File exportSheet(mpv5.db.objects.Template template) throws Exception {
        mpv5.utils.export.Export ex = new mpv5.utils.export.Export(template);
        ex.putAll(item.getFormFields());
        ex.put("hw.measurementDate", LocalDate.now().format(java.time.format.DateTimeFormatter.ofLocalizedDate(
                java.time.format.FormatStyle.MEDIUM)));
        //the main table of a document: the measurement lines instead of the positions
        ex.put("item." + mpv5.utils.export.ODTFile2.KEY_TABLE + "1", sheetRows());
        ex.remove("item.reference." + mpv5.utils.export.ODTFile2.KEY_TABLE + "1");
        ex.setTemplate(new mpv5.utils.export.ODTFile2(template.getFile().getPath()));
        String stem = (yabs.tr("meas.sheet.title") + "_" + item.__getCnumber()).replaceAll("[^A-Za-z0-9._-]+", "_");
        java.io.File target = mpv5.utils.files.FileDirectoryHandler.getTempFile(stem, "pdf");
        ex.setTargetFile(target);
        Exception failure = ex.waitFor();
        if (failure != null) {
            throw failure;
        }
        return target;
    }

    /**
     * @return the rows of the sheet table: per position a heading row, its
     * lines and the sum (Pos. | place | formula | result)
     */
    List<String[]> sheetRows() {
        List<String[]> rows = new ArrayList<String[]>();
        for (Pos p : printOrder()) {
            String u = unit(p);
            rows.add(new String[]{p.sub == null ? "–" : String.valueOf(p.number),
                p.sub == null ? yabs.tr("meas.withoutPosition") : posText(p.sub) + (u.isEmpty() ? "" : " [" + u + "]"), "", ""});
            for (Measurement m : linesOf(p)) {
                rows.add(new String[]{"", safe(m.description), safe(m.formula),
                    fmt(m.computedQty) + (safe(m.unit).isEmpty() ? "" : " " + m.unit)});
            }
            rows.add(new String[]{"", "", yabs.tr("meas.sheet.sum"), fmt(p.measured) + (u.isEmpty() ? "" : " " + u)});
        }
        return rows;
    }

    private List<Pos> printOrder() {
        List<Pos> printed = new ArrayList<Pos>();
        for (Pos p : positions) {
            if (p.lines > 0) {
                printed.add(p);
            }
        }
        if (!printed.isEmpty() && printed.get(0).sub == null) {
            printed.add(printed.remove(0));
        }
        return printed;
    }

    private List<Measurement> linesOf(Pos p) {
        List<Measurement> l = new ArrayList<Measurement>();
        for (Measurement m : all) {
            if (p.sub == null ? positionOf(m) == null : m.subItemId == p.id()) {
                l.add(m);
            }
        }
        return l;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    /**
     * Prints the sheet directly (no template)
     */
    private void printHtml() {
        javax.swing.JEditorPane pane = new javax.swing.JEditorPane("text/html", sheetHtml());
        pane.setEditable(false);
        try {
            pane.print(null, new java.text.MessageFormat(yabs.tr("meas.sheet.page")), true, null, null, true);
        } catch (Exception e) {
            Log.Debug(MeasurementDialog.class, e);
            yabs.error(e.getMessage());
        }
    }

    /**
     * @return the measurement sheet as HTML
     */
    String sheetHtml() {
        StringBuilder h = new StringBuilder("<html><body style='font-family:sans-serif; font-size:10pt'>");
        h.append("<h2>").append(esc(yabs.tr("meas.sheet.title"))).append("</h2>");
        h.append("<table cellpadding='1'>");
        row(h, yabs.tr("meas.sheet.document"), Item.getTypeString(item.__getInttype()) + " " + item.__getCnumber());
        row(h, yabs.tr("meas.sheet.customer"), customer());
        if (meta.siteSnapshot != null && !meta.siteSnapshot.isEmpty()) {
            row(h, yabs.tr("meas.sheet.site"), meta.siteSnapshot);
        }
        row(h, yabs.tr("meas.sheet.date"), LocalDate.now().format(java.time.format.DateTimeFormatter.ofLocalizedDate(
                java.time.format.FormatStyle.MEDIUM)));
        h.append("</table>");
        for (Pos p : printOrder()) {
            h.append("<h3>").append(p.sub == null ? esc(yabs.tr("meas.withoutPosition"))
                    : p.number + ". " + esc(posText(p.sub))).append("</h3>");
            h.append("<table border='1' cellspacing='0' cellpadding='3' width='100%'><tr><th align='left' width='35%'>")
                    .append(esc(yabs.tr("meas.col.place"))).append("</th><th align='left' width='45%'>")
                    .append(esc(yabs.tr("meas.col.formula"))).append("</th><th align='right' width='20%'>")
                    .append(esc(yabs.tr("meas.col.qty"))).append("</th></tr>");
            for (Measurement m : linesOf(p)) {
                h.append("<tr><td>").append(esc(m.description)).append("</td><td>").append(esc(m.formula))
                        .append("</td><td align='right'>").append(esc(fmt(m.computedQty))).append(" ")
                        .append(esc(m.unit)).append("</td></tr>");
            }
            h.append("<tr><td colspan='2' align='right'><b>").append(esc(yabs.tr("meas.sheet.sum")))
                    .append("</b></td><td align='right'><b>").append(esc(fmt(p.measured))).append(" ").append(esc(unit(p)))
                    .append("</b></td></tr></table>");
        }
        h.append("<br><br><table width='100%'><tr><td width='45%'>______________________________<br>")
                .append(esc(yabs.tr("meas.sheet.contractor"))).append("</td><td width='10%'></td><td width='45%'>")
                .append("______________________________<br>").append(esc(yabs.tr("meas.sheet.client")))
                .append("</td></tr></table></body></html>");
        return h.toString();
    }

    private static void row(StringBuilder h, String k, String v) {
        h.append("<tr><td><b>").append(esc(k)).append(":</b></td><td>").append(esc(v)).append("</td></tr>");
    }

    private String customer() {
        try {
            Contact c = (Contact) DatabaseObject.getObject(Context.getContact(), item.__getContactsids());
            String company = c.__getCompany() == null ? "" : c.__getCompany().trim();
            String person = ((c.__getPrename() == null ? "" : c.__getPrename()) + " " + (c.__getCname() == null ? "" : c.__getCname())).trim();
            return company.isEmpty() ? person : company + (person.isEmpty() ? "" : ", " + person);
        } catch (Exception e) {
            return "";
        }
    }

    // ================================================================ helpers
    private static String posText(SubItem s) {
        String t = s.__getDescription() == null || s.__getDescription().trim().isEmpty() ? s.__getCname() : s.__getDescription();
        //first line only, no markup
        t = t == null ? "" : t.replaceAll("<[^>]*>", " ").trim();
        int nl = t.indexOf('\n');
        return nl > 0 ? t.substring(0, nl).trim() : t;
    }

    private static String unit(Pos p) {
        return p.sub == null || p.sub.__getMeasure() == null ? "" : p.sub.__getMeasure();
    }

    private static String shorten(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    static String fmt(BigDecimal v) {
        if (v == null) {
            return "0";
        }
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance();
        f.setMinimumFractionDigits(0);
        f.setMaximumFractionDigits(3);
        return f.format(v);
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ================================================================ tables
    private final class PosModel extends AbstractTableModel {

        private static final long serialVersionUID = 1L;

        @Override
        public int getRowCount() {
            return positions.size();
        }

        @Override
        public int getColumnCount() {
            return 6;
        }

        @Override
        public String getColumnName(int c) {
            return yabs.tr(new String[]{"meas.pc.no", "meas.pc.text", "meas.pc.unit", "meas.pc.document", "meas.pc.measured",
                "meas.pc.diff"}[c]);
        }

        @Override
        public Object getValueAt(int row, int c) {
            Pos p = positions.get(row);
            BigDecimal doc = p.sub == null || p.sub.__getQuantityvalue() == null ? null : p.sub.__getQuantityvalue();
            switch (c) {
                case 0:
                    return p.sub == null ? "–" : String.valueOf(p.number);
                case 1:
                    return p.sub == null ? yabs.tr("meas.withoutPosition") : posText(p.sub);
                case 2:
                    return unit(p);
                case 3:
                    return doc == null ? "" : fmt(doc);
                case 4:
                    return p.lines == 0 ? "" : fmt(p.measured);
                default:
                    if (p.lines == 0 || doc == null) {
                        return "";
                    }
                    BigDecimal diff = p.measured.subtract(doc);
                    return diff.signum() == 0 ? "✓" : (diff.signum() > 0 ? "+" : "") + fmt(diff);
            }
        }
    }

    private final class PosCells extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(t, v, sel, focus, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(6), 0, ModernTheme.px(6)));
            setHorizontalAlignment(col >= 3 ? SwingConstants.RIGHT : SwingConstants.LEFT);
            Pos p = positions.get(row);
            setFont(t.getFont().deriveFont(col == 4 ? Font.BOLD : Font.PLAIN));
            if (!sel) {
                setForeground(p.sub == null ? Applets.DANGER : col == 5 && "✓".equals(v) ? GREEN
                        : col == 5 && v != null && !String.valueOf(v).isEmpty() ? new Color(0xd9, 0x8c, 0x1f)
                        : p.lines == 0 && col > 0 ? ModernTheme.muted() : t.getForeground());
            }
            return this;
        }
    }

    private final class LineModel extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        final List<Measurement> rows = new ArrayList<Measurement>();

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 4;
        }

        @Override
        public String getColumnName(int c) {
            return yabs.tr(new String[]{"meas.col.date", "meas.col.place", "meas.col.formula", "meas.col.qty"}[c]);
        }

        @Override
        public boolean isCellEditable(int row, int c) {
            return c == 1 || c == 2;
        }

        @Override
        public Object getValueAt(int row, int c) {
            Measurement m = rows.get(row);
            switch (c) {
                case 0:
                    return m.workDate;
                case 1:
                    return m.description;
                case 2:
                    return m.formula;
                default:
                    return fmt(m.computedQty) + " " + m.unit;
            }
        }

        @Override
        public void setValueAt(Object value, int row, int c) {
            Measurement m = rows.get(row);
            String v = value == null ? "" : value.toString().trim();
            if (c == 2) {
                try {
                    m.computedQty = MeasurementEvaluator.evaluate(v);
                    m.formula = v;
                } catch (Exception e) {
                    yabs.error(yabs.tr("meas.formula.invalid", e.getMessage()));
                    return;
                }
            } else {
                m.description = v;
            }
            try {
                HandwerkStore.saveMeasurement(HandwerkStore.connection(), m);
            } catch (Exception e) {
                Log.Debug(MeasurementDialog.class, e);
                yabs.error(e.getMessage());
            }
            SwingUtilities.invokeLater(() -> reload(-1));
        }
    }

    private final class LineCells extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(t, v, sel, focus, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(6), 0, ModernTheme.px(6)));
            setHorizontalAlignment(col == 3 ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setFont(t.getFont().deriveFont(col == 3 ? Font.BOLD : col == 2 ? Font.PLAIN : Font.PLAIN));
            if (!sel) {
                setForeground(col == 0 ? ModernTheme.muted() : t.getForeground());
            }
            return this;
        }
    }
}
