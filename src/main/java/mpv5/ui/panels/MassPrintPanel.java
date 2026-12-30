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
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseSearch;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryHandler;
import mpv5.db.common.ReturnValue;
import mpv5.db.objects.Contact;
import mpv5.db.objects.MailMessage;
import mpv5.db.objects.MassprintRules;
import mpv5.db.objects.Template;
import mpv5.db.objects.User;
import mpv5.globals.Constants;
import mpv5.globals.Messages;
import mpv5.handler.TemplateHandler;
import mpv5.logging.Log;
import mpv5.ui.beans.DateChooser;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.usermanagement.MPSecurityManager;
import mpv5.utils.date.DateConverter;
import mpv5.utils.export.Export;
import mpv5.utils.export.ExportProgress;
import mpv5.utils.export.ODTFile2;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.files.LastDirectory;
import mpv5.utils.print.PrintJob2;

/**
 * Modern serial-letter / mass-print panel.
 * <p>
 * Selects recipients (all contacts or via {@link MassprintRules} SQL filters
 * plus instant search), chooses a {@link Constants#TYPE_MASSPRINT} template (or
 * an external {@code .odt} file), fills {@code massprint.*} fields and exports
 * a preview, a merged PDF, individual PDFs per contact, or sends the merged
 * document straight to the printer.
 */
public class MassPrintPanel extends JPanel {

    private static final long serialVersionUID = 2L;
    private static MassPrintPanel me;

    private final ContactTableModel contactModel = new ContactTableModel();
    private final JTable contactTable = new JTable(contactModel);
    private final TableRowSorter<ContactTableModel> sorter = new TableRowSorter<ContactTableModel>(contactModel);
    private final JComboBox<RuleItem> ruleBox = new JComboBox<RuleItem>();
    private final JTextField searchField = ModernTheme.roomy(new JTextField(16));
    private final JLabel selectionLabel = new JLabel(" ");

    private final JComboBox<TemplateItem> templateBox = new JComboBox<TemplateItem>();
    private final JComboBox<String> messageBox = new JComboBox<String>();
    private final JTextField subjectField = ModernTheme.roomy(new JTextField());
    private final DateChooser dateChooser = new DateChooser();
    private final JTextArea contentArea = new JTextArea();

    private final JButton previewBtn;
    private final JButton mergedPdfBtn;
    private final JButton splitPdfBtn;
    private final JButton printBtn;

    private final Timer searchTimer = new Timer(180, e -> applySearchFilter());
    private boolean updatingRules;

    /**
     * Singleton instance refreshed whenever the tab is opened.
     *
     * @return the shared {@link MassPrintPanel}
     */
    public static MassPrintPanel instanceOf() {
        if (me == null) {
            me = new MassPrintPanel();
        }
        me.reloadAll();
        return me;
    }

    public MassPrintPanel() {
        super(new BorderLayout(ModernTheme.px(12), ModernTheme.px(12)));
        setName("MassPrintPanel");
        setBackground(ModernTheme.background());
        setBorder(ModernTheme.padding(12, 14));

        previewBtn = ModernTheme.actionButton(new JButton(Messages.ACTION_PREVIEW.toString()), null);
        mergedPdfBtn = ModernTheme.actionButton(new JButton(pdfMergedLabel()), null);
        splitPdfBtn = ModernTheme.actionButton(new JButton(pdfSplitLabel()), null);
        printBtn = new PrimaryButton(bundleOr("MassPrintPanel.jButton1.text", "Print"), null);

        add(buildHeader(), BorderLayout.NORTH);
        add(buildBody(), BorderLayout.CENTER);
        registerShortcuts();
        updateSelectionStatus();
    }

