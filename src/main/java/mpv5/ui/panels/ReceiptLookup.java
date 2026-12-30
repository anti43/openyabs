/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */

 /*
 * ReceiptLookup.java
 *
 * Created on 07.11.2016, 08:56:18
 */
package mpv5.ui.panels;
  
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryCriteria2;
import mpv5.db.common.QueryParameter;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.handler.MPEnum;
import mpv5.ui.dialogs.Wizard;
import mpv5.ui.dialogs.subcomponents.wizard_MassExportPanel;
import mpv5.utils.models.MPComboBoxModelItem;

/**
 *
 * @author andreas
 */
public class ReceiptLookup extends javax.swing.JPanel {

    private static final long serialVersionUID = -8991791754204962670L;

    /**
     * Creates new form ReceiptLookup
     */
    public ReceiptLookup() {
        initComponents();

        generalListPanel1.setGroupBy(Context.getContact());
        //status (number, date of the document) in own columns, with a header
        generalListPanel1.setDocumentColumns(true);
        generalListPanel1.setSortable(false);

        final Object[][] typeModel = new Object[][]{
            new Object[]{Context.getInvoice(), Item.getTypeString(Item.TYPE_INVOICE)},
            new Object[]{Context.getOffer(), Item.getTypeString(Item.TYPE_OFFER)},
            new Object[]{Context.getOrder(), Item.getTypeString(Item.TYPE_ORDER)},
            new Object[]{Context.getDelivery(), Item.getTypeString(Item.TYPE_DELIVERY_NOTE)},
            new Object[]{Context.getConfirmation(), Item.getTypeString(Item.TYPE_ORDER_CONFIRMATION)},
            new Object[]{Context.getDeposit(), Item.getTypeString(Item.TYPE_DEPOSIT)},
            new Object[]{Context.getPartPayment(), Item.getTypeString(Item.TYPE_PART_PAYMENT)},
            new Object[]{Context.getCredit(), Item.getTypeString(Item.TYPE_CREDIT)}};
        type.setModel(typeModel);
        type.setSearchEnabled(false);
        type.setSearchOnEnterEnabled(false);

        type.getComboBox().addActionListener(new ActionListener() {

            @Override
            public void actionPerformed(ActionEvent e) {
                //search.setText("");
                int index = type.getComboBox().getSelectedIndex();
                if (index < 0) {
                    index = 0;//type must be selected
                }
                generalListPanel1.setData((Context) typeModel[index][0], getStatusQuery());
            }
        });

        /*search.getTextField().addActionListener(new ActionListener() {

            @Override
            public void actionPerformed(ActionEvent e) {
                generalListPanel1.setData((Context) typeModel[type.getComboBox().getSelectedIndex()][0], search.getText());
            }
        });*/
        MPEnum[] stati = new MPEnum[Item.getStatusStrings().length + 1];
        for (int i = 0; i < stati.length; i++) {
            if (i == 0) {
                stati[i] = new MPEnum() {

                    @Override
                    public Integer getId() {
                        return -2;
                    }

                    @Override
                    public String getName() {
                        return mpv5.globals.Messages.ALL.toString();
                    }
                };
            } else {
                stati[i] = Item.getStatusStrings()[i - 1];
            }
        }

        status.setModel(stati, MPComboBoxModelItem.COMPARE_BY_ID, Collections.EMPTY_LIST);
        status.setSearchEnabled(false);
        status.setSearchOnEnterEnabled(false);
        status.getComboBox().addActionListener(new ActionListener() {

            @Override
            public void actionPerformed(ActionEvent e) {
                //search.setText("");
                updateHideCancelledEnabled();
                generalListPanel1.setData((Context) type.getSelectedItem().getIdObject(), getStatusQuery());
            }
        });
        hideCancelled.setOpaque(false);
        hideCancelled.setName("hideCancelled"); //NOI18N
        try {
            hideCancelled.setSelected(mpv5.db.objects.User.getCurrentUser().getProperties()
                    .getProperty(ReceiptLookup.class.getSimpleName(), HIDE_CANCELLED));
        } catch (Exception ex) {
            hideCancelled.setSelected(false);
        }
        hideCancelled.addActionListener(new ActionListener() {

            @Override
            public void actionPerformed(ActionEvent e) {
                try {
                    mpv5.db.objects.User.getCurrentUser().getProperties()
                            .changeProperty(ReceiptLookup.class.getSimpleName(), HIDE_CANCELLED, hideCancelled.isSelected());
                } catch (Exception ex) {
                    Logger.getLogger(ReceiptLookup.class.getName()).log(Level.FINE, null, ex);
                }
                generalListPanel1.setData((Context) type.getSelectedItem().getIdObject(), getStatusQuery());
            }
        });
        updateHideCancelledEnabled();
        SwingUtilities.invokeLater(new Runnable() {

            @Override
            public void run() {
                generalListPanel1.setData((Context) typeModel[0][0], getStatusQuery());
            }
        });

        modernLayout();
        registerShortcuts();
        generalListPanel1.getTable().addMouseListener(new MouseAdapter() {

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    try {
                        popup(e);
                    } catch (Exception ex) {
                        Logger.getLogger(ReceiptLookup.class.getName()).log(Level.SEVERE, null, ex);
                    }
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    try {
                        popup(e);
                    } catch (Exception ex) {
                        Logger.getLogger(ReceiptLookup.class.getName()).log(Level.SEVERE, null, ex);
                    }
                }
            }
        });
    }

    private void updateHideCancelledEnabled() {
        MPComboBoxModelItem s = status.getSelectedItem();
        boolean allStatus = s == null || ((int) s.getIdObject()) < 0;
        hideCancelled.setEnabled(allStatus);
    }

    QueryCriteria2 getStatusQuery() {
        MPComboBoxModelItem s = status.getSelectedItem();
        if (s != null) {
            int id = (int) s.getIdObject();
            if (id >= 0) {
                QueryCriteria2 q = new QueryCriteria2();
                Object t = type.getSelectedItem() == null ? null : type.getSelectedItem().getIdObject();
                if (id == Item.STATUS_CANCELLED && Context.getCredit().equals(t)) {
                    //credit notes "cancelled": the cancellations (they correct an invoice, status finished)
                    q.and(new QueryParameter(Context.getCredit(), "refinvoiceids", 1, QueryParameter.GREATEREQUALS));
                } else {
                    q.and(new QueryParameter(Context.getInvoice(), "intstatus", id, QueryParameter.EQUALS));
                }
                return q;
            }
        }
        if (hideCancelled.isSelected()) {
            QueryCriteria2 q = new QueryCriteria2();
            q.and(new QueryParameter(Context.getInvoice(), "intstatus", Item.STATUS_CANCELLED, QueryParameter.NOTEQUAL));
            return q;
        }
        return null;
    }

    private void registerShortcuts() {
        getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PREVIEW, "receipt.preview"); //NOI18N
        getActionMap().put("receipt.preview", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                previewSelectedOrAll();
            }
        });
        getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PRINT, "receipt.print"); //NOI18N
        getActionMap().put("receipt.print", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                printSelectedOrAll();
            }
        });
        getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(mpv5.ui.toolbars.ModernCommandBar.PDF, "receipt.pdf"); //NOI18N
        getActionMap().put("receipt.pdf", new javax.swing.AbstractAction() { //NOI18N
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                java.util.LinkedHashMap<Integer, List<Item>> byCustomer = collectItemsByCustomer();
                if (byCustomer.isEmpty()) {
                    return;
                }
                mpv5.db.objects.Template tpl = mpv5.utils.export.JournalTemplateExport.resolveTemplate(mpv5.globals.Constants.TYPE_RECEIPT_LIST);
                if (tpl != null) {
                    prepareGroupedJournalTemplate(tpl, byCustomer);
                    String title = mpv5.i18n.LanguageManager.getBundle().getString("ReceiptLookup.jPanel1.border.title");
                    mpv5.utils.export.JournalTemplateExport.exportFile(tpl, true, title);
                }
            }
        });
    }

    /**
     * Collects the selected documents — or all currently listed documents if
     * none are selected — grouped by customer in table order. Selecting a
     * customer group header row includes all listed documents of that customer.
     */
    java.util.LinkedHashMap<Integer, List<Item>> collectItemsByCustomer() {
        javax.swing.JTable table = generalListPanel1.getTable();
        javax.swing.table.TableModel model = table.getModel();
        int[] selected = table.getSelectedRows();
        java.util.LinkedHashMap<Integer, List<Item>> byCustomer = new java.util.LinkedHashMap<Integer, List<Item>>();
        java.util.Set<Integer> seenItems = new java.util.HashSet<Integer>();

        if (selected.length == 0) {
            for (int r = 0; r < table.getRowCount(); r++) {
                int mr = table.convertRowIndexToModel(r);
                Object obj = model.getValueAt(mr, 1);
                if (obj instanceof Item) {
                    addItemGrouped(byCustomer, seenItems, (Item) obj);
                }
            }
        } else {
            java.util.Set<Integer> selectedContactIds = new java.util.HashSet<Integer>();
            for (int r : selected) {
                int mr = table.convertRowIndexToModel(r);
                Object obj = model.getValueAt(mr, 1);
                if (obj instanceof Item) {
                    addItemGrouped(byCustomer, seenItems, (Item) obj);
                } else if (obj instanceof Contact) {
                    selectedContactIds.add(((Contact) obj).__getIDS());
                }
            }
            if (!selectedContactIds.isEmpty()) {
                for (int r = 0; r < table.getRowCount(); r++) {
                    int mr = table.convertRowIndexToModel(r);
                    Object obj = model.getValueAt(mr, 1);
                    if (obj instanceof Item && selectedContactIds.contains(((Item) obj).__getContactsids())) {
                        addItemGrouped(byCustomer, seenItems, (Item) obj);
                    }
                }
            }
        }
        return byCustomer;
    }

    private static void addItemGrouped(Map<Integer, List<Item>> byCustomer, java.util.Set<Integer> seenItems, Item item) {
        if (item == null || !seenItems.add(item.__getIDS())) {
            return;
        }
        byCustomer.computeIfAbsent(item.__getContactsids(), k -> new ArrayList<Item>()).add(item);
    }

    /**
     * Previews the selected documents — or all currently listed documents if
     * none are selected — as a customer-grouped summary list using the assigned
     * journal template.
     */
    public void previewSelectedOrAll() {
        exportGrouped(true);
    }

    /**
     * Prints the selected documents — or all currently listed documents if none
     * are selected — as a customer-grouped summary list using the assigned
     * journal template.
     */
    public void printSelectedOrAll() {
        exportGrouped(false);
    }

    private void exportGrouped(final boolean preview) {
        java.util.LinkedHashMap<Integer, List<Item>> byCustomer = collectItemsByCustomer();
        if (byCustomer.isEmpty()) {
            return;
        }
        final mpv5.db.objects.Template tpl = mpv5.utils.export.JournalTemplateExport.resolveTemplate(mpv5.globals.Constants.TYPE_RECEIPT_LIST);
        if (tpl == null) {
            return;
        }
        prepareGroupedJournalTemplate(tpl, byCustomer);
        if (preview) {
            mpv5.utils.export.JournalTemplateExport.preview(tpl);
        } else {
            String title = mpv5.i18n.LanguageManager.getBundle().getString("ReceiptLookup.jPanel1.border.title");
            mpv5.utils.export.JournalTemplateExport.print(tpl, title);
        }
    }

    /**
     * Populates the dedicated receipt list template ({@code TYPE_RECEIPT_LIST})
     * with the selected/listed documents grouped by customer, including
     * per-customer subtotals and overall totals.
     */
    private void prepareGroupedJournalTemplate(mpv5.db.objects.Template tpl,
            java.util.LinkedHashMap<Integer, List<Item>> byCustomer) {
        java.math.BigDecimal totalNet = java.math.BigDecimal.ZERO;
        java.math.BigDecimal totalTax = java.math.BigDecimal.ZERO;
        java.math.BigDecimal totalGross = java.math.BigDecimal.ZERO;
        java.math.BigDecimal totalDiscount = java.math.BigDecimal.ZERO;
        java.util.Date minDate = null;
        java.util.Date maxDate = null;
        int docCount = 0;

        List<Object[]> rows = new ArrayList<Object[]>();
        boolean multipleCustomers = byCustomer.size() > 1;
        for (Map.Entry<Integer, List<Item>> entry : byCustomer.entrySet()) {
            Contact contact = null;
            try {
                if (entry.getKey() != null && entry.getKey() > 0) {
                    contact = (Contact) DatabaseObject.getObject(Context.getContact(), entry.getKey());
                }
            } catch (NodataFoundException ignored) {
            }
            String contactName = contact != null ? safe(contact.__getCname()) : "";
            String contactPrename = contact != null ? safe(contact.__getPrename()) : "";
            String contactLabel = contactPrename.isEmpty() ? contactName : (contactName + ", " + contactPrename); //NOI18N

            java.math.BigDecimal custNet = java.math.BigDecimal.ZERO;
            java.math.BigDecimal custTax = java.math.BigDecimal.ZERO;
            java.math.BigDecimal custGross = java.math.BigDecimal.ZERO;
            java.math.BigDecimal custDisc = java.math.BigDecimal.ZERO;
            List<Item> custItems = entry.getValue();

            for (Item item : custItems) {
                docCount++;
                java.math.BigDecimal net = item.__getNetvalue() == null ? java.math.BigDecimal.ZERO : item.__getNetvalue();
                java.math.BigDecimal tax = item.__getTaxvalue() == null ? java.math.BigDecimal.ZERO : item.__getTaxvalue();
                java.math.BigDecimal disc = item.__getDiscountvalue() == null ? java.math.BigDecimal.ZERO : item.__getDiscountvalue();
                java.math.BigDecimal gross = net.add(tax);
                if (item.__getInttype() == mpv5.globals.Constants.TYPE_CREDIT && gross.signum() > 0) {
                    net = net.negate();
                    tax = tax.negate();
                    gross = gross.negate();
                }
                custNet = custNet.add(net);
                custTax = custTax.add(tax);
                custGross = custGross.add(gross);
                custDisc = custDisc.add(disc);
                totalNet = totalNet.add(net);
                totalTax = totalTax.add(tax);
                totalGross = totalGross.add(gross);
                totalDiscount = totalDiscount.add(disc);

                java.util.Date d = item.__getDateadded();
                if (d != null) {
                    if (minDate == null || d.before(minDate)) {
                        minDate = d;
                    }
                    if (maxDate == null || d.after(maxDate)) {
                        maxDate = d;
                    }
                }
                String accountName = mpv5.utils.export.JournalTemplateExport.lookupName(Context.getAccounts(), item.__getAccountsids());

                // 10 columns matching demo-25.odt: Nr., Typ, Datum, Kunde, Status, Konto, Netto, Steuer, Brutto, Rabatt
                rows.add(new Object[]{
                    safe(item.__getCnumber()),
                    safe(Item.getTypeString(item.__getInttype())),
                    d == null ? "" : mpv5.utils.date.DateConverter.getDefDateString(d),
                    contactLabel.isEmpty() ? safe(item.__getCname()) : contactLabel,
                    safe(Item.getStatusString(item.__getIntstatus())),
                    accountName,
                    mpv5.utils.export.JournalTemplateExport.dec(net),
                    mpv5.utils.export.JournalTemplateExport.dec(tax),
                    mpv5.utils.export.JournalTemplateExport.dec(gross),
                    mpv5.utils.export.JournalTemplateExport.dec(disc)
                });
            }

            if (multipleCustomers || custItems.size() > 1) {
                rows.add(new Object[]{
                    "", "", "",
                    mpv5.globals.Messages.JOURNAL_TOTALS + " " + contactLabel + " (" + custItems.size() + ")", //NOI18N
                    "", "",
                    mpv5.utils.export.JournalTemplateExport.dec(custNet),
                    mpv5.utils.export.JournalTemplateExport.dec(custTax),
                    mpv5.utils.export.JournalTemplateExport.dec(custGross),
                    mpv5.utils.export.JournalTemplateExport.dec(custDisc)
                });
            }
        }

        java.util.Map<String, Object> fields = new java.util.TreeMap<String, Object>();
        mpv5.utils.date.vTimeframe tf = generalListPanel1.getTimeframeChooser().getTime();
        java.util.Date from = minDate != null ? minDate : (tf != null ? tf.getStart() : new java.util.Date());
        java.util.Date to = maxDate != null ? maxDate : (tf != null ? tf.getEnd() : new java.util.Date());
        fields.put("report.datefrom", mpv5.utils.date.DateConverter.getDefDateString(from)); //NOI18N
        fields.put("report.dateto", mpv5.utils.date.DateConverter.getDefDateString(to)); //NOI18N
        MPComboBoxModelItem grp = generalListPanel1.getGroupChoice().getSelectedItem();
        fields.put("report.group", grp == null ? mpv5.globals.Messages.ALL.toString() : grp.getValue()); //NOI18N
        String typeLabel = type.getSelectedItem() == null ? "" : safe(type.getSelectedItem().getValue());
        String statusLabel = status.getSelectedItem() == null ? "" : safe(status.getSelectedItem().getValue());
        fields.put("report.filter", (typeLabel + (statusLabel.isEmpty() ? "" : " / " + statusLabel)).trim()); //NOI18N
        fields.put("report.count", String.valueOf(docCount)); //NOI18N
        fields.put("report.customers", String.valueOf(byCustomer.size())); //NOI18N
        fields.put("report.netvalue", mpv5.utils.export.JournalTemplateExport.money(totalNet)); //NOI18N
        fields.put("report.taxvalue", mpv5.utils.export.JournalTemplateExport.money(totalTax)); //NOI18N
        fields.put("report.grosvalue", mpv5.utils.export.JournalTemplateExport.money(totalGross)); //NOI18N
        fields.put("report.discountvalue", mpv5.utils.export.JournalTemplateExport.money(totalDiscount)); //NOI18N
        String title = mpv5.i18n.LanguageManager.getBundle().getString("ReceiptLookup.jPanel1.border.title");
        mpv5.utils.export.JournalTemplateExport.populateReport(tpl, title, fields, rows);
    }

    private static String safe(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private void popup(MouseEvent e) throws Exception {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem prev = new JMenuItem(mpv5.globals.Messages.ACTION_PREVIEW.toString());
        prev.addActionListener(e2 -> previewSelectedOrAll());
        menu.add(prev);
        JMenuItem prn = new JMenuItem(mpv5.globals.Messages.EXPORT_PRINT.toString());
        prn.addActionListener(e2 -> printSelectedOrAll());
        menu.add(prn);
        menu.addSeparator();
        JMenuItem x = new JMenuItem(mpv5.globals.Messages.RECEIPT_ADD_TO_NEW_INVOICE.toString());
        x.addActionListener(e2 -> mergeSelected());
        menu.add(x);
        menu.show(e.getComponent(), e.getX(), e.getY());
    }

    /**
     * The selected documents (of one or more customers) in a new invoice per
     * customer: the wizard of the mass export
     */
    private void mergeSelected() {
        {
            {
                int[] rows = generalListPanel1.getTable().getSelectedRows();
                if (rows.length == 0) {
                    return;
                }
                //in the order of the list; one entry per customer (by id, see DatabaseObject#equals)
                final Map<Contact, List<Item>> list = new java.util.LinkedHashMap<Contact, List<Item>>();
                final List<String> skipped = new ArrayList<String>();
                for (int i = 0; i < rows.length; i++) {
                    int j = rows[i];
                    DatabaseObject obj = (DatabaseObject) generalListPanel1.getTable().getModel().getValueAt(generalListPanel1.getTable().convertRowIndexToModel(j), 1);
                    if (obj instanceof Item) {
                        try {
                            Contact dataOwner = ((Item) obj).getContact();
                            if (!list.containsKey(dataOwner)) {
                                list.put(dataOwner, new ArrayList<Item>());
                            }
                            if (!list.get(dataOwner).contains(obj)) {
                                list.get(dataOwner).add((Item) obj);
                            }
                        } catch (NodataFoundException ex) {
                            Logger.getLogger(ReceiptLookup.class.getName()).log(Level.SEVERE, null, ex);
                            skipped.add(String.valueOf(((Item) obj).__getCnumber()));
                        }
                    }
                }
                //never leave out a selected document silently
                if (!skipped.isEmpty()) {
                    mpv5.ui.dialogs.Popup.warn(String.format(mpv5.globals.Messages.MASSEXPORT_SKIPPED.toString(), String.join(", ", skipped)));
                }
                if (list.isEmpty()) {
                    return;
                }

                Wizard w = new Wizard(false);
                w.addPanel(new wizard_MassExportPanel(w, list));
                w.showWiz();
            }
        }
    }

    private static final String HIDE_CANCELLED = "hidecancelled"; //NOI18N
    private final javax.swing.JCheckBox hideCancelled = new javax.swing.JCheckBox(mpv5.globals.Messages.RECEIPT_HIDE_CANCELLED.toString());
    private final javax.swing.JButton merge = new javax.swing.JButton(mpv5.globals.Messages.RECEIPT_ADD_TO_NEW_INVOICE.toString());

    /**
     * The modern layout: title and count, the filters in a card (kind and
     * status apply at once, period and group with "Filter", the blue main
     * action), the list with "Combine into new invoice" and a hint
     */
    private void modernLayout() {
        removeAll();
        setLayout(new java.awt.BorderLayout(mpv5.ui.modern.ModernTheme.px(10), mpv5.ui.modern.ModernTheme.px(10)));
        setBorder(mpv5.ui.modern.ModernTheme.padding(12, 14));
        setBackground(mpv5.ui.modern.ModernTheme.background());

        javax.swing.JLabel title = new javax.swing.JLabel(mpv5.i18n.LanguageManager.getBundle().getString("ReceiptLookup.jPanel1.border.title"));
        title.setFont(mpv5.ui.modern.ModernTheme.font(9, java.awt.Font.BOLD));
        javax.swing.JLabel count = generalListPanel1.getCountLabel();
        count.setForeground(mpv5.ui.modern.ModernTheme.muted());
        count.setFont(mpv5.ui.modern.ModernTheme.font(0, java.awt.Font.PLAIN));
        javax.swing.JPanel header = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, mpv5.ui.modern.ModernTheme.px(10), 0));
        header.setOpaque(false);
        header.add(title);
        header.add(count);

        for (mpv5.ui.beans.LabeledCombobox c : new mpv5.ui.beans.LabeledCombobox[]{type, status, generalListPanel1.getGroupChoice()}) {
            mpv5.ui.modern.ModernTheme.roomyCombo(c);
        }
        javax.swing.JPanel filterRow = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        filterRow.setOpaque(false);
        filterRow.add(generalListPanel1.getFilterButton());
        javax.swing.JPanel optionsRow = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        optionsRow.setOpaque(false);
        optionsRow.add(hideCancelled);
        mpv5.ui.modern.Card filters = new mpv5.ui.modern.Card(null)
                .row(mpv5.ui.modern.Card.field(mpv5.globals.Messages.RECEIPT_TYPE.toString(), type.getComboBox()),
                        mpv5.ui.modern.Card.field(mpv5.globals.Messages.RECEIPT_STATUS.toString(), status.getComboBox()),
                        mpv5.ui.modern.Card.field(mpv5.globals.Messages.RECEIPT_PERIOD.toString(), generalListPanel1.getTimeframeChooser(), 2),
                        mpv5.ui.modern.Card.field(mpv5.globals.Messages.RECEIPT_GROUP.toString(), generalListPanel1.getGroupChoice().getComboBox()),
                        mpv5.ui.modern.Card.field(" ", filterRow))
                .addFull(optionsRow);

        javax.swing.JScrollPane sp = generalListPanel1.getListScroll();
        sp.setBorder(javax.swing.BorderFactory.createLineBorder(mpv5.ui.modern.ModernTheme.border()));
        //no table style: it would show the header row (0 1 2 ...) the grouped list hides
        merge.addActionListener(e -> mergeSelected());
        merge.setEnabled(false);
        generalListPanel1.getTable().getSelectionModel().addListSelectionListener(e ->
                merge.setEnabled(generalListPanel1.getTable().getSelectedRowCount() > 0));
        javax.swing.JPanel buttons = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(merge);
        mpv5.ui.modern.Card list = new mpv5.ui.modern.Card(null)
                .addFull(sp, 1)
                .addFull(buttons)
                .addFull(mpv5.ui.modern.Applets.hint(mpv5.globals.Messages.RECEIPT_HINT.toString()));

        javax.swing.JPanel top = new javax.swing.JPanel(new java.awt.BorderLayout(0, mpv5.ui.modern.ModernTheme.px(10)));
        top.setOpaque(false);
        top.add(header, java.awt.BorderLayout.NORTH);
        top.add(filters, java.awt.BorderLayout.CENTER);
        add(top, java.awt.BorderLayout.NORTH);
        add(list, java.awt.BorderLayout.CENTER);
        revalidate();
    }

    /**
     * This method is called from within the constructor to initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is always
     * regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        generalListPanel1 = new mpv5.ui.panels.GeneralListPanel();
        jPanel1 = new javax.swing.JPanel();
        type = new mpv5.ui.beans.LabeledCombobox();
        status = new mpv5.ui.beans.LabeledCombobox();

        setName("Form"); // NOI18N

        java.util.ResourceBundle resourceMap = mpv5.i18n.LanguageManager.getBundle();
        generalListPanel1.setName("generalListPanel1"); // NOI18N

        jPanel1.setBorder(javax.swing.BorderFactory.createTitledBorder(resourceMap.getString("ReceiptLookup.jPanel1.border.title")));
        jPanel1.setName("jPanel1"); // NOI18N

        type.set_Label(resourceMap.getString("ReceiptLookup.type._Label")); // NOI18N
        type.setName("type"); // NOI18N

        status.set_Label(resourceMap.getString("ReceiptLookup.status._Label")); // NOI18N
        status.setName("status"); // NOI18N

        javax.swing.GroupLayout jPanel1Layout = new javax.swing.GroupLayout(jPanel1);
        jPanel1.setLayout(jPanel1Layout);
        jPanel1Layout.setHorizontalGroup(
            jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(jPanel1Layout.createSequentialGroup()
                .addContainerGap()
                .addComponent(type, javax.swing.GroupLayout.DEFAULT_SIZE, 300, Short.MAX_VALUE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(status, javax.swing.GroupLayout.PREFERRED_SIZE, 300, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addContainerGap())
        );
        jPanel1Layout.setVerticalGroup(
            jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(jPanel1Layout.createSequentialGroup()
                .addContainerGap()
                .addGroup(jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
                    .addComponent(type, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                    .addComponent(status, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
        );

        javax.swing.GroupLayout layout = new javax.swing.GroupLayout(this);
        this.setLayout(layout);
        layout.setHorizontalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addComponent(jPanel1, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addContainerGap(43, Short.MAX_VALUE))
            .addComponent(generalListPanel1, javax.swing.GroupLayout.DEFAULT_SIZE, 681, Short.MAX_VALUE)
        );
        layout.setVerticalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addComponent(jPanel1, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(generalListPanel1, javax.swing.GroupLayout.DEFAULT_SIZE, 324, Short.MAX_VALUE))
        );
    }// </editor-fold>//GEN-END:initComponents
    // Variables declaration - do not modify//GEN-BEGIN:variables
    private mpv5.ui.panels.GeneralListPanel generalListPanel1;
    private javax.swing.JPanel jPanel1;
    private mpv5.ui.beans.LabeledCombobox status;
    private mpv5.ui.beans.LabeledCombobox type;
    // End of variables declaration//GEN-END:variables
}
