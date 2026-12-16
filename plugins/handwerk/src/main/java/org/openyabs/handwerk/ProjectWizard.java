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
package org.openyabs.handwerk;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.globals.Constants;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.dialogs.ChooseCustomerDialog;
import mpv5.ui.dialogs.belegwizard.BelegWizardService;
import mpv5.ui.dialogs.belegwizard.BelegWizardState;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.Suggest;
import org.openyabs.handwerk.HandwerkStore.ContactHit;
import org.openyabs.handwerk.HandwerkStore.ContactMeta;
import org.openyabs.handwerk.HandwerkStore.ItemMeta;
import org.openyabs.handwerk.HandwerkStore.Settings;
import org.openyabs.handwerk.HandwerkStore.Site;

/**
 * "Neues Projekt" in three steps: customer (existing or new), site, first
 * document (offer, order, invoice or none). Creates all of it and opens the
 * document.
 */
final class ProjectWizard extends JDialog {

    private static final long serialVersionUID = 1L;
    /**
     * Document choice "only the site"
     */
    static final int NO_DOCUMENT = -1;

    private final ExtensionContext yabs;
    private final CardLayout steps = new CardLayout();
    private final JPanel stepPanel = new JPanel(steps);
    private final StepBar stepBar;
    private int step;
    private Site created;

    // step 1: customer
    private final ChipToggle existing;
    private final ChipToggle fresh;
    private final CardLayout customerCards = new CardLayout();
    private final JPanel customerPanel = new JPanel(customerCards);
    private final JTextField search = ModernTheme.roomy(new JTextField());
    private final JLabel chosenLabel = new JLabel();
    private final JPanel chosenPanel = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
    private ContactHit chosen;
    private final JTextField prename = ModernTheme.roomy(new JTextField());
    private final JTextField name = ModernTheme.roomy(new JTextField());
    private final JTextField company = ModernTheme.roomy(new JTextField());
    private final JTextField street = ModernTheme.roomy(new JTextField());
    private final JTextField zip = ModernTheme.roomy(new JTextField());
    private final JTextField city = ModernTheme.roomy(new JTextField());
    private final JTextField mail = ModernTheme.roomy(new JTextField());
    private final JComboBox<String> kind = ModernTheme.roomyCombo(new JComboBox<String>(new String[]{
        HandwerkStore.CUSTOMER_PRIVATE, HandwerkStore.CUSTOMER_COMMERCIAL,
        HandwerkStore.CUSTOMER_CONSTRUCTION_13B, HandwerkStore.CUSTOMER_PUBLIC}));

    // step 2: site
    private final JTextField projectNo = ModernTheme.roomy(new JTextField());
    private final JTextField siteName = ModernTheme.roomy(new JTextField());
    private final JCheckBox sameAddress;
    private final JTextField siteStreet = ModernTheme.roomy(new JTextField());
    private final JTextField siteZip = ModernTheme.roomy(new JTextField());
    private final JTextField siteCity = ModernTheme.roomy(new JTextField());
    private final JComboBox<String> contract = ModernTheme.roomyCombo(new JComboBox<String>(new String[]{
        HandwerkStore.CONTRACT_BGB, HandwerkStore.CONTRACT_VOB_B}));
    private final JTextField retention = ModernTheme.roomy(new JTextField());
    private final JTextArea notes = new JTextArea(3, 20);

    // step 3: document
    private final ChipToggle docOffer;
    private final ChipToggle docOrder;
    private final ChipToggle docInvoice;
    private final ChipToggle docNone;
    private final JTextField docTitle = ModernTheme.roomy(new JTextField());
    private final JCheckBox opt35a;
    private final JCheckBox opt14b;
    private final JCheckBox optRc;
    private final JLabel summary = new JLabel();
    private final JPanel docOptions = new JPanel(new BorderLayout());

    private final JButton back;
    private final PrimaryButton next;
    private final JLabel problem = new JLabel(" ");