    private void registerShortcuts() {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PREVIEW, "massprint.preview"); //NOI18N
        getActionMap().put("massprint.preview", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (previewBtn.isEnabled()) {
                    runPreview();
                }
            }
        });
    }

    private JComponent buildHeader() {
        JLabel title = new JLabel(Messages.MASSPRINT.toString());
        title.setFont(ModernTheme.font(9, Font.BOLD));
        selectionLabel.setForeground(ModernTheme.muted());

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(10), 0));
        left.setOpaque(false);
        left.add(title);
        left.add(selectionLabel);

        previewBtn.addActionListener(e -> runPreview());
        mergedPdfBtn.addActionListener(e -> runMergedPdf());
        splitPdfBtn.addActionListener(e -> runSplitPdfs());
        printBtn.addActionListener(e -> runPrint());

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        right.setOpaque(false);
        right.add(previewBtn);
        right.add(mergedPdfBtn);
        right.add(splitPdfBtn);
        right.add(printBtn);

        JPanel bar = new JPanel(new BorderLayout(ModernTheme.px(12), 0));
        bar.setOpaque(false);
        bar.add(left, BorderLayout.WEST);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    private JComponent buildBody() {
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, buildRecipientsCard(), buildLetterCard());
        split.setOpaque(false);
        split.setBorder(null);
        split.setResizeWeight(0.36);
        split.setDividerLocation(ModernTheme.px(360));
        split.setContinuousLayout(true);
        return split;
    }

    private JComponent buildRecipientsCard() {
        Card card = new Card(bundleOr("MassPrintPanel.jPanel1.border.title_1", "Contacts"));

        ModernTheme.roomyCombo(ruleBox);
        ruleBox.addActionListener(e -> {
            if (!updatingRules) {
                loadContactsForSelectedRule();
            }
        });
        card.row(Card.field(Messages.MASSPRINT_FILTER.toString(), ruleBox));

        searchField.putClientProperty("JTextField.placeholderText", Messages.SEARCH_CONTACT.toString());
        searchTimer.setRepeats(false);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                searchTimer.restart();
            }
        });

        JButton selectAll = ModernTheme.actionButton(new JButton(isGerman() ? "Alle" : "All"), null);
        selectAll.addActionListener(e -> setVisibleSelected(true));
        JButton selectNone = ModernTheme.actionButton(new JButton(isGerman() ? "Keine" : "None"), null);
        selectNone.addActionListener(e -> setVisibleSelected(false));

        JPanel filterTools = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        filterTools.setOpaque(false);
        filterTools.add(searchField, BorderLayout.CENTER);
        JPanel selBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(4), 0));
        selBtns.setOpaque(false);
        selBtns.add(selectAll);
        selBtns.add(selectNone);
        filterTools.add(selBtns, BorderLayout.EAST);
        card.addFull(filterTools);

        ModernTheme.style(contactTable);
        contactTable.setRowSorter(sorter);
        contactTable.getTableHeader().setReorderingAllowed(false);
        contactTable.getColumnModel().getColumn(0).setMaxWidth(ModernTheme.px(36));
        contactTable.getColumnModel().getColumn(0).setPreferredWidth(ModernTheme.px(36));
        contactTable.getColumnModel().getColumn(1).setPreferredWidth(ModernTheme.px(90));
        contactTable.getColumnModel().getColumn(2).setPreferredWidth(ModernTheme.px(210));
        contactModel.addTableModelListener(e -> updateSelectionStatus());

        JScrollPane sp = new JScrollPane(contactTable);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        card.addFull(sp, 1);
        return card;
    }

    private JComponent buildLetterCard() {
        Card card = new Card(Messages.TYPE_MASSPRINT.toString());

        ModernTheme.roomyCombo(templateBox);
        templateBox.setRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof TemplateItem) {
                    setText(((TemplateItem) value).displayName());
                }
                return this;
            }
        });

        JButton chooseFileBtn = ModernTheme.actionButton(new JButton(isGerman() ? ".odt wählen…" : "Choose .odt…"), null);
        chooseFileBtn.addActionListener(e -> chooseExternalTemplate());
        JButton refreshBtn = ModernTheme.actionButton(new JButton(isGerman() ? "Aktualisieren" : "Refresh"), null);
        refreshBtn.addActionListener(e -> reloadAll());

        JPanel tplRow = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        tplRow.setOpaque(false);
        tplRow.add(templateBox, BorderLayout.CENTER);
        JPanel tplBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(4), 0));
        tplBtns.setOpaque(false);
        tplBtns.add(chooseFileBtn);
        tplBtns.add(refreshBtn);
        tplRow.add(tplBtns, BorderLayout.EAST);

        card.row(Card.field(bundleOr("MassPrintPanel.jLabel6.text", "Print-Template"), tplRow));

        dateChooser.setPreferredSize(new Dimension(ModernTheme.px(150), ModernTheme.px(30)));
        card.row(
                Card.field(isGerman() ? "Betreff (<massprint.cname>)" : "Subject (<massprint.cname>)", subjectField, 1.0),
                Card.field(Messages.LIST_COL_DATE.toString(), dateChooser, 0.0)
        );

        ModernTheme.roomyCombo(messageBox);
        JButton insertMsgBtn = ModernTheme.actionButton(new JButton(isGerman() ? "Einfügen" : "Insert"), null);
        insertMsgBtn.addActionListener(e -> insertSelectedMessageTemplate());
        JPanel msgRow = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        msgRow.setOpaque(false);
        msgRow.add(messageBox, BorderLayout.CENTER);
        msgRow.add(insertMsgBtn, BorderLayout.EAST);
        card.row(Card.field(bundleOr("MassPrintPanel.jLabel7.text", "Message-Template"), msgRow));

        contentArea.setLineWrap(true);
        contentArea.setWrapStyleWord(true);
        contentArea.setFont(ModernTheme.font(0, Font.PLAIN));
        contentArea.setBorder(ModernTheme.padding(8, 10));
        JScrollPane contentScroll = new JScrollPane(contentArea);
        contentScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        card.addFull(contentScroll, 1);

        JLabel hint = new JLabel(isGerman()
                ? "Vorlagenfelder: <massprint.cname>, <massprint.dateadded>, <massprint.intro>, <massprint.gender>, <massprint.content>, <contact.*>, <companyinfo.*>"
                : "Template fields: <massprint.cname>, <massprint.dateadded>, <massprint.intro>, <massprint.gender>, <massprint.content>, <contact.*>, <companyinfo.*>");
        hint.setForeground(ModernTheme.muted());
        hint.setFont(ModernTheme.font(-1, Font.PLAIN));
        card.addFull(hint);

        return card;
    }

    // ------------------------------------------------------------------ data loading
    public void reloadAll() {
        final RuleItem prevRule = (RuleItem) ruleBox.getSelectedItem();
        final int ruleId = prevRule == null ? -1 : prevRule.id;
        Thread t = new Thread(() -> {
            List<RuleItem> rules = queryRules();
            List<ContactRow> contacts = queryContacts(ruleId, false);
            List<TemplateItem> templates = queryTemplates();
            List<String> messages = queryMessages();

            SwingUtilities.invokeLater(() -> {
                updatingRules = true;
                try {
                    DefaultComboBoxModel<RuleItem> rm = new DefaultComboBoxModel<RuleItem>();
                    for (RuleItem it : rules) {
                        rm.addElement(it);
                    }
                    ruleBox.setModel(rm);
                    if (prevRule != null) {
                        for (int i = 0; i < rm.getSize(); i++) {
                            if (rm.getElementAt(i).id == prevRule.id) {
                                ruleBox.setSelectedIndex(i);
                                break;
                            }
                        }
                    }
                } finally {
                    updatingRules = false;
                }

                contactModel.setRows(contacts);
                applySearchFilter();

                TemplateItem prevTpl = (TemplateItem) templateBox.getSelectedItem();
                DefaultComboBoxModel<TemplateItem> tm = new DefaultComboBoxModel<TemplateItem>();
                for (TemplateItem it : templates) {
                    tm.addElement(it);
                }
                if (prevTpl != null && prevTpl.externalFile != null && prevTpl.externalFile.isFile()) {
                    tm.addElement(prevTpl);
                }
                templateBox.setModel(tm);
                if (prevTpl != null) {
                    for (int i = 0; i < tm.getSize(); i++) {
                        if (tm.getElementAt(i).sameAs(prevTpl)) {
                            templateBox.setSelectedIndex(i);
                            break;
                        }
                    }
                }

                DefaultComboBoxModel<String> mm = new DefaultComboBoxModel<String>();
                for (String n : messages) {
                    mm.addElement(n);
                }
                messageBox.setModel(mm);
                updateSelectionStatus();
            });
        }, "massprint-reload");
        t.setDaemon(true);
        t.start();
    }

    private void loadContactsForSelectedRule() {
        final RuleItem rule = (RuleItem) ruleBox.getSelectedItem();
        final int ruleId = rule == null ? -1 : rule.id;
        Thread t = new Thread(() -> {
            List<ContactRow> loaded = queryContacts(ruleId, true);
            SwingUtilities.invokeLater(() -> {
                contactModel.setRows(loaded);
                applySearchFilter();
                updateSelectionStatus();
            });
        }, "massprint-contacts");
        t.setDaemon(true);
        t.start();
    }

    private static List<RuleItem> queryRules() {
        List<RuleItem> items = new ArrayList<RuleItem>();
        items.add(new RuleItem(-1, Messages.MASSPRINT_FILTER_ALL.toString()));
        try {
            Object[][] rows = QueryHandler.instanceOf().clone(Context.getMassprint()).select(Context.DETAILS_MASSPRINT, false);
            if (rows != null) {
                for (Object[] row : rows) {
                    if (row != null && row.length >= 2 && row[0] != null && row[1] != null) {
                        items.add(new RuleItem(Integer.parseInt(row[0].toString()), row[1].toString()));
                    }
                }
            }
        } catch (NodataFoundException ex) {
            Log.Debug(MassPrintPanel.class, ex.getMessage());
        } catch (Exception ex) {
            Log.Debug(MassPrintPanel.class, ex);
        }
        return items;
    }

    private static List<ContactRow> queryContacts(int ruleId, boolean notifyOnError) {
        List<ContactRow> loaded = new ArrayList<ContactRow>();
        try {
            if (ruleId < 0) {
                Object[][] data = new DatabaseSearch(Context.getContact(), 10000)
                        .getValuesFor("ids, cnumber, cname", "cname", "", true);
                if (data != null) {
                    for (Object[] row : data) {
                        if (row != null && row.length >= 3 && row[0] != null) {
                            int id = Integer.parseInt(row[0].toString());
                            String num = row[1] == null ? "" : row[1].toString();
                            String name = row[2] == null ? "" : row[2].toString();
                            loaded.add(new ContactRow(id, num, name, false));
                        }
                    }
                }
            } else {
                MassprintRules mpr = (MassprintRules) DatabaseObject.getObject(Context.getMassprint(), ruleId);
                ReturnValue ret = QueryHandler.instanceOf().freeSelectQuery(mpr.__getContent(), MPSecurityManager.VIEW, null);
                int[] cols = resolveRuleColumns(ret.getFullColumnNames());
                if (cols[0] < 0) {
                    throw new IllegalStateException("Rule SQL must select contacts.ids (or ids).");
                }
                Object[][] data = ret.getData();
                LinkedHashMap<Integer, ContactRow> unique = new LinkedHashMap<Integer, ContactRow>();
                if (data != null) {
                    for (Object[] row : data) {
                        if (row == null || cols[0] >= row.length || row[cols[0]] == null) {
                            continue;
                        }
                        int id = Integer.parseInt(row[cols[0]].toString());
                        if (!unique.containsKey(id)) {
                            String name = cols[1] >= 0 && cols[1] < row.length && row[cols[1]] != null
                                    ? row[cols[1]].toString() : ("#" + id);
                            String num = cols[2] >= 0 && cols[2] < row.length && row[cols[2]] != null
                                    ? row[cols[2]].toString() : "";
                            unique.put(id, new ContactRow(id, num, name, false));
                        }
                    }
                }
                loaded.addAll(unique.values());
            }
        } catch (Exception ex) {
            Log.Debug(MassPrintPanel.class, ex);
            if (notifyOnError) {
                SwingUtilities.invokeLater(() -> Notificator.raiseNotification(ex.getMessage(), true));
            }
        }
        return loaded;
    }

    private static List<TemplateItem> queryTemplates() {
        List<TemplateItem> items = new ArrayList<TemplateItem>();
        try {
            long groupId = User.getCurrentUser() != null ? User.getCurrentUser().__getGroupsids() : 1L;
            Template[] tpls = TemplateHandler.getTemplatesForType(groupId, Constants.TYPE_MASSPRINT);
            if (tpls != null) {
                for (Template t : tpls) {
                    if (t != null) {
                        items.add(TemplateItem.fromDb(t));
                    }
                }
            }
        } catch (Exception ex) {
            Log.Debug(MassPrintPanel.class, ex);
        }
        return items;
    }

    private static List<String> queryMessages() {
        List<String> names = new ArrayList<String>();
        try {
            Object[][] data = new DatabaseSearch(Context.getMessage(), 500).getValuesFor("cname", "cname", "", true);
            if (data != null) {
                for (Object[] row : data) {
                    if (row != null && row.length > 0 && row[0] != null) {
                        names.add(row[0].toString());
                    }
                }
            }
        } catch (Exception ex) {
            Log.Debug(MassPrintPanel.class, ex);
        }
        return names;
    }

    private void chooseExternalTemplate() {
        JFileChooser fc = new JFileChooser(LastDirectory.get());
        fc.setFileFilter(new FileNameExtensionFilter("OpenDocument Text (*.odt)", "odt"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = fc.getSelectedFile();
        if (file == null || !file.isFile()) {
            return;
        }
        LastDirectory.set(file.getParentFile());
        TemplateItem item = TemplateItem.fromFile(file);
        DefaultComboBoxModel<TemplateItem> m = (DefaultComboBoxModel<TemplateItem>) templateBox.getModel();
        m.addElement(item);
        templateBox.setSelectedItem(item);
    }

    private void insertSelectedMessageTemplate() {
        Object sel = messageBox.getSelectedItem();
        if (sel == null) {
            return;
        }
        String name = sel.toString();
        try {
            MailMessage msg = (MailMessage) MailMessage.getObject(Context.getMessage(), name);
            String body = msg.__getDescription();
            if (body != null && !body.isEmpty()) {
                int pos = Math.max(0, Math.min(contentArea.getCaretPosition(), contentArea.getDocument().getLength()));
                contentArea.insert(body, pos);
                contentArea.requestFocusInWindow();
            }
        } catch (NodataFoundException ex) {
            Log.Debug(MassPrintPanel.class, ex);
        }
    }

    private void applySearchFilter() {
        final String q = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            sorter.setRowFilter(null);
        } else {
            sorter.setRowFilter(new RowFilter<ContactTableModel, Integer>() {
                @Override
                public boolean include(Entry<? extends ContactTableModel, ? extends Integer> entry) {
                    ContactRow row = contactModel.rows.get(entry.getIdentifier());
                    return row.number.toLowerCase(Locale.ROOT).contains(q)
                            || row.name.toLowerCase(Locale.ROOT).contains(q);
                }
            });
        }
        updateSelectionStatus();
    }

    private void setVisibleSelected(boolean selected) {
        for (int vr = 0; vr < contactTable.getRowCount(); vr++) {
            int mr = contactTable.convertRowIndexToModel(vr);
            contactModel.rows.get(mr).selected = selected;
        }
        contactModel.fireTableDataChanged();
        updateSelectionStatus();
    }

    private void updateSelectionStatus() {
        int total = contactModel.rows.size();
        int selected = contactModel.selectedIds().size();
        selectionLabel.setText(isGerman()
                ? selected + " / " + total + " ausgewählt"
                : selected + " / " + total + " selected");
        boolean hasSelection = selected > 0;
        previewBtn.setEnabled(hasSelection);
        mergedPdfBtn.setEnabled(hasSelection);
        splitPdfBtn.setEnabled(hasSelection);
        printBtn.setEnabled(hasSelection);
    }

    // ------------------------------------------------------------------ export / print actions
    private void runPreview() {
        List<Integer> ids = contactModel.selectedIds();
        TemplateItem tplItem = (TemplateItem) templateBox.getSelectedItem();
        if (!validateInputs(ids, tplItem)) {
            return;
        }
        final int firstId = ids.get(0);
        final String subject = subjectField.getText();
        final String content = contentArea.getText();
        final Date date = dateChooser.getDate();
        final String addedBy = currentUserName();

        ExportProgress.background(Messages.ACTION_PREVIEW.toString(), () -> {
            Template loaded = loadTemplateForMassPrint(tplItem);
            if (loaded == null) {
                throw new IllegalStateException(Messages.NO_TEMPLATE_DEFINDED.toString());
            }
            Contact contact = (Contact) Contact.getObject(Context.getContact(), firstId);
            HashMap<String, Object> fields = buildFields(contact, subject, content, date, addedBy);
            java.nio.file.Path pdf = renderContactPdf(loaded, contact, fields);
            if (pdf == null || !Files.isRegularFile(pdf)) {
                throw new IllegalStateException("PDF rendering failed.");
            }
            FileDirectoryHandler.open(pdf.toFile());
            return pdf.toFile();
        }, (pdf, failure) -> {
            if (failure != null) {
                Popup.error(failure);
            }
        });
    }

    private void runMergedPdf() {
        final List<Integer> ids = contactModel.selectedIds();
        final TemplateItem tplItem = (TemplateItem) templateBox.getSelectedItem();
        if (!validateInputs(ids, tplItem)) {
            return;
        }
        File baseDir = LastDirectory.configuredBaseDir();
        JFileChooser fc = new JFileChooser(baseDir != null ? baseDir : LastDirectory.get());
        fc.setSelectedFile(new File("massprint-" + java.time.LocalDate.now() + ".pdf"));
        fc.setFileFilter(new FileNameExtensionFilter("PDF (*.pdf)", "pdf"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File chosen = fc.getSelectedFile();
        if (chosen == null) {
            return;
        }
        if (!chosen.getName().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            chosen = new File(chosen.getParentFile(), chosen.getName() + ".pdf");
        }
        final File target = chosen;
        LastDirectory.set(target.getParentFile());

        final String subject = subjectField.getText();
        final String content = contentArea.getText();
        final Date date = dateChooser.getDate();
        final String addedBy = currentUserName();

        ExportProgress.background(Messages.MASSPRINT + " (" + ids.size() + ")", () -> {
            Template loaded = loadTemplateForMassPrint(tplItem);
            if (loaded == null) {
                throw new IllegalStateException(Messages.NO_TEMPLATE_DEFINDED.toString());
            }
            List<java.nio.file.Path> parts = renderAllPdfs(loaded, ids, subject, content, date, addedBy);
            if (parts.isEmpty()) {
                throw new IllegalStateException("No PDF pages were generated.");
            }
            java.nio.file.Path merged = null;
            try {
                ExportProgress.step(Messages.EXPORT_STEP_MERGE);
                merged = mergeTempPdfs(parts);
                if (merged == null || !Files.isRegularFile(merged)) {
                    throw new IllegalStateException("Merging PDFs failed.");
                }
                ExportProgress.step(Messages.EXPORT_STEP_SAVE);
                Files.copy(merged, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                FileDirectoryHandler.open(target);
                return target;
            } finally {
                deleteQuietly(merged);
                for (java.nio.file.Path p : parts) {
                    deleteQuietly(p);
                }
            }
        }, (saved, failure) -> {
            if (failure != null) {
                Popup.error(failure);
            } else if (saved != null) {
                Notificator.raiseNotification(ids.size() + " PDF " + Messages.SAVED, false);
            }
        });
    }

    private void runSplitPdfs() {
        final List<Integer> ids = contactModel.selectedIds();
        final TemplateItem tplItem = (TemplateItem) templateBox.getSelectedItem();
        if (!validateInputs(ids, tplItem)) {
            return;
        }
        File baseDir = LastDirectory.configuredBaseDir();
        JFileChooser fc = new JFileChooser(baseDir != null ? baseDir : LastDirectory.get());
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        final File targetDir = fc.getSelectedFile();
        if (targetDir == null) {
            return;
        }
        targetDir.mkdirs();
        LastDirectory.set(targetDir);
        final java.nio.file.Path targetRoot = targetDir.toPath().toAbsolutePath().normalize();

        final String subject = subjectField.getText();
        final String content = contentArea.getText();
        final Date date = dateChooser.getDate();
        final String addedBy = currentUserName();

        ExportProgress.background(Messages.MASSPRINT + " (" + ids.size() + ")", () -> {
            Template loaded = loadTemplateForMassPrint(tplItem);
            if (loaded == null) {
                throw new IllegalStateException(Messages.NO_TEMPLATE_DEFINDED.toString());
            }
            Set<String> usedNames = new HashSet<String>();
            int saved = 0;
            for (int i = 0; i < ids.size(); i++) {
                try {
                    Contact contact = (Contact) Contact.getObject(Context.getContact(), ids.get(i));
                    ExportProgress.step((i + 1) + "/" + ids.size() + " " + contact.__getCname());
                    HashMap<String, Object> fields = buildFields(contact, subject, content, date, addedBy);
                    java.nio.file.Path tmpPdf = renderContactPdf(loaded, contact, fields);
                    if (tmpPdf != null && Files.isRegularFile(tmpPdf)) {
                        try {
                            String filename = safePdfFilename(contact, usedNames);
                            java.nio.file.Path out = targetRoot.resolve(filename).normalize();
                            if (!out.startsWith(targetRoot)) {
                                throw new IllegalArgumentException("Invalid output filename: " + filename);
                            }
                            Files.copy(tmpPdf, out, StandardCopyOption.REPLACE_EXISTING);
                            saved++;
                        } finally {
                            deleteQuietly(tmpPdf);
                        }
                    }
                } catch (NodataFoundException ex) {
                    Log.Debug(MassPrintPanel.class, ex);
                }
            }
            return saved;
        }, (count, failure) -> {
            if (failure != null) {
                Popup.error(failure);
            } else if (count != null && count > 0) {
                Notificator.raiseNotification(count + " PDF " + Messages.SAVED, false);
                FileDirectoryHandler.open(targetDir);
            }
        });
    }

    private void runPrint() {
        final List<Integer> ids = contactModel.selectedIds();
        final TemplateItem tplItem = (TemplateItem) templateBox.getSelectedItem();
        if (!validateInputs(ids, tplItem)) {
            return;
        }
        final String subject = subjectField.getText();
        final String content = contentArea.getText();
        final Date date = dateChooser.getDate();
        final String addedBy = currentUserName();

        ExportProgress.background(Messages.MASSPRINT + " (" + ids.size() + ")", () -> {
            Template loaded = loadTemplateForMassPrint(tplItem);
            if (loaded == null) {
                throw new IllegalStateException(Messages.NO_TEMPLATE_DEFINDED.toString());
            }
            List<java.nio.file.Path> parts = renderAllPdfs(loaded, ids, subject, content, date, addedBy);
            if (parts.isEmpty()) {
                throw new IllegalStateException("No PDF pages were generated.");
            }
            try {
                ExportProgress.step(Messages.EXPORT_STEP_MERGE);
                java.nio.file.Path merged = mergeTempPdfs(parts);
                if (merged == null || !Files.isRegularFile(merged)) {
                    throw new IllegalStateException("Merging PDFs failed.");
                }
                ExportProgress.step(Messages.EXPORT_STEP_PRINT);
                PrintJob2.print(merged.toFile(), loaded.__getPrinter());
                return parts.size();
            } finally {
                for (java.nio.file.Path p : parts) {
                    deleteQuietly(p);
                }
            }
        }, (count, failure) -> {
            if (failure != null) {
                Popup.error(failure);
            }
        });
    }

    private List<java.nio.file.Path> renderAllPdfs(Template loaded, List<Integer> ids, String subject, String content, Date date, String addedBy) throws java.io.IOException {
        List<java.nio.file.Path> files = new ArrayList<java.nio.file.Path>();
        for (int i = 0; i < ids.size(); i++) {
            try {
                Contact contact = (Contact) Contact.getObject(Context.getContact(), ids.get(i));
                ExportProgress.step((i + 1) + "/" + ids.size() + " " + contact.__getCname());
                HashMap<String, Object> fields = buildFields(contact, subject, content, date, addedBy);
                java.nio.file.Path pdf = renderContactPdf(loaded, contact, fields);
                if (pdf != null && Files.isRegularFile(pdf)) {
                    files.add(pdf);
                }
            } catch (NodataFoundException ex) {
                Log.Debug(MassPrintPanel.class, ex);
            }
        }
        return files;
    }

    private static java.nio.file.Path renderContactPdf(Template loaded, Contact contact, HashMap<String, Object> fields) throws java.io.IOException {
        java.nio.file.Path out = Files.createTempFile("yabs-massprint-", ".pdf");
        Export ex = new Export(loaded);
        ex.putAll(contact.getFormFields());
        ex.putAll(fields);
        ex.putDataOwner(contact);
        ex.setTemplate(loaded.getExFile());
        ex.setTargetFile(out.toFile());
        ex.waitFor();
        return out;
    }

    private static java.nio.file.Path mergeTempPdfs(List<java.nio.file.Path> parts) throws java.io.IOException {
        java.nio.file.Path out = Files.createTempFile("yabs-massprint-merged-", ".pdf");
        org.apache.pdfbox.multipdf.PDFMergerUtility merger = new org.apache.pdfbox.multipdf.PDFMergerUtility();
        for (java.nio.file.Path p : parts) {
            merger.addSource(p.toFile());
        }
        merger.setDestinationFileName(out.toAbsolutePath().toString());
        merger.mergeDocuments(org.apache.pdfbox.io.IOUtils.createMemoryOnlyStreamCache());
        return out;
    }

    private static void deleteQuietly(java.nio.file.Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (java.io.IOException ignored) {
            }
        }
    }

    private boolean validateInputs(List<Integer> ids, TemplateItem tplItem) {
        if (tplItem == null) {
            Popup.error(this, Messages.NO_TEMPLATE_DEFINDED.toString());
            return false;
        }
        if (ids == null || ids.isEmpty()) {
            Popup.notice(Messages.SELECT_A_CONTACT.toString());
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ testable helpers
    /**
     * Loads the selected database {@link Template} or wraps an external
     * {@code .odt} file into a {@link Template} ready for {@link Export}.
     *
     * @param item selected template item
     * @return loaded template with {@link ODTFile2}, or {@code null} on failure
     */
    static Template loadTemplateForMassPrint(TemplateItem item) {
        if (item == null) {
            return null;
        }
        if (item.externalFile != null) {
            return loadExternalTemplate(item.externalFile);
        }
        return TemplateHandler.loadTemplate(item.template);
    }

    /**
     * Wraps a standalone {@code .odt} file on disk into a transient
     * {@link Template} with an initialized {@link ODTFile2}.
     *
     * @param odtFile the {@code .odt} template file
     * @return ready-to-export {@link Template}, or {@code null} if invalid
     */
    public static Template loadExternalTemplate(File odtFile) {
        if (odtFile == null || !odtFile.isFile()) {
            return null;
        }
        try {
            Template t = new Template();
            t.setCname(odtFile.getName());
            t.setMimetype(String.valueOf(Constants.TYPE_MASSPRINT));
            t.defineExFile(new ODTFile2(odtFile.getPath()));
            return t;
        } catch (Exception ex) {
            Log.Debug(MassPrintPanel.class, ex);
            return null;
        }
    }

    /**
     * Builds the {@code massprint.*} placeholder map for one recipient.
     *
     * @param contact recipient contact
     * @param subject letter subject ({@code massprint.cname})
     * @param content letter body text ({@code massprint.content})
     * @param date letter date ({@code massprint.dateadded}, formatted)
     * @param addedBy sender user name ({@code massprint.addedby})
     * @return populated placeholder map
     */
    public static HashMap<String, Object> buildFields(Contact contact, String subject, String content, Date date, String addedBy) {
        HashMap<String, Object> hm = new HashMap<String, Object>();
        hm.put("massprint.cname", subject == null ? "" : subject.trim());
        hm.put("massprint.addedby", addedBy == null ? "" : addedBy);
        hm.put("massprint.dateadded", date == null ? "" : DateConverter.getDefDateString(date));
        boolean male = contact != null && contact.__getisMale();
        if (male) {
            hm.put("massprint.gender", Messages.CONTACT_TYPE_MALE.toString());
            hm.put("massprint.intro", Messages.CONTACT_INTRO_MALE.toString());
        } else {
            hm.put("massprint.gender", Messages.CONTACT_TYPE_FEMALE.toString());
            hm.put("massprint.intro", Messages.CONTACT_INTRO_FEMALE.toString());
        }
        String text = content == null ? "" : content;
        hm.put("massprint.content", text);
        hm.put("massprint.rtf", text);
        return hm;
    }

    /**
     * Resolves {@code [idsCol, cnameCol, cnumberCol]} indices from a
     * {@link MassprintRules} SQL query result, accepting both table-qualified
     * ({@code contacts.ids}) and unqualified ({@code ids}) column names.
     *
     * @param fullColumnNames column names returned by {@link ReturnValue#getFullColumnNames()}
     * @return 3-element int array {@code [idsIdx, cnameIdx, cnumberIdx]} ({@code -1} if absent)
     */
    public static int[] resolveRuleColumns(String[] fullColumnNames) {
        int ids = -1;
        int cname = -1;
        int cnumber = -1;
        if (fullColumnNames != null) {
            for (int j = 0; j < fullColumnNames.length; j++) {
                String col = fullColumnNames[j];
                if (col == null) {
                    continue;
                }
                String lower = col.trim().toLowerCase(Locale.ROOT);
                if (lower.equals("contacts.ids") || (ids < 0 && lower.equals("ids"))) {
                    ids = j;
                } else if (lower.equals("contacts.cname") || (cname < 0 && lower.equals("cname"))) {
                    cname = j;
                } else if (lower.equals("contacts.cnumber") || (cnumber < 0 && lower.equals("cnumber"))) {
                    cnumber = j;
                }
            }
        }
        return new int[]{ids, cname, cnumber};
    }

    /**
     * Builds a filesystem-safe, unique {@code .pdf} filename for a contact.
     *
     * @param contact recipient contact
     * @param usedLowerCase set of already-used lowercase filenames (updated in place)
     * @return unique filename ending in {@code .pdf}
     */
    public static String safePdfFilename(Contact contact, Set<String> usedLowerCase) {
        String num = contact == null || contact.__getCNumber() == null ? "" : contact.__getCNumber().trim();
        String name = contact == null || contact.__getCname() == null ? "" : contact.__getCname().trim();
        String raw = (!num.isEmpty() && !name.isEmpty()) ? (num + "_" + name) : (!name.isEmpty() ? name : num);
        String clean = raw.replaceAll("[^a-zA-Z0-9._\\-\\u00C0-\\u024F ]+", "_").trim().replaceAll("\\s+", "_");
        if (clean.isEmpty()) {
            clean = "contact";
        }
        if (clean.length() > 100) {
            clean = clean.substring(0, 100);
        }
        String candidate = clean + ".pdf";
        int suffix = 2;
        while (usedLowerCase != null && !usedLowerCase.add(candidate.toLowerCase(Locale.ROOT))) {
            candidate = clean + "_" + (suffix++) + ".pdf";
        }
        return candidate;
    }

    private static String currentUserName() {
        User u = User.getCurrentUser();
        return u == null ? "" : u.getName();
    }

    private static boolean isGerman() {
        return Locale.getDefault().getLanguage().equalsIgnoreCase("de");
    }

    private static String pdfMergedLabel() {
        return isGerman() ? "Gesamt-PDF" : "Merged PDF";
    }

    private static String pdfSplitLabel() {
        return isGerman() ? "Einzel-PDFs" : "PDF per contact";
    }

    private static String bundleOr(String key, String fallback) {
        try {
            ResourceBundle b = mpv5.i18n.LanguageManager.getBundle();
            if (b != null && b.containsKey(key)) {
                return b.getString(key);
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    // ------------------------------------------------------------------ inner models
    static final class RuleItem {
        final int id;
        final String name;

        RuleItem(int id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class TemplateItem {
        final Template template;
        final File externalFile;

        private TemplateItem(Template template, File externalFile) {
            this.template = template;
            this.externalFile = externalFile;
        }

        static TemplateItem fromDb(Template t) {
            return new TemplateItem(t, null);
        }

        static TemplateItem fromFile(File f) {
            return new TemplateItem(null, f);
        }

        String displayName() {
            if (externalFile != null) {
                return externalFile.getName() + " (" + externalFile.getParent() + ")";
            }
            return template == null ? "" : template.__getCname();
        }

        boolean sameAs(TemplateItem other) {
            if (other == null) {
                return false;
            }
            if (externalFile != null && other.externalFile != null) {
                return externalFile.equals(other.externalFile);
            }
            return template != null && other.template != null && template.__getIDS() == other.template.__getIDS();
        }

        @Override
        public String toString() {
            return displayName();
        }
    }

    private static final class ContactRow {
        final int id;
        final String number;
        final String name;
        boolean selected;

        ContactRow(int id, String number, String name, boolean selected) {
            this.id = id;
            this.number = number;
            this.name = name;
            this.selected = selected;
        }
    }

    private static final class ContactTableModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        final List<ContactRow> rows = new ArrayList<ContactRow>();

        void setRows(List<ContactRow> next) {
            rows.clear();
            if (next != null) {
                rows.addAll(next);
            }
            fireTableDataChanged();
        }

        List<Integer> selectedIds() {
            List<Integer> ids = new ArrayList<Integer>();
            for (ContactRow r : rows) {
                if (r.selected) {
                    ids.add(r.id);
                }
            }
            return ids;
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            switch (column) {
                case 0:
                    return "";
                case 1:
                    return isGerman() ? "Nr." : "No.";
                default:
                    return isGerman() ? "Name" : "Name";
            }
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex == 0;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            ContactRow r = rows.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return r.selected;
                case 1:
                    return r.number;
                default:
                    return r.name;
            }
        }

        @Override
        public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
            if (columnIndex == 0 && aValue instanceof Boolean) {
                rows.get(rowIndex).selected = (Boolean) aValue;
                fireTableCellUpdated(rowIndex, columnIndex);
            }
        }
    }
}
