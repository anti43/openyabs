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
package org.openyabs.gobd;

import static org.openyabs.gobd.GobdUtil.fmtDate;
import static org.openyabs.gobd.GobdUtil.fmtDec;
import static org.openyabs.gobd.GobdUtil.fmtTime;
import static org.openyabs.gobd.GobdUtil.str;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import mpv5.ui.modern.ModernTheme;

/**
 * The Z1 auditor view (read only, § 147 Abs. 6 AO), SAF-T / Z3 period export,
 * and the Euro-Compliance & GoBD settings page.
 */
final class Pages {

    private final Gobd g;

    Pages(Gobd g) {
        this.g = g;
    }

    private static DefaultTableModel model(String... cols) {
        return new DefaultTableModel(cols, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private static JScrollPane scroll(JTable t) {
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        return sp;
    }

    private JTable table(DefaultTableModel model, final int archiveCol) {
        JTable t = new JTable(model) {
            private static final long serialVersionUID = 1L;

            @Override
            public String getToolTipText(MouseEvent e) {
                int v = rowAtPoint(e.getPoint());
                if (v >= 0 && archiveCol >= 0) {
                    Object p = getModel().getValueAt(convertRowIndexToModel(v), archiveCol);
                    if (p != null && !p.toString().trim().isEmpty()) {
                        return g.tr("pages.tooltip.dblClick", p);
                    }
                }
                return super.getToolTipText(e);
            }
        };
        ModernTheme.style(t);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.setAutoCreateRowSorter(true);
        if (archiveCol >= 0 && archiveCol < t.getColumnModel().getColumnCount()) {
            //the path stays in the model, hidden
            TableColumn c = t.getColumnModel().getColumn(archiveCol);
            c.setMinWidth(0);
            c.setMaxWidth(0);
            c.setPreferredWidth(0);
            t.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2 && t.getSelectedRow() >= 0) {
                        openSelected(t, archiveCol);
                    }
                }
            });
        }
        return t;
    }

    private void openSelected(JTable t, int archiveCol) {
        int v = t.getSelectedRow();
        if (v < 0) {
            g.popup(g.tr("pages.popup.selectRow"));
            return;
        }
        g.openArchived(str(t.getModel().getValueAt(t.convertRowIndexToModel(v), archiveCol)));
    }

    /**
     * Writes the complete audit log as a text file in the background, logs
     * it and opens it (the program of the system for .txt files)
     */
    void exportAuditLog() {
        Audit audit = new Audit(g);
        g.yabs.background(() -> {
            try {
                return audit.exportAuditLogText();
            } catch (Exception e) {
                throw new IllegalStateException(g.tr("error.exportFailed", e.getMessage()), e);
            }
        }, file -> {
            try {
                g.logAudit("EXPORT", 0L, "AUDIT_LOG_EXPORTED", null, file.getFileName().toString(), null,
                        g.tr("audit.check.auditLogExported", file));
            } catch (RuntimeException e) {
                g.error(g.tr("error.auditExportLogFailed", e.getMessage()));
            }
            g.status(g.tr("audit.check.auditLogExported", file));
            g.yabs.openFile(file.toFile());
        });
    }

    /**
     * @return the Z1 auditor view: invoices, income, expenses with receipts,
     * audit log, per year or custom SAF-T / Z3 period
     */
    JComponent auditorView() {
        final String allYears = g.tr("pages.allYears");
        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        root.setOpaque(false);
        JComboBox<String> yearCombo = new JComboBox<String>(new String[]{allYears});
        ModernTheme.roomyCombo(yearCombo);
        int curYear = LocalDate.now().getYear();
        JTextField fromField = new JTextField(curYear + "-01-01", 9);
        JTextField toField = new JTextField(curYear + "-12-31", 9);
        JButton exportZipBtn = new JButton(g.tr("pages.auditor.exportZip"));
        JButton openSel = new JButton(g.tr("pages.auditor.openOrig"));
        openSel.setToolTipText(g.tr("pages.auditor.openOrigTip"));
        JButton auditText = new JButton(g.tr("pages.auditor.auditText"));
        auditText.setToolTipText(g.tr("pages.auditor.auditTextTip"));
        auditText.addActionListener(e -> exportAuditLog());

        exportZipBtn.addActionListener(e -> {
            String fTxt = fromField.getText().trim();
            String tTxt = toField.getText().trim();
            LocalDate fromDate;
            LocalDate toDate;
            try {
                fromDate = LocalDate.parse(fTxt);
                toDate = LocalDate.parse(tTxt);
            } catch (Exception ex) {
                g.error(g.tr("dialog.exportZ3.invalidDate", fTxt, tTxt));
                return;
            }
            if (fromDate.isAfter(toDate)) {
                g.error(g.tr("dialog.exportZ3.invalidDate", fromDate.toString(), toDate.toString()));
                return;
            }
            Audit audit = new Audit(g);
            exportZipBtn.setEnabled(false);
            g.yabs.background(() -> {
                try {
                    return audit.exportAuditArchive(fromDate, toDate);
                } catch (Exception ex) {
                    g.yabs.ui(() -> exportZipBtn.setEnabled(true));
                    throw new IllegalStateException(g.tr("error.exportFailed", ex.getMessage()), ex);
                }
            }, zip -> {
                exportZipBtn.setEnabled(true);
                g.logAudit("EXPORT", toDate.getYear(), "Z3_EXPORTED", fromDate + ".." + toDate, zip.getFileName().toString(), null,
                        g.tr("audit.msg.z3Exported", zip.getFileName()));
                g.popup(g.tr("pages.export.success", zip));
                g.yabs.openFile(zip.getParent().toFile());
            });
        });

        JPanel top = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
        top.setOpaque(false);
        JPanel period = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        period.setOpaque(false);
        period.add(ModernTheme.fieldLabel(g.tr("pages.auditor.period")));
        period.add(yearCombo);
        period.add(ModernTheme.fieldLabel(g.tr("pages.auditor.from")));
        period.add(fromField);
        period.add(ModernTheme.fieldLabel(g.tr("pages.auditor.to")));
        period.add(toField);
        top.add(period, BorderLayout.WEST);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        controls.setOpaque(false);
        controls.add(exportZipBtn);
        controls.add(openSel);
        controls.add(auditText);
        top.add(controls, BorderLayout.EAST);

        DefaultTableModel inv = model(g.tr("pages.col.id"), g.tr("pages.col.docNum"), g.tr("pages.col.status"),
                g.tr("pages.col.finalizedAt"), g.tr("pages.col.user"), g.tr("pages.col.format"),
                g.tr("pages.col.sha256"), g.tr("pages.col.stornoRef"), g.tr("pages.col.archivePath"));
        DefaultTableModel inc = model(g.tr("pages.col.revId"), g.tr("pages.col.docNum"), g.tr("pages.col.status"),
                g.tr("pages.col.importedAt"), g.tr("pages.col.user"), g.tr("pages.col.origFile"),
                g.tr("pages.col.format"), g.tr("pages.col.fileSha"), g.tr("pages.col.chainHash"), g.tr("pages.col.archivePath"));
        DefaultTableModel exp = model(g.tr("pages.col.expId"), g.tr("pages.col.docNum"), g.tr("pages.col.description"),
                g.tr("pages.col.date"), g.tr("pages.col.grossEur"), g.tr("pages.col.receiptStatus"),
                g.tr("pages.col.origFile"), g.tr("pages.col.sha256"), g.tr("pages.col.archivePath"));
        DefaultTableModel aud = model(g.tr("pages.col.id"), g.tr("pages.col.timestamp"), g.tr("pages.col.user"),
                g.tr("pages.col.entityType"), g.tr("pages.col.entityId"), g.tr("pages.col.action"),
                g.tr("pages.col.oldValue"), g.tr("pages.col.newValue"), g.tr("pages.col.details"));
        JTable invT = table(inv, 8);
        JTable incT = table(inc, 9);
        JTable expT = table(exp, 8);
        JTable audT = table(aud, -1);
        final String missingLabel = g.tr("pages.auditor.receiptMissing");
        final String okLabel = g.tr("pages.auditor.receiptOk");
        //missing receipts (GoBD Rz. 61-64, no booking without receipt) stand out
        expT.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable tbl, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(tbl, value, isSelected, hasFocus, row, column);
                if (!isSelected) {
                    boolean missing = str(tbl.getModel().getValueAt(tbl.convertRowIndexToModel(row), 5)).equals(missingLabel);
                    boolean dark = ModernTheme.isDark();
                    c.setBackground(missing ? (dark ? new Color(80, 60, 20) : new Color(254, 243, 199)) : tbl.getBackground());
                    c.setForeground(missing ? (dark ? new Color(253, 211, 130) : new Color(146, 64, 14)) : tbl.getForeground());
                }
                return c;
            }
        });
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(g.tr("pages.auditor.tab.invoices"), scroll(invT));
        tabs.addTab(g.tr("pages.auditor.tab.income"), scroll(incT));
        tabs.addTab(g.tr("pages.auditor.tab.expenses"), scroll(expT));
        tabs.addTab(g.tr("pages.auditor.tab.audit"), scroll(audT));
        tabs.addChangeListener(e -> openSel.setEnabled(tabs.getSelectedIndex() <= 2));
        openSel.addActionListener(e -> {
            int i = tabs.getSelectedIndex();
            if (i == 0) {
                openSelected(invT, 8);
            } else if (i == 1) {
                openSelected(incT, 9);
            } else if (i == 2) {
                openSelected(expT, 8);
            }
        });

        final boolean[] updatingYears = {false};
        Runnable reload = () -> {
            String selectedYear = str(yearCombo.getSelectedItem()).trim();
            boolean byYear = !selectedYear.isEmpty() && !selectedYear.equals(allYears);
            java.util.List<Object[]> invList = new java.util.ArrayList<Object[]>(java.util.Arrays.asList(
                    g.rows("SELECT document_id, document_number, status, finalized_at, finalized_by, artifact_format, sha256_hash,"
                            + " cancels_document_id, archive_path, finalized_at FROM gobd_document_lock ORDER BY COALESCE(chain_seq, document_id) DESC, finalized_at DESC")));
            for (Object[] s : g.rows("SELECT s.entity_id, i.cnumber, s.sealed_in, z.sealed_at, z.sealed_by, s.record_hash, i.dateadded"
                    + " FROM gobd_seal_state s JOIN items i ON i.ids = s.entity_id LEFT JOIN gobd_seal z ON z.chain_seq = s.sealed_in"
                    + " WHERE s.entity_type = 'INVOICE' AND s.sealed_in IS NOT NULL"
                    + " AND NOT EXISTS (SELECT 1 FROM gobd_document_lock l WHERE l.document_id = s.entity_id)"
                    + " ORDER BY s.entity_id DESC")) {
                invList.add(new Object[]{s[0], s[1], g.tr("pages.auditor.sealedStatus", s[2]), s[3], s[4], "", str(s[5]).trim(), "", "",
                    s[6] != null ? s[6] : s[3]});
            }
            Object[][] invRows = invList.toArray(new Object[0][]);
            Object[][] incRows = g.rows("SELECT revenue_id, document_number, status, imported_at, imported_by, original_name, artifact_format,"
                    + " file_sha256, chain_hash, archive_path FROM gobd_income_lock ORDER BY chain_seq DESC, imported_at DESC");
            Object[][] expRows = g.rows("SELECT e.ids, e.cnumber, e.description, e.dateadded, e.brutvalue, r.originalname, r.sha256, r.archivepath"
                    + " FROM expenses e LEFT JOIN expense_receipts r ON e.ids = r.expensesids WHERE COALESCE(e.invisible, 0) = 0 ORDER BY e.ids DESC");
            Object[][] audRows = g.rows("SELECT id, created_at, user_id, entity_type, entity_id, action, old_value, new_value, details"
                    + " FROM gobd_audit_log ORDER BY id DESC");
            Set<String> years = new TreeSet<String>(Collections.reverseOrder());
            Consumer<Object> year = o -> {
                String s = fmtDate(o);
                if (s.length() >= 4 && GobdUtil.isInteger(s.substring(0, 4))) {
                    years.add(s.substring(0, 4));
                }
            };
            for (Object[] r : invRows) {
                year.accept(r[9]);
            }
            for (Object[] r : incRows) {
                year.accept(r[3]);
            }
            for (Object[] r : expRows) {
                year.accept(r[3]);
            }
            for (Object[] r : audRows) {
                year.accept(r[1]);
            }
            updatingYears[0] = true;
            try {
                yearCombo.removeAllItems();
                yearCombo.addItem(allYears);
                for (String y : years) {
                    yearCombo.addItem(y);
                }
                if (byYear && years.contains(selectedYear)) {
                    yearCombo.setSelectedItem(selectedYear);
                } else {
                    yearCombo.setSelectedItem(allYears);
                    byYear = false;
                }
            } finally {
                updatingYears[0] = false;
            }
            final boolean f = byYear;
            //the cancelled document by its number, not its internal id
            java.util.Map<String, String> numbers = new java.util.HashMap<String, String>();
            for (Object[] r : invRows) {
                numbers.put(str(r[0]).trim(), str(r[1]));
            }
            inv.setRowCount(0);
            for (Object[] r : invRows) {
                if (!f || fmtDate(r[9]).startsWith(selectedYear)) {
                    String cancels = r[7] == null ? "" : str(r[7]).trim();
                    if (!cancels.isEmpty() && numbers.containsKey(cancels)) {
                        cancels = numbers.get(cancels);
                    }
                    inv.addRow(new Object[]{r[0], r[1], r[2], fmtTime(r[3]), r[4], r[5], r[6], cancels, r[8] == null ? "" : r[8]});
                }
            }
            inc.setRowCount(0);
            for (Object[] r : incRows) {
                if (!f || fmtDate(r[3]).startsWith(selectedYear)) {
                    inc.addRow(new Object[]{r[0], r[1], r[2], fmtTime(r[3]), r[4], r[5], r[6], r[7], r[8], r[9] == null ? "" : r[9]});
                }
            }
            exp.setRowCount(0);
            int missing = 0;
            for (Object[] r : expRows) {
                if (!f || fmtDate(r[3]).startsWith(selectedYear)) {
                    String orig = str(r[5]).trim();
                    String arch = str(r[7]).trim();
                    boolean has = !orig.isEmpty() && !arch.isEmpty();
                    if (!has) {
                        missing++;
                    }
                    exp.addRow(new Object[]{r[0], str(r[1]), str(r[2]), fmtDate(r[3]), fmtDec(r[4]), has ? okLabel : missingLabel,
                        orig, str(r[6]).trim(), arch});
                }
            }
            aud.setRowCount(0);
            for (Object[] r : audRows) {
                if (!f || fmtDate(r[1]).startsWith(selectedYear)) {
                    aud.addRow(new Object[]{r[0], fmtTime(r[1]), r[2], r[3], r[4], r[5], str(r[6]), str(r[7]), str(r[8])});
                }
            }
            tabs.setTitleAt(0, g.tr("pages.auditor.tab.invoices") + " (" + inv.getRowCount() + ")");
            tabs.setTitleAt(1, g.tr("pages.auditor.tab.income") + " (" + inc.getRowCount() + ")");
            tabs.setTitleAt(2, g.tr("pages.auditor.tab.expenses") + " (" + exp.getRowCount()
                    + (missing > 0 ? g.tr("pages.auditor.missingReceiptsHint", missing) : "") + ")");
            tabs.setTitleAt(3, g.tr("pages.auditor.tab.audit") + " (" + aud.getRowCount() + ")");
        };
        yearCombo.addActionListener(e -> {
            if (!updatingYears[0]) {
                String y = str(yearCombo.getSelectedItem()).trim();
                if (GobdUtil.isInteger(y)) {
                    fromField.setText(y + "-01-01");
                    toField.setText(y + "-12-31");
                }
                reload.run();
            }
        });
        reload.run();
        root.add(top, BorderLayout.NORTH);
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    // ---------------------------------------------------------------- settings
    /**
     * A folder field with "..." and "Save"
     */
    private JPanel folderRow(JTextField field, String chooserTitle, Consumer<String> save, Component parent) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.add(field, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        JButton browse = new JButton("...");
        browse.setToolTipText(chooserTitle);
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(field.getText());
            chooser.setDialogTitle(chooserTitle);
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            chooser.setAcceptAllFileFilterUsed(false);
            if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
                save.accept(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        JButton saveB = new JButton(g.tr("pages.settings.saveBtn"));
        saveB.addActionListener(e -> save.accept(field.getText()));
        buttons.add(browse);
        buttons.add(saveB);
        row.add(buttons, BorderLayout.EAST);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, (int) row.getPreferredSize().getHeight()));
        return row;
    }

    /**
     * @return the settings: Euro-Compliance (EN 16931 &amp; retention policy),
     * automatic finalizing, archive folder, and inventory baseline seal
     */
    JComponent settingsPage() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

        JComboBox<String> countryCombo = new JComboBox<>(RetentionPolicy.supportedCountries().toArray(new String[0]));
        countryCombo.setSelectedItem(g.countryCode());
        ModernTheme.roomyCombo(countryCombo);
        countryCombo.setRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                String label = RetentionPolicy.countryDisplayLabel(g.yabs, str(value));
                return super.getListCellRendererComponent(list, label, index, isSelected, cellHasFocus);
            }
        });

        JSpinner retentionSpinner = new JSpinner(new SpinnerNumberModel(
                g.retentionYears(), RetentionPolicy.MIN_YEARS, RetentionPolicy.MAX_YEARS, 1));
        JCheckBox euroEn16931 = new JCheckBox(g.tr("pages.settings.euroEn16931"), g.euroEn16931CrossBorder());
        euroEn16931.setOpaque(false);
        JCheckBox strictAll = new JCheckBox(g.tr("pages.settings.strictAll"), g.strictEn16931All());
        strictAll.setOpaque(false);

        JComboBox<EuroCompliance.EuroFormat> formatCombo = new JComboBox<>(EuroCompliance.EuroFormat.values());
        formatCombo.setSelectedItem(g.euroFormat());
        ModernTheme.roomyCombo(formatCombo);
        formatCombo.setRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                String label = value instanceof EuroCompliance.EuroFormat ef ? ef.displayLabel(g.yabs) : str(value);
                return super.getListCellRendererComponent(list, label, index, isSelected, cellHasFocus);
            }
        });

        final boolean[] syncingRetention = {false};
        Runnable notifySaved = () -> {
            String code = str(countryCombo.getSelectedItem());
            int yrs = ((Number) retentionSpinner.getValue()).intValue();
            Object fmtObj = formatCombo.getSelectedItem();
            String fmtName = fmtObj instanceof EuroCompliance.EuroFormat ef ? ef.settingValue() : str(fmtObj);
            g.status(g.tr("pages.settings.saved", code, yrs, fmtName));
        };

        countryCombo.addActionListener(e -> {
            String code = RetentionPolicy.normalizeCountry(str(countryCombo.getSelectedItem()));
            int defYrs = RetentionPolicy.defaultYearsForCountry(code);
            g.yabs.settings().set(Gobd.S_COUNTRY, code);
            g.yabs.settings().set(Gobd.S_RETENTION_YEARS, String.valueOf(defYrs));
            syncingRetention[0] = true;
            try {
                retentionSpinner.setValue(defYrs);
            } finally {
                syncingRetention[0] = false;
            }
            notifySaved.run();
        });
        retentionSpinner.addChangeListener(e -> {
            if (!syncingRetention[0]) {
                int yrs = RetentionPolicy.clampYears(((Number) retentionSpinner.getValue()).intValue());
                g.yabs.settings().set(Gobd.S_RETENTION_YEARS, String.valueOf(yrs));
                notifySaved.run();
            }
        });
        euroEn16931.addActionListener(e -> {
            g.yabs.settings().setBoolean(Gobd.S_EURO_EN16931, euroEn16931.isSelected());
            notifySaved.run();
        });
        strictAll.addActionListener(e -> {
            g.yabs.settings().setBoolean(Gobd.S_STRICT_EN16931_ALL, strictAll.isSelected());
            notifySaved.run();
        });
        formatCombo.addActionListener(e -> {
            Object sel = formatCombo.getSelectedItem();
            if (sel instanceof EuroCompliance.EuroFormat ef) {
                g.yabs.settings().set(Gobd.S_EURO_FORMAT, ef.settingValue());
                notifySaved.run();
            }
        });

        JLabel countryNote = new JLabel(g.tr("pages.settings.countryNote"));
        countryNote.setFont(ModernTheme.font(-1, Font.PLAIN));
        countryNote.setForeground(ModernTheme.muted());

        JCheckBox autoLock = new JCheckBox(g.tr("pages.settings.autoLock"),
                g.yabs.settings().getBoolean(Gobd.S_AUTOLOCK, true));
        autoLock.setAlignmentX(Component.LEFT_ALIGNMENT);
        autoLock.setOpaque(false);
        autoLock.addActionListener(e -> {
            g.yabs.settings().setBoolean(Gobd.S_AUTOLOCK, autoLock.isSelected());
            notifySaved.run();
        });

        JTextField archive = new JTextField(g.archiveRoot().toAbsolutePath().toString(), 30);
        JPanel archiveRow = folderRow(archive, g.tr("pages.settings.browseTitle"), s -> {
            try {
                Path p = Paths.get(s.trim()).toAbsolutePath();
                Files.createDirectories(p);
                g.yabs.settings().set(Gobd.S_ARCHIVE, p.toString());
                archive.setText(p.toString());
                g.logAudit("SETTINGS", 0L, "ARCHIVE_PATH_CHANGED", null, p.toString(), null, "GoBD archive path changed");
                g.popup(g.tr("pages.settings.archiveSaved", p));
            } catch (Exception ex) {
                g.error(g.tr("pages.settings.archiveInvalid", ex.getMessage()));
            }
        }, panel);
        archiveRow.setOpaque(false);
        for (java.awt.Component c : archiveRow.getComponents()) {
            if (c instanceof JPanel) {
                ((JPanel) c).setOpaque(false);
            }
        }

        mpv5.ui.modern.SetupPage page = new mpv5.ui.modern.SetupPage(
                g.tr("settings.title"),
                g.tr("settings.desc"));
        page.card(new mpv5.ui.modern.Card(g.tr("pages.settings.card.compliance"))
                .row(mpv5.ui.modern.Card.field(g.tr("pages.settings.country"), countryCombo, 1.3),
                        mpv5.ui.modern.Card.field(g.tr("pages.settings.retentionYears"), retentionSpinner, 0.7))
                .addFull(countryNote)
                .addFull(euroEn16931)
                .addFull(strictAll)
                .row(mpv5.ui.modern.Card.field(g.tr("pages.settings.euroFormat"), formatCombo)));
        page.card(new mpv5.ui.modern.Card(g.tr("pages.settings.card.lockArchive"))
                .addFull(autoLock)
                .section(g.tr("pages.settings.archiveLabel"))
                .addFull(archiveRow));
        if (Gobd.serverDatabase()) {
            //several YaBS on one database: one archive for all
            page.note(g.tr("pages.settings.sharedArchive"));
        }

        JButton sealPrimary = new mpv5.ui.modern.PrimaryButton(g.tr("pages.settings.sealNowBtn"), null);
        sealPrimary.setToolTipText(g.tr("pages.settings.sealDesc"));
        sealPrimary.addActionListener(e -> g.yabs.background(() -> {
            try {
                return g.inventory.seal("MANUAL");
            } catch (Exception ex) {
                throw new IllegalStateException(g.tr("error.sealFailed", ex.getMessage()), ex);
            }
        }, r -> {
            if (r.suspicious()) {
                g.error(r.message());
            } else {
                g.popup(r.message());
            }
        }));
        page.action(g.tr("pages.settings.sealCard"), sealPrimary, g.tr("pages.settings.sealBtn"), g.tr("pages.settings.sealDesc"));
        page.note(g.tr("pages.settings.incomeNote"));
        return page.build(null);
    }
}