    /**
     * Shows the wizard
     *
     * @param parent
     * @param yabs
     * @param customer preselected customer, may be null
     * @return the new site, null if cancelled
     */
    static Site open(Component parent, ExtensionContext yabs, Contact customer) {
        if (!HandwerkStore.hasDatabase()) {
            yabs.error(yabs.tr("overview.noDb"));
            return null;
        }
        Window owner = parent == null ? null : (parent instanceof Window ? (Window) parent : SwingUtilities.getWindowAncestor(parent));
        ProjectWizard w = new ProjectWizard(owner, yabs);
        if (customer != null && customer.__getIDS() > 0) {
            ContactHit h = new ContactHit();
            h.id = customer.__getIDS();
            h.prename = HandwerkStore.safe(customer.__getPrename());
            h.name = HandwerkStore.safe(customer.__getCname());
            h.company = HandwerkStore.safe(customer.__getCompany());
            h.street = HandwerkStore.safe(customer.__getStreet());
            h.zip = HandwerkStore.safe(customer.__getZip());
            h.city = HandwerkStore.safe(customer.__getCity());
            w.choose(h);
        }
        w.setVisible(true);
        return w.created;
    }

    private ProjectWizard(Window owner, ExtensionContext yabs) {
        super(owner, yabs.tr("wiz.title"), ModalityType.APPLICATION_MODAL);
        this.yabs = yabs;
        stepBar = new StepBar(yabs.tr("wiz.step.customer"), yabs.tr("wiz.step.site"), yabs.tr("wiz.step.document"));
        existing = new ChipToggle(yabs.tr("wiz.customer.existing"));
        fresh = new ChipToggle(yabs.tr("wiz.customer.new"));
        sameAddress = new JCheckBox(yabs.tr("wiz.site.sameAddress"), true);
        docOffer = new ChipToggle(yabs.tr("doc.offer"));
        docOrder = new ChipToggle(yabs.tr("doc.order"));
        docInvoice = new ChipToggle(yabs.tr("doc.invoice"));
        docNone = new ChipToggle(yabs.tr("wiz.doc.none"));
        opt35a = new JCheckBox(yabs.tr("item.meta.credit35a"));
        opt14b = new JCheckBox(yabs.tr("item.meta.notice14b"));
        optRc = new JCheckBox(yabs.tr("item.meta.reverseCharge"));
        back = new JButton(yabs.tr("wiz.back"));
        next = new PrimaryButton(yabs.tr("wiz.next"), null);

        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(16, 20));
        root.add(stepBar, BorderLayout.NORTH);
        stepPanel.setOpaque(false);
        stepPanel.add(customerStep(), "0");
        stepPanel.add(siteStep(), "1");
        stepPanel.add(documentStep(), "2");
        root.add(stepPanel, BorderLayout.CENTER);
        root.add(buttons(), BorderLayout.SOUTH);
        setContentPane(root);

        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(new Dimension(ModernTheme.px(720), ModernTheme.px(600)));
        setMinimumSize(new Dimension(ModernTheme.px(600), ModernTheme.px(520)));
        setLocationRelativeTo(owner);
        show(0);
    }

    // ================================================================ steps
    private JComponent customerStep() {
        Card card = new Card(yabs.tr("wiz.customer.title"));
        card.addFull(hint(yabs.tr("wiz.customer.hint")));
        ButtonGroup g = new ButtonGroup();
        g.add(existing);
        g.add(fresh);
        existing.setSelected(true);
        existing.addActionListener(e -> customerMode());
        fresh.addActionListener(e -> customerMode());
        card.addFull(row(existing, fresh));

        //existing: search
        search.putClientProperty("JTextField.placeholderText", yabs.tr("wiz.customer.search"));
        search.putClientProperty("JTextField.showClearButton", true);
        new Suggest<ContactHit>(search, q -> {
            try {
                return HandwerkStore.searchContacts(HandwerkStore.connection(), q, 12);
            } catch (Exception ex) {
                Log.Debug(ProjectWizard.class, ex);
                return Collections.emptyList();
            }
        }, h -> "<b>" + esc(h.displayName()) + "</b>" + (h.address().isEmpty() ? "" : "<br><font color='"
                + hex(ModernTheme.muted()) + "'>" + esc(h.address()) + "</font>"), this::choose);
        chosenPanel.setOpaque(true);
        chosenPanel.setBackground(ModernTheme.accentSoft());
        chosenPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, ModernTheme.px(4), 0, 0, ModernTheme.accent()), ModernTheme.padding(8, 12)));
        JButton change = new JButton(yabs.tr("wiz.customer.change"));
        change.putClientProperty("JButton.buttonType", "borderless");
        change.addActionListener(e -> {
            chosen = null;
            chosenPanel.setVisible(false);
            search.setVisible(true);
            search.setText("");
            search.requestFocusInWindow();
            revalidateAll();
        });
        chosenPanel.add(chosenLabel, BorderLayout.CENTER);
        chosenPanel.add(change, BorderLayout.EAST);
        chosenPanel.setVisible(false);
        Card find = new Card(null).flat();
        find.row(Card.field(yabs.tr("wiz.customer.find"), search));
        find.addFull(chosenPanel);

        //new: the address
        Card form = new Card(null).flat();
        form.row(Card.field(yabs.tr("wiz.customer.prename"), prename), Card.field(yabs.tr("wiz.customer.name"), name));
        form.row(Card.field(yabs.tr("wiz.customer.company"), company));
        form.row(Card.field(yabs.tr("site.street"), street, 3), Card.field(yabs.tr("site.zip"), zip, 1),
                Card.field(yabs.tr("site.city"), city, 2));
        form.row(Card.field(yabs.tr("wiz.customer.mail"), mail));

        customerPanel.setOpaque(false);
        customerPanel.add(find, "existing");
        customerPanel.add(form, "new");
        card.addFull(customerPanel);

        kind.setRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean sel, boolean focus) {
                return super.getListCellRendererComponent(list, HandwerkUi.customerKindLabel(String.valueOf(value), yabs), index, sel, focus);
            }
        });
        Card k = new Card(null).flat();
        k.row(Card.field(yabs.tr("contact.customerKind"), kind));
        card.addFull(k);
        card.addFull(hint(yabs.tr("wiz.customer.kindHint")));
        return card;
    }

    private JComponent siteStep() {
        Card card = new Card(yabs.tr("wiz.site.title"));
        card.addFull(hint(yabs.tr("wiz.site.hint")));
        siteName.putClientProperty("JTextField.placeholderText", yabs.tr("wiz.site.namePlaceholder"));
        card.row(Card.field(yabs.tr("site.col.projectNo"), projectNo, 1), Card.field(yabs.tr("site.col.name"), siteName, 3));
        sameAddress.setOpaque(false);
        sameAddress.addActionListener(e -> addressMode());
        card.addFull(sameAddress);
        card.row(Card.field(yabs.tr("site.street"), siteStreet, 3), Card.field(yabs.tr("site.zip"), siteZip, 1),
                Card.field(yabs.tr("site.city"), siteCity, 2));
        contract.setRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean sel, boolean focus) {
                String t = HandwerkStore.CONTRACT_VOB_B.equals(value) ? yabs.tr("wiz.site.vob") : yabs.tr("wiz.site.bgb");
                return super.getListCellRendererComponent(list, t, index, sel, focus);
            }
        });
        card.row(Card.field(yabs.tr("site.col.contract"), contract, 3), Card.field(yabs.tr("site.retentionPercent"), retention, 1));
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        javax.swing.JScrollPane sp = new javax.swing.JScrollPane(notes);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        card.row(Card.field(yabs.tr("common.notes"), sp));
        return card;
    }

    private JComponent documentStep() {
        Card card = new Card(yabs.tr("wiz.doc.title"));
        card.addFull(hint(yabs.tr("wiz.doc.hint")));
        ButtonGroup g = new ButtonGroup();
        for (ChipToggle c : new ChipToggle[]{docOffer, docOrder, docInvoice, docNone}) {
            g.add(c);
            c.addActionListener(e -> documentMode());
        }
        docOffer.setSelected(true);
        card.addFull(row(docOffer, docOrder, docInvoice, docNone));

        Card opts = new Card(null).flat();
        opts.row(Card.field(yabs.tr("wiz.doc.docTitle"), docTitle));
        JPanel checks = new JPanel(new java.awt.GridLayout(0, 1, 0, ModernTheme.px(2)));
        checks.setOpaque(false);
        for (JCheckBox c : new JCheckBox[]{opt35a, opt14b, optRc}) {
            c.setOpaque(false);
            c.addActionListener(e -> updateSummary());
            checks.add(c);
        }
        opts.addFull(checks);
        docOptions.setOpaque(false);
        docOptions.add(opts, BorderLayout.CENTER);
        card.addFull(docOptions);

        summary.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border()),
                ModernTheme.padding(10, 12)));
        summary.setOpaque(true);
        summary.setBackground(ModernTheme.cardBackground());
        card.addFull(summary);
        return card;
    }

    private JComponent buttons() {
        problem.setForeground(mpv5.ui.modern.Applets.DANGER);
        JButton cancel = new JButton(yabs.tr("common.cancel"));
        cancel.addActionListener(e -> dispose());
        back.addActionListener(e -> show(step - 1));
        next.addActionListener(e -> forward());
        next.getActionMap().put("yabs.primary", new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                forward();
            }
        });
        getRootPane().setDefaultButton(null);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        right.add(cancel);
        right.add(back);
        right.add(next);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(problem, BorderLayout.CENTER);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    // ============================================================ behaviour
    private void customerMode() {
        customerCards.show(customerPanel, fresh.isSelected() ? "new" : "existing");
        problem.setText(" ");
        SwingUtilities.invokeLater(() -> (fresh.isSelected() ? prename : search).requestFocusInWindow());
    }

    private void choose(ContactHit h) {
        if (h == null) {
            return;
        }
        chosen = h;
        existing.setSelected(true);
        customerCards.show(customerPanel, "existing");
        int sites = HandwerkStore.loadSitesForContactSafe(h.id, true).size();
        chosenLabel.setText("<html><b>" + esc(h.displayName()) + "</b><br>" + esc(h.address())
                + (sites > 0 ? "<br><font color='" + hex(ModernTheme.muted()) + "'>" + esc(yabs.tr("wiz.customer.sites", sites)) + "</font>" : "")
                + "</html>");
        search.setVisible(false);
        chosenPanel.setVisible(true);
        ContactMeta cm = HandwerkStore.loadContactMetaSafe(h.id);
        kind.setSelectedItem(cm.customerKind);
        problem.setText(" ");
        revalidateAll();
    }

    private void addressMode() {
        boolean same = sameAddress.isSelected();
        if (same) {
            siteStreet.setText(fresh.isSelected() ? street.getText().trim() : chosen == null ? "" : chosen.street);
            siteZip.setText(fresh.isSelected() ? zip.getText().trim() : chosen == null ? "" : chosen.zip);
            siteCity.setText(fresh.isSelected() ? city.getText().trim() : chosen == null ? "" : chosen.city);
        }
        siteStreet.setEditable(!same);
        siteZip.setEditable(!same);
        siteCity.setEditable(!same);
    }

    private void documentMode() {
        docOptions.setVisible(!docNone.isSelected());
        if (docTitle.getText().trim().isEmpty()) {
            docTitle.setText(siteName.getText().trim());
        }
        updateSummary();
        revalidateAll();
    }

    private String customerKind() {
        return String.valueOf(kind.getSelectedItem());
    }

    private void forward() {
        String why = check(step);
        if (why != null) {
            problem.setText(why);
            return;
        }
        if (step < 2) {
            show(step + 1);
        } else {
            finish();
        }
    }

    /**
     * @return what is missing on the step, null if fine
     */
    private String check(int s) {
        if (s == 0) {
            if (existing.isSelected() && chosen == null) {
                return yabs.tr("wiz.err.customer");
            }
            if (fresh.isSelected() && name.getText().trim().isEmpty() && company.getText().trim().isEmpty()) {
                return yabs.tr("wiz.err.name");
            }
        } else if (s == 1) {
            if (siteName.getText().trim().isEmpty() && siteStreet.getText().trim().isEmpty()) {
                return yabs.tr("wiz.err.site");
            }
        }
        return null;
    }

    private void show(int s) {
        if (s < 0 || s > 2) {
            return;
        }
        int before = step;
        step = s;
        problem.setText(" ");
        if (s == 1 && before == 0) {
            prepareSite();
        }
        if (s == 2) {
            prepareDocument();
        }
        steps.show(stepPanel, String.valueOf(s));
        stepBar.setStep(s);
        back.setEnabled(s > 0);
        next.setText(s == 2 ? yabs.tr("wiz.finish") : yabs.tr("wiz.next"));
        SwingUtilities.invokeLater(() -> {
            if (s == 0) {
                (existing.isSelected() ? search : prename).requestFocusInWindow();
            } else if (s == 1) {
                siteName.requestFocusInWindow();
            } else {
                docTitle.requestFocusInWindow();
            }
        });
    }

    private boolean sitePrepared;
    private String preparedKind;

    private void prepareSite() {
        if (!sitePrepared) {
            sitePrepared = true;
            Settings cfg = Settings.load();
            try {
                projectNo.setText(HandwerkStore.nextProjectNo(HandwerkStore.connection(), LocalDate.now().getYear()));
            } catch (Exception e) {
                Log.Debug(ProjectWizard.class, e);
            }
            contract.setSelectedItem(cfg.defaultContractType);
        }
        //private customers: usually no retention
        if (!customerKind().equals(preparedKind)) {
            preparedKind = customerKind();
            Settings cfg = Settings.load();
            BigDecimal r = HandwerkStore.CUSTOMER_PRIVATE.equals(preparedKind) ? BigDecimal.ZERO : cfg.defaultRetentionPercent;
            retention.setText(r.stripTrailingZeros().toPlainString());
        }
        addressMode();
    }

    private String optionsKind;

    private void prepareDocument() {
        if (docTitle.getText().trim().isEmpty()) {
            docTitle.setText(siteName.getText().trim());
        }
        if (!customerKind().equals(optionsKind)) {
            optionsKind = customerKind();
            boolean priv = HandwerkStore.CUSTOMER_PRIVATE.equals(optionsKind);
            opt35a.setSelected(priv);
            opt14b.setSelected(priv);
            optRc.setSelected(HandwerkStore.CUSTOMER_CONSTRUCTION_13B.equals(optionsKind));
        }
        documentMode();
    }

    private int documentType() {
        if (docOrder.isSelected()) {
            return Constants.TYPE_ORDER;
        }
        if (docInvoice.isSelected()) {
            return Constants.TYPE_INVOICE;
        }
        if (docNone.isSelected()) {
            return NO_DOCUMENT;
        }
        return Constants.TYPE_OFFER;
    }

    private void updateSummary() {
        String customer = fresh.isSelected()
                ? yabs.tr("wiz.sum.newCustomer", (prename.getText().trim() + " " + name.getText().trim()).trim().isEmpty()
                ? company.getText().trim() : (prename.getText().trim() + " " + name.getText().trim()).trim())
                : chosen == null ? "" : chosen.displayName();
        StringBuilder sb = new StringBuilder("<html><b>").append(esc(yabs.tr("wiz.sum.title"))).append("</b><br>");
        sb.append("✓ ").append(esc(yabs.tr("wiz.sum.customer"))).append(": ").append(esc(customer))
                .append(" (").append(esc(HandwerkUi.customerKindLabel(customerKind(), yabs))).append(")<br>");
        String site = (projectNo.getText().trim() + " " + siteName.getText().trim()).trim();
        sb.append("✓ ").append(esc(yabs.tr("wiz.sum.site"))).append(": ").append(esc(site));
        String addr = (siteStreet.getText().trim() + ", " + siteZip.getText().trim() + " " + siteCity.getText().trim()).trim();
        if (addr.length() > 1 && !addr.equals(",")) {
            sb.append(" – ").append(esc(addr.replaceAll("^,\\s*|,\\s*$", "")));
        }
        sb.append("<br>");
        int t = documentType();
        if (t != NO_DOCUMENT) {
            sb.append("✓ ").append(esc(docLabel(t, yabs))).append(": ").append(esc(docTitle.getText().trim()));
            List<String> o = new ArrayList<String>();
            if (opt35a.isSelected()) {
                o.add("§ 35a");
            }
            if (opt14b.isSelected()) {
                o.add("§ 14b");
            }
            if (optRc.isSelected()) {
                o.add("Reverse Charge");
            }
            if (!o.isEmpty()) {
                sb.append(" (").append(esc(String.join(", ", o))).append(")");
            }
            sb.append("<br><font color='").append(hex(ModernTheme.muted())).append("'>")
                    .append(esc(yabs.tr("wiz.sum.opens"))).append("</font>");
        }
        summary.setText(sb.append("</html>").toString());
    }

    private void finish() {
        try {
            Contact c;
            if (fresh.isSelected()) {
                c = ChooseCustomerDialog.createContact(name.getText().trim(), prename.getText().trim(),
                        company.getText().trim(), street.getText().trim(), zip.getText().trim(), city.getText().trim(),
                        mail.getText().trim());
                if (c == null) {
                    problem.setText(yabs.tr("wiz.err.saveCustomer"));
                    return;
                }
            } else {
                c = (Contact) DatabaseObject.getObject(Context.getContact(), chosen.id);
            }
            ContactMeta cm = HandwerkStore.loadContactMetaSafe(c.__getIDS());
            cm.contactId = c.__getIDS();
            cm.customerKind = customerKind();
            HandwerkStore.saveContactMeta(HandwerkStore.connection(), cm);

            Site s = new Site();
            s.contactId = c.__getIDS();
            s.projectNo = projectNo.getText().trim();
            s.siteName = siteName.getText().trim();
            s.street = siteStreet.getText().trim();
            s.zip = siteZip.getText().trim();
            s.city = siteCity.getText().trim();
            s.contractType = String.valueOf(contract.getSelectedItem());
            s.warrantyYears = HandwerkStore.CONTRACT_VOB_B.equals(s.contractType) ? 4 : 5;
            s.retentionPercent = HandwerkStore.parseDecimal(retention.getText(), BigDecimal.ZERO);
            s.retentionBasis = Settings.load().defaultRetentionBasis;
            s.notes = notes.getText().trim();
            HandwerkStore.saveSite(HandwerkStore.connection(), s);
            created = s;

            int t = documentType();
            if (t != NO_DOCUMENT) {
                Item item = createDocument(c, s, t, docTitle.getText().trim(),
                        opt35a.isSelected(), opt14b.isSelected(), optRc.isSelected());
                mpv5.YabsViewProxy.instance().addTab(item, true);
                yabs.notify(yabs.tr("wiz.done.doc", s.displayLabel(), docLabel(t, yabs)), item);
            } else {
                yabs.notify(yabs.tr("wiz.done", s.displayLabel()));
            }
            dispose();
        } catch (Exception ex) {
            Log.Debug(ProjectWizard.class, ex);
            problem.setText(ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
    }

    // ============================================================= shared
    /**
     * Creates and saves an empty document for the site and assigns it
     *
     * @return the saved document
     * @throws Exception if it could not be saved
     */
    static Item createDocument(Contact customer, Site site, int type, String title,
            boolean credit35a, boolean notice14b, boolean reverseCharge) throws Exception {
        BelegWizardState st = new BelegWizardState();
        st.setItemType(type);
        st.setReceiver(customer);
        st.setTitle(title == null || title.trim().isEmpty() ? site.displayLabel() : title.trim());
        Item item = BelegWizardService.buildDraftItem(st, null);
        if (!item.save()) {
            throw new IllegalStateException("Document could not be saved");
        }
        ItemMeta im = new ItemMeta();
        im.itemId = item.__getIDS();
        im.siteId = site.id;
        im.siteSnapshot = site.displayLabel();
        im.laborTaxCreditEnabled = credit35a;
        im.privateRetentionNotice = notice14b;
        im.reverseChargeEnabled = reverseCharge;
        im.retentionPercent = site.retentionPercent;
        im.retentionBasis = site.retentionBasis;
        HandwerkStore.saveItemMeta(HandwerkStore.connection(), im);
        try {
            return (Item) DatabaseObject.getObject(mpv5.handler.ItemService.contextOf(type), item.__getIDS(), true);
        } catch (Exception e) {
            return item;
        }
    }

    /**
     * Creates a document for an existing site with the options that fit the
     * customer, and opens it
     */
    static Item createDocumentFor(Site site, int type, ExtensionContext yabs) {
        try {
            Contact c = (Contact) DatabaseObject.getObject(Context.getContact(), site.contactId);
            String kind = HandwerkStore.loadContactMetaSafe(site.contactId).customerKind;
            boolean priv = HandwerkStore.CUSTOMER_PRIVATE.equals(kind);
            Item item = createDocument(c, site, type, site.siteName, priv, priv,
                    HandwerkStore.CUSTOMER_CONSTRUCTION_13B.equals(kind));
            mpv5.YabsViewProxy.instance().addTab(item, true);
            yabs.notify(yabs.tr("hub.created", docLabel(type, yabs), site.displayLabel()), item);
            return item;
        } catch (Exception ex) {
            Log.Debug(ProjectWizard.class, ex);
            yabs.error(ex.getMessage() == null ? ex.toString() : ex.getMessage());
            return null;
        }
    }

    static String docLabel(int type, ExtensionContext yabs) {
        switch (type) {
            case Constants.TYPE_OFFER:
                return yabs.tr("doc.offer");
            case Constants.TYPE_ORDER:
                return yabs.tr("doc.order");
            case Constants.TYPE_INVOICE:
                return yabs.tr("doc.invoice");
            default:
                return yabs.tr("doc.other");
        }
    }

    // ============================================================ helpers
    private void revalidateAll() {
        getContentPane().revalidate();
        getContentPane().repaint();
    }

    private static JPanel row(JComponent... cs) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        p.setOpaque(false);
        for (JComponent c : cs) {
            p.add(c);
        }
        return p;
    }

    static JLabel hint(String text) {
        JLabel l = new JLabel("<html>" + esc(text) + "</html>");
        l.setForeground(ModernTheme.muted());
        return l;
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    /**
     * The numbered steps on top: done ones with a check, the current one in
     * the accent color
     */
    private static final class StepBar extends JPanel {

        private static final long serialVersionUID = 1L;
        private final String[] titles;
        private int current;

        StepBar(String... titles) {
            this.titles = titles;
            setOpaque(false);
            setPreferredSize(new Dimension(10, ModernTheme.px(40)));
        }

        void setStep(int s) {
            current = s;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int n = titles.length;
            int w = getWidth() / n;
            int d = ModernTheme.px(26);
            int y = (getHeight() - d) / 2;
            Font bold = ModernTheme.font(0, Font.BOLD);
            Font plain = ModernTheme.font(0, Font.PLAIN);
            for (int i = 0; i < n; i++) {
                int x = i * w;
                boolean done = i < current;
                boolean now = i == current;
                Color c = now || done ? ModernTheme.accent() : ModernTheme.border();
                //the line to the next step
                if (i < n - 1) {
                    g2.setColor(done ? ModernTheme.accent() : ModernTheme.border());
                    g2.fillRect(x + w - ModernTheme.px(30), y + d / 2 - 1, ModernTheme.px(22), ModernTheme.px(2));
                }
                g2.setColor(now || done ? c : ModernTheme.cardBackground());
                g2.fillOval(x, y, d, d);
                g2.setColor(c);
                g2.drawOval(x, y, d - 1, d - 1);
                g2.setFont(bold);
                String num = done ? "✓" : String.valueOf(i + 1);
                java.awt.FontMetrics fm = g2.getFontMetrics();
                g2.setColor(now || done ? Color.WHITE : ModernTheme.muted());
                g2.drawString(num, x + (d - fm.stringWidth(num)) / 2, y + (d + fm.getAscent() - fm.getDescent()) / 2);
                g2.setFont(now ? bold : plain);
                g2.setColor(now ? ModernTheme.foreground() : ModernTheme.muted());
                fm = g2.getFontMetrics();
                g2.drawString(titles[i], x + d + ModernTheme.px(8), y + (d + fm.getAscent() - fm.getDescent()) / 2);
            }
            g2.dispose();
        }
    }
}
