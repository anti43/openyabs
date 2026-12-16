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
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.SetupPage;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.globals.Constants;
import mpv5.handler.ItemService;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.panels.DataPanel;
import org.openyabs.handwerk.BoqDocument.BoqPosition;
import org.openyabs.handwerk.HandwerkStore.ContactMeta;
import org.openyabs.handwerk.HandwerkStore.ItemMeta;
import org.openyabs.handwerk.HandwerkStore.LineCostType;
import org.openyabs.handwerk.HandwerkStore.Measurement;
import org.openyabs.handwerk.HandwerkStore.Settings;
import org.openyabs.handwerk.HandwerkStore.Site;
import org.openyabs.handwerk.HandwerkStore.TimeSheet;
import org.openyabs.handwerk.HandwerkValidator.LaborSplitSummary;
import org.openyabs.handwerk.HandwerkValidator.LineInput;
import org.openyabs.handwerk.HandwerkValidator.RetentionResult;

/**
 * Localized Swing UI for the Skilled Trades &amp; Construction /
 * Handwerksbetriebe plugin: settings page, Contact &amp; Item banners,
 * site/certificate/compliance/§ 35a/BoQ/measurement/time-sheet dialogs, and
 * 4-tab overview dashboard.
 */
final class HandwerkUi {


    private HandwerkUi() {
    }

    // --------------------------------------------------------- settings page

    static JComponent settingsPage(final ExtensionContext yabs, final HandwerkPlugin plugin) {
        final Settings s = Settings.load();

        final JTextField chamberNameField = new JTextField(s.chamberName, 24);
        final JTextField chamberNoField = new JTextField(s.chamberNumber, 16);
        final JTextField freiTaxField = new JTextField(s.ownFreistellungTaxNo, 18);
        final JTextField freiSecField = new JTextField(s.ownFreistellungSecNo, 18);
        final JTextField freiUntilField = new JTextField(s.ownFreistellungValidUntil, 12);
        final JTextField ustUntilField = new JTextField(s.ownUst1TgValidUntil, 12);

        final JTextField rateMasterField = new JTextField(s.rateMaster.toPlainString(), 10);
        final JTextField rateJourneyField = new JTextField(s.rateJourneyman.toPlainString(), 10);
        final JTextField rateApprenticeField = new JTextField(s.rateApprentice.toPlainString(), 10);
        final JTextField rateTravelField = new JTextField(s.rateTravel.toPlainString(), 10);
        final JTextField markupField = new JTextField(s.datanormMarkupPercent.toPlainString(), 8);

        final JComboBox<String> contractBox = new JComboBox<String>(new String[]{
            HandwerkStore.CONTRACT_BGB, HandwerkStore.CONTRACT_VOB_B
        });
        contractBox.setSelectedItem(s.defaultContractType);
        final JTextField retPctField = new JTextField(s.defaultRetentionPercent.toPlainString(), 8);
        final JComboBox<String> retBasisBox = new JComboBox<String>(new String[]{
            HandwerkStore.BASIS_GROSS, HandwerkStore.BASIS_NET
        });
        retBasisBox.setSelectedItem(s.defaultRetentionBasis);
        final JTextField leadDaysField = new JTextField(String.valueOf(s.certLeadDays), 6);
        final JCheckBox warnBox = new JCheckBox(yabs.tr("settings.warnOnSave"), s.warnOnSave);

        Runnable applySettings = () -> {
            s.chamberName = chamberNameField.getText().trim();
            s.chamberNumber = chamberNoField.getText().trim();
            s.ownFreistellungTaxNo = freiTaxField.getText().trim();
            s.ownFreistellungSecNo = freiSecField.getText().trim();
            s.ownFreistellungValidUntil = freiUntilField.getText().trim();
            s.ownUst1TgValidUntil = ustUntilField.getText().trim();
            s.rateMaster = HandwerkStore.parseDecimal(rateMasterField.getText(), s.rateMaster);
            s.rateJourneyman = HandwerkStore.parseDecimal(rateJourneyField.getText(), s.rateJourneyman);
            s.rateApprentice = HandwerkStore.parseDecimal(rateApprenticeField.getText(), s.rateApprentice);
            s.rateTravel = HandwerkStore.parseDecimal(rateTravelField.getText(), s.rateTravel);
            s.datanormMarkupPercent = HandwerkStore.parseDecimal(markupField.getText(), s.datanormMarkupPercent);
            s.defaultContractType = String.valueOf(contractBox.getSelectedItem());
            s.defaultRetentionPercent = HandwerkStore.parseDecimal(retPctField.getText(), s.defaultRetentionPercent);
            s.defaultRetentionBasis = String.valueOf(retBasisBox.getSelectedItem());
            s.certLeadDays = HandwerkStore.parseInt(leadDaysField.getText(), s.certLeadDays);
            s.warnOnSave = warnBox.isSelected();
            s.save();
        };

        SetupPage page = new SetupPage(yabs.tr("setup.title"), yabs.tr("setup.subtitle"));
        if (plugin != null) {
            String cardTitle = yabs.tr("setup.imports.title");
            JButton importCatalogBtn = new PrimaryButton(yabs.tr("cmd.importCatalog.title"), null);
            importCatalogBtn.addActionListener(e -> {
                applySettings.run();
                yabs.background(() -> plugin.importStarterCatalog(yabs), msg -> yabs.popup(msg));
            });
            page.action(cardTitle, importCatalogBtn, yabs.tr("cmd.importCatalog.title"), yabs.tr("cmd.importCatalog.desc"));

            JButton importDatanormBtn = new JButton(yabs.tr("cmd.importDatanorm.title"));
            importDatanormBtn.addActionListener(e -> {
                applySettings.run();
                plugin.importDatanorm(yabs);
            });
            page.action(cardTitle, importDatanormBtn, yabs.tr("cmd.importDatanorm.title"), yabs.tr("cmd.importDatanorm.desc"));

            JButton importTemplatesBtn = new JButton(yabs.tr("cmd.importTemplates.title"));
            importTemplatesBtn.addActionListener(e -> yabs.background(() -> plugin.importTemplates(yabs), msg -> yabs.popup(msg)));
            page.action(cardTitle, importTemplatesBtn, yabs.tr("cmd.importTemplates.title"), yabs.tr("cmd.importTemplates.desc"));

            JButton useTemplatesBtn = new JButton(yabs.tr("setup.useTemplates.button"));
            useTemplatesBtn.addActionListener(e -> plugin.askTemplateUse(useTemplatesBtn, yabs));
            page.action(cardTitle, useTemplatesBtn, yabs.tr("setup.useTemplates.button"), yabs.tr("setup.useTemplates.desc"));
        }
        page.card(new Card(yabs.tr("setup.card.company"))
                .row(Card.field(yabs.tr("settings.chamberName"), ModernTheme.roomy(chamberNameField), 2), Card.field(yabs.tr("settings.chamberNumber"), ModernTheme.roomy(chamberNoField), 1))
                .row(Card.field(yabs.tr("settings.ownFreistellungTaxNo"), ModernTheme.roomy(freiTaxField)), Card.field(yabs.tr("settings.ownFreistellungSecNo"), ModernTheme.roomy(freiSecField)))
                .row(Card.field(yabs.tr("settings.ownFreistellungValidUntil"), ModernTheme.roomy(freiUntilField)), Card.field(yabs.tr("settings.ownUst1TgValidUntil"), ModernTheme.roomy(ustUntilField))));
        page.card(new Card(yabs.tr("setup.card.rates"))
                .row(Card.field(yabs.tr("settings.rateMaster"), ModernTheme.roomy(rateMasterField)), Card.field(yabs.tr("settings.rateJourneyman"), ModernTheme.roomy(rateJourneyField)),
                        Card.field(yabs.tr("settings.rateApprentice"), ModernTheme.roomy(rateApprenticeField)))
                .row(Card.field(yabs.tr("settings.rateTravel"), ModernTheme.roomy(rateTravelField)), Card.field(yabs.tr("settings.datanormMarkup"), ModernTheme.roomy(markupField)),
                        Card.field(" ", new JPanel() {{ setOpaque(false); }})));
        page.card(new Card(yabs.tr("setup.card.contract"))
                .row(Card.field(yabs.tr("settings.defaultContractType"), ModernTheme.roomyCombo(contractBox)), Card.field(yabs.tr("settings.defaultRetentionPercent"), ModernTheme.roomy(retPctField)),
                        Card.field(yabs.tr("settings.defaultRetentionBasis"), ModernTheme.roomyCombo(retBasisBox)))
                .row(Card.field(yabs.tr("settings.certLeadDays"), ModernTheme.roomy(leadDaysField), 1), Card.field(" ", SetupPage.plain(warnBox), 2))
                .addFull(Applets.hint(yabs.tr("settings.info"))));

        PrimaryButton saveBtn = SetupPage.saveButton(yabs.tr("common.save"));
        saveBtn.addActionListener(e -> {
            applySettings.run();
            yabs.notify(yabs.tr("settings.saved"));
        });
        return page.build(saveBtn);
    }

    // --------------------------------------------------------------- banners

    static void decorate(final DataPanel panel, final ExtensionContext yabs) {
        if (panel == null) {
            return;
        }
        DatabaseObject owner = panel.getDataOwner();
        if (owner instanceof Contact && owner.__getIDS() > 0) {
            decorateContact(panel, (Contact) owner, yabs);
        } else if (owner instanceof Item && owner.__getIDS() > 0 && isTradesDocType(((Item) owner).__getInttype())) {
            decorateItem(panel, (Item) owner, yabs);
        }
    }

    static boolean isTradesDocType(int type) {
        return type == Constants.TYPE_OFFER
                || type == Constants.TYPE_ORDER
                || type == Constants.TYPE_INVOICE
                || type == Constants.TYPE_CREDIT
                || type == Constants.TYPE_DEPOSIT
                || type == Constants.TYPE_PART_PAYMENT;
    }

    private static void decorateContact(final DataPanel panel, final Contact contact, final ExtensionContext yabs) {
        ContactMeta cm = HandwerkStore.loadContactMetaSafe(contact.__getIDS());
        List<Site> sites = HandwerkStore.loadSitesForContactSafe(contact.__getIDS(), false);
        StringBuilder sb = new StringBuilder();
        sb.append(customerKindLabel(cm.customerKind, yabs));
        sb.append(" \u00b7 ");
        if (sites.isEmpty()) {
            sb.append(yabs.tr("banner.contact.noSites"));
        } else {
            sb.append(yabs.tr("banner.contact.sitesCount", sites.size()));
            sb.append(": ").append(sites.get(0).displayLabel());
            if (sites.size() > 1) {
                sb.append(" (+").append(sites.size() - 1).append(")");
            }
        }
        if (!cm.reverseChargeCertUntil.isEmpty()) {
            boolean exp = HandwerkValidator.isCertificateExpired(cm.reverseChargeCertUntil, LocalDate.now());
            sb.append(" \u00b7 USt 1 TG: ").append(cm.reverseChargeCertUntil)
                    .append(exp ? " [" + yabs.tr("status.expired") + "]" : "");
        }

        JButton manageBtn = new JButton(yabs.tr("banner.contact.btn"));
        manageBtn.addActionListener(e -> {
            openContactSitesDialog(panel instanceof Component ? (Component) panel : null, contact, yabs);
            decorateContact(panel, contact, yabs);
        });
        JButton projectBtn = new JButton(yabs.tr("banner.contact.newProject"));
        projectBtn.setToolTipText(yabs.tr("hub.btn.new.tip"));
        projectBtn.addActionListener(e -> {
            Site created = ProjectWizard.open(panel instanceof Component ? (Component) panel : null, yabs, contact);
            if (created != null) {
                decorateContact(panel, contact, yabs);
                HandwerkHub.refreshOpen();
            }
        });
        JButton hubBtn = new JButton(yabs.tr("banner.openHub"));
        hubBtn.addActionListener(e -> HandwerkHub.open(yabs));
        panel.setPluginBanner(banner(yabs.tr("banner.title"), sb.toString(), null, projectBtn, manageBtn, hubBtn));
    }

    private static void decorateItem(final DataPanel panel, final Item item, final ExtensionContext yabs) {
        ItemMeta im = HandwerkStore.loadItemMetaSafe(item.__getIDS());
        Site site = HandwerkStore.loadSiteSafe(im.siteId);
        BoqDocument boq = HandwerkStore.loadBoqForItemSafe(item.__getIDS());

        StringBuilder sb = new StringBuilder();
        if (site != null) {
            sb.append(site.displayLabel());
        } else if (!im.siteSnapshot.isEmpty()) {
            sb.append(im.siteSnapshot);
        } else {
            sb.append(yabs.tr("banner.item.noSite"));
        }
        if (im.reverseChargeEnabled) {
            sb.append(" \u00b7 Reverse Charge");
        }
        if (im.laborTaxCreditEnabled) {
            LaborSplitSummary sp = HandwerkValidator.computeLaborSplit(
                    HandwerkPlugin.lineInputsOf(item),
                    HandwerkStore.loadLineCostTypesSafe(item.__getIDS()),
                    BigDecimal.ZERO);
            sb.append(" \u00b7 Lohnanteil: ").append(sp.laborGross.toPlainString());
        }
        if (im.retentionPercent != null && im.retentionPercent.signum() > 0) {
            RetentionResult ret = HandwerkValidator.computeRetention(item.getNetAfterDiscount(), item.getGrossAmount(), im);
            sb.append(" \u00b7 ").append(yabs.tr("banner.item.retention",
                    im.retentionPercent.toPlainString(), ret.retentionAmount.toPlainString()));
        }
        if (boq != null) {
            sb.append(" \u00b7 BoQ: ").append(boq.positions.size()).append(" Pos.");
        }

        Component comp = panel instanceof Component ? (Component) panel : null;

        JButton metaBtn = new JButton(yabs.tr("banner.item.metaBtn"));
        metaBtn.addActionListener(e -> {
            if (editItemMetaDialog(comp, item, yabs)) {
                decorateItem(panel, item, yabs);
            }
        });

        JButton tsBtn = new JButton(yabs.tr("banner.item.tsBtn"));
        tsBtn.addActionListener(e -> {
            openTimeSheetsDialog(comp, item, yabs);
            decorateItem(panel, item, yabs);
        });

        JButton measBtn = new JButton(yabs.tr("banner.item.measBtn"));
        measBtn.addActionListener(e -> {
            openMeasurementsDialog(comp, item, yabs);
            decorateItem(panel, item, yabs);
        });

        //the rest in one menu: the banner stays one line
        javax.swing.JPopupMenu more = new javax.swing.JPopupMenu();
        menuItem(more, yabs.tr("banner.item.boqBtn"), () -> {
            openBoqDialog(comp, item, yabs);
            decorateItem(panel, item, yabs);
        });
        menuItem(more, yabs.tr("banner.item.splitBtn"), () -> {
            editLineCostTypesDialog(comp, item, yabs);
            decorateItem(panel, item, yabs);
        });
        menuItem(more, yabs.tr("banner.item.checkBtn"), () -> {
            List<String> warnings = HandwerkPlugin.validateItem(item, yabs);
            showValidationResult(comp, warnings, yabs);
        });
        if (WarehouseLink.available()) {
            more.addSeparator();
            menuItem(more, yabs.tr("banner.item.materialBook"), () -> {
                if (WarehouseLink.bookFor(comp, item) > 0) {
                    yabs.refreshView(item);
                }
                decorateItem(panel, item, yabs);
            });
        }
        more.addSeparator();
        menuItem(more, yabs.tr("banner.openHub"), () -> HandwerkHub.open(yabs));
        JButton moreBtn = mpv5.ui.modern.DropDown.install(new JButton(yabs.tr("banner.more") + " \u25be"), more, 0);

        //material taken from the warehouse for the order and not billed yet
        JComponent material = null;
        int open = WarehouseLink.unbilled(item);
        if (open > 0) {
            JButton take = new JButton(yabs.tr("banner.item.materialTake"));
            take.setToolTipText(yabs.tr("banner.item.materialTake.tip"));
            take.addActionListener(e -> {
                int added = WarehouseLink.takeInto(item, yabs);
                if (added > 0) {
                    yabs.refreshView(item);
                }
                decorateItem(panel, item, yabs);
            });
            material = chip(yabs.tr("banner.item.material", open), take);
        }

        panel.setPluginBanner(banner(yabs.tr("banner.title"), sb.toString(), material, metaBtn, tsBtn, measBtn, moreBtn));
    }

    private static javax.swing.JMenuItem menuItem(javax.swing.JPopupMenu m, String text, Runnable r) {
        javax.swing.JMenuItem i = new javax.swing.JMenuItem(text);
        i.addActionListener(e -> r.run());
        m.add(i);
        return i;
    }

    /**
     * The strip on top of a contact or document: "Handwerk", the facts, an
     * optional highlighted hint and the actions. Colors from the theme (light
     * and dark).
     */
    private static JPanel banner(String title, String facts, JComponent hint, JButton... buttons) {
        Color accent = ModernTheme.accent();
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        p.setBackground(ModernTheme.blend(accent, ModernTheme.cardBackground(), ModernTheme.isDark() ? 0.85f : 0.93f));
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, ModernTheme.px(4), 0, 0, accent),
                ModernTheme.padding(6, 12)));
        JLabel t = new JLabel(title);
        t.setFont(ModernTheme.font(1, java.awt.Font.BOLD));
        t.setForeground(accent);
        JLabel f = new JLabel(facts);
        f.setForeground(ModernTheme.foreground());
        f.setToolTipText(facts);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(10), 0));
        left.setOpaque(false);
        left.add(t);
        left.add(f);
        if (hint != null) {
            left.add(hint);
        }
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        right.setOpaque(false);
        for (JButton b : buttons) {
            right.add(b);
        }
        p.add(left, BorderLayout.CENTER);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    /**
     * A highlighted hint with an action (e.g. material not billed)
     */
    private static JComponent chip(String text, JButton action) {
        Color amber = new Color(180, 120, 0);
        JPanel c = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        c.setBackground(ModernTheme.blend(amber, ModernTheme.cardBackground(), ModernTheme.isDark() ? 0.7f : 0.82f));
        c.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(
                ModernTheme.blend(amber, ModernTheme.cardBackground(), 0.45f)), ModernTheme.padding(1, 8)));
        JLabel l = new JLabel("\u25cf " + text);
        l.setForeground(ModernTheme.isDark() ? ModernTheme.blend(amber, Color.WHITE, 0.4f) : amber.darker());
        c.add(l);
        action.putClientProperty("JButton.buttonType", "borderless");
        c.add(action);
        return c;
    }

    // ----------------------------------------- contact sites & certificates

    static void openContactSitesDialog(Component parent, final Contact contact, final ExtensionContext yabs) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog dialog = new JDialog(owner, yabs.tr("contact.dialog.title", contact.__getCname()),
                JDialog.ModalityType.APPLICATION_MODAL);

        final ContactMeta cm = HandwerkStore.loadContactMetaSafe(contact.__getIDS());
        final JComboBox<String> kindBox = new JComboBox<String>(new String[]{
            HandwerkStore.CUSTOMER_PRIVATE,
            HandwerkStore.CUSTOMER_COMMERCIAL,
            HandwerkStore.CUSTOMER_CONSTRUCTION_13B,
            HandwerkStore.CUSTOMER_PUBLIC
        });
        kindBox.setSelectedItem(cm.customerKind);
        final JTextField ustNoField = new JTextField(cm.reverseChargeCertNo, 14);
        final JTextField ustUntilField = new JTextField(cm.reverseChargeCertUntil, 10);
        final JTextField freiTaxField = new JTextField(cm.withholdingExemptionTaxNo, 14);
        final JTextField freiSecField = new JTextField(cm.withholdingExemptionSecNo, 14);
        final JTextField freiUntilField = new JTextField(cm.withholdingExemptionUntil, 10);

        JPanel certPanel = new JPanel(new GridBagLayout());
        certPanel.setBorder(BorderFactory.createTitledBorder(yabs.tr("contact.certs.title")));
        GridBagConstraints g = gbc();
        int r = 0;
        addRow(certPanel, g, r++, yabs.tr("contact.customerKind"), kindBox);
        addRow(certPanel, g, r++, yabs.tr("contact.ust1tgNo"), ustNoField);
        addRow(certPanel, g, r++, yabs.tr("contact.ust1tgUntil"), ustUntilField);
        addRow(certPanel, g, r++, yabs.tr("contact.freistellungTaxNo"), freiTaxField);
        addRow(certPanel, g, r++, yabs.tr("contact.freistellungSecNo"), freiSecField);
        addRow(certPanel, g, r++, yabs.tr("contact.freistellungUntil"), freiUntilField);

        JButton saveCertsBtn = new JButton(yabs.tr("contact.certs.save"));
        saveCertsBtn.addActionListener(e -> {
            cm.customerKind = String.valueOf(kindBox.getSelectedItem());
            cm.reverseChargeCertNo = ustNoField.getText().trim();
            cm.reverseChargeCertUntil = ustUntilField.getText().trim();
            cm.withholdingExemptionTaxNo = freiTaxField.getText().trim();
            cm.withholdingExemptionSecNo = freiSecField.getText().trim();
            cm.withholdingExemptionUntil = freiUntilField.getText().trim();
            try {
                HandwerkStore.saveContactMeta(HandwerkStore.connection(), cm);
                yabs.notify(yabs.tr("contact.certs.saved"));
            } catch (Exception ex) {
                Log.Debug(HandwerkUi.class, ex);
                yabs.error(ex.getMessage());
            }
        });
        g.gridx = 1;
        g.gridy = r;
        g.anchor = GridBagConstraints.EAST;
        certPanel.add(saveCertsBtn, g);

        final DefaultTableModel model = new DefaultTableModel(new Object[]{
            yabs.tr("site.col.projectNo"),
            yabs.tr("site.col.name"),
            yabs.tr("site.col.address"),
            yabs.tr("site.col.contract"),
            yabs.tr("site.col.warrantyUntil"),
            yabs.tr("site.col.maintenanceDue"),
            yabs.tr("site.col.status")
        }, 0) {
            @Override
            public boolean isCellEditable(int row, int col) {
                return false;
            }
        };
        final JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        @SuppressWarnings("unchecked")
        final List<Site>[] holder = new List[1];

        Runnable reload = () -> {
            model.setRowCount(0);
            holder[0] = HandwerkStore.loadSitesForContactSafe(contact.__getIDS(), true);
            for (Site s : holder[0]) {
                model.addRow(new Object[]{
                    s.projectNo, s.siteName, s.formattedAddress(),
                    s.contractType, s.warrantyUntil, s.maintenanceDue,
                    s.archived ? yabs.tr("status.archived") : yabs.tr("status.active")
                });
            }
        };
        reload.run();

        JButton addSiteBtn = new JButton(yabs.tr("common.add"));
        addSiteBtn.addActionListener(e -> {
            Settings cfg = Settings.load();
            Site s = new Site();
            s.contactId = contact.__getIDS();
            s.contractType = cfg.defaultContractType;
            s.retentionPercent = cfg.defaultRetentionPercent;
            s.retentionBasis = cfg.defaultRetentionBasis;
            s.warrantyYears = HandwerkStore.CONTRACT_VOB_B.equalsIgnoreCase(cfg.defaultContractType) ? 4 : 5;
            if (editSiteDialog(dialog, s, yabs)) {
                reload.run();
            }
        });

        JButton editSiteBtn = new JButton(yabs.tr("common.edit"));
        editSiteBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0 && row < holder[0].size()) {
                if (editSiteDialog(dialog, holder[0].get(row), yabs)) {
                    reload.run();
                }
            }
        });

        JButton deleteSiteBtn = new JButton(yabs.tr("common.delete"));
        deleteSiteBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0 && row < holder[0].size()) {
                Site s = holder[0].get(row);
                int choice = JOptionPane.showConfirmDialog(dialog,
                        yabs.tr("site.delete.confirm", s.displayLabel()),
                        yabs.tr("common.delete"), JOptionPane.YES_NO_OPTION);
                if (choice == JOptionPane.YES_OPTION) {
                    try {
                        HandwerkStore.deleteSite(HandwerkStore.connection(), s.id);
                        reload.run();
                    } catch (Exception ex) {
                        Log.Debug(HandwerkUi.class, ex);
                        yabs.error(ex.getMessage());
                    }
                }
            }
        });

        JButton closeBtn = new JButton(yabs.tr("common.close"));
        closeBtn.addActionListener(e -> dialog.dispose());

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        btnPanel.add(addSiteBtn);
        btnPanel.add(editSiteBtn);
        btnPanel.add(deleteSiteBtn);
        btnPanel.add(closeBtn);

        JPanel sitesPanel = new JPanel(new BorderLayout(6, 6));
        sitesPanel.setBorder(BorderFactory.createTitledBorder(yabs.tr("site.list.title")));
        sitesPanel.add(new JScrollPane(table), BorderLayout.CENTER);
        sitesPanel.add(btnPanel, BorderLayout.SOUTH);

        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        root.add(certPanel, BorderLayout.NORTH);
        root.add(sitesPanel, BorderLayout.CENTER);

        dialog.setContentPane(root);
        fit(dialog, owner, 860, 560);
        dialog.setVisible(true);
    }

    static boolean editSiteDialog(Window owner, final Site site, final ExtensionContext yabs) {
        final JDialog d = new JDialog(owner, yabs.tr("site.edit.title"), JDialog.ModalityType.APPLICATION_MODAL);
        final boolean[] saved = {false};

        final JTextField projectNoField = new JTextField(site.projectNo, 16);
        final JTextField nameField = new JTextField(site.siteName, 24);
        final JTextField streetField = new JTextField(site.street, 24);
        final JTextField zipField = new JTextField(site.zip, 8);
        final JTextField cityField = new JTextField(site.city, 18);
        final JTextField countryField = new JTextField(site.country, 6);
        final JComboBox<String> contractBox = new JComboBox<String>(new String[]{
            HandwerkStore.CONTRACT_BGB, HandwerkStore.CONTRACT_VOB_B
        });
        contractBox.setSelectedItem(site.contractType);
        final JTextField retPctField = new JTextField(site.retentionPercent.toPlainString(), 8);
        final JComboBox<String> retBasisBox = new JComboBox<String>(new String[]{
            HandwerkStore.BASIS_GROSS, HandwerkStore.BASIS_NET
        });
        retBasisBox.setSelectedItem(site.retentionBasis);
        final JTextField accField = new JTextField(site.acceptanceDate, 12);
        final JTextField wYearsField = new JTextField(String.valueOf(site.warrantyYears > 0 ? site.warrantyYears : 5), 6);
        final JTextField wUntilField = new JTextField(site.warrantyUntil, 12);
        final JTextField maintField = new JTextField(site.maintenanceDue, 12);
        final JCheckBox archivedBox = new JCheckBox(yabs.tr("status.archived"), site.archived);
        final JTextArea notesArea = new JTextArea(site.notes, 3, 24);

        JButton calcWarrantyBtn = new JButton(yabs.tr("site.calcWarranty"));
        calcWarrantyBtn.addActionListener(e -> {
            int y = HandwerkStore.parseInt(wYearsField.getText(), 0);
            String until = HandwerkValidator.computeWarrantyUntil(
                    accField.getText().trim(), String.valueOf(contractBox.getSelectedItem()), y);
            if (!until.isEmpty()) {
                wUntilField.setText(until);
            }
        });

        for (JTextField f : new JTextField[]{projectNoField, nameField, streetField, zipField, cityField, countryField,
            retPctField, accField, wYearsField, wUntilField, maintField}) {
            ModernTheme.roomy(f);
        }
        ModernTheme.roomyCombo(contractBox);
        ModernTheme.roomyCombo(retBasisBox);
        contractBox.setRenderer(labels(v -> HandwerkStore.CONTRACT_VOB_B.equals(v) ? yabs.tr("wiz.site.vob") : yabs.tr("wiz.site.bgb")));
        retBasisBox.setRenderer(labels(v -> HandwerkStore.BASIS_NET.equals(v) ? yabs.tr("site.basis.net") : yabs.tr("site.basis.gross")));
        retPctField.setText(site.retentionPercent.stripTrailingZeros().toPlainString());
        accField.putClientProperty("JTextField.placeholderText", yabs.tr("site.datePlaceholder"));
        maintField.putClientProperty("JTextField.placeholderText", yabs.tr("site.datePlaceholder"));
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        JPanel wPanel = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        wPanel.setOpaque(false);
        wPanel.add(wUntilField, BorderLayout.CENTER);
        wPanel.add(calcWarrantyBtn, BorderLayout.EAST);
        archivedBox.setOpaque(false);

        Card where = new Card(yabs.tr("hub.d.site"));
        where.row(Card.field(yabs.tr("site.col.projectNo"), projectNoField, 1), Card.field(yabs.tr("site.col.name"), nameField, 3));
        where.row(Card.field(yabs.tr("site.street"), streetField, 3), Card.field(yabs.tr("site.zip"), zipField, 1),
                Card.field(yabs.tr("site.city"), cityField, 2), Card.field(yabs.tr("site.country"), countryField, 1));
        Card terms = new Card(yabs.tr("site.edit.terms"));
        terms.row(Card.field(yabs.tr("site.col.contract"), contractBox, 2), Card.field(yabs.tr("site.retentionPercent"), retPctField, 1),
                Card.field(yabs.tr("site.retentionBasis"), retBasisBox, 1));
        terms.row(Card.field(yabs.tr("site.acceptanceDate"), accField, 2), Card.field(yabs.tr("site.warrantyYears"), wYearsField, 1),
                Card.field(yabs.tr("site.col.warrantyUntil"), wPanel, 2));
        terms.row(Card.field(yabs.tr("site.col.maintenanceDue"), maintField, 2), Card.field(" ", archivedBox, 3));
        Card more = new Card(yabs.tr("common.notes"));
        more.addFull(notesScroll);
        JPanel form = new JPanel(new GridBagLayout());
        form.setBackground(ModernTheme.background());
        form.setBorder(ModernTheme.padding(8, 8));
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(0, 0, ModernTheme.px(8), 0);
        form.add(where, g);
        form.add(terms, g);
        g.weighty = 1;
        g.fill = GridBagConstraints.BOTH;
        form.add(more, g);

        JButton okBtn = new PrimaryButton(yabs.tr("common.save"), null);
        okBtn.addActionListener(e -> {
            site.projectNo = projectNoField.getText().trim();
            site.siteName = nameField.getText().trim();
            site.street = streetField.getText().trim();
            site.zip = zipField.getText().trim();
            site.city = cityField.getText().trim();
            site.country = countryField.getText().trim();
            site.contractType = String.valueOf(contractBox.getSelectedItem());
            site.retentionPercent = HandwerkStore.parseDecimal(retPctField.getText(), BigDecimal.ZERO);
            site.retentionBasis = String.valueOf(retBasisBox.getSelectedItem());
            site.acceptanceDate = accField.getText().trim();
            site.warrantyYears = HandwerkStore.parseInt(wYearsField.getText(),
                    HandwerkStore.CONTRACT_VOB_B.equalsIgnoreCase(site.contractType) ? 4 : 5);
            site.warrantyUntil = wUntilField.getText().trim();
            if (site.warrantyUntil.isEmpty() && !site.acceptanceDate.isEmpty()) {
                site.warrantyUntil = HandwerkValidator.computeWarrantyUntil(
                        site.acceptanceDate, site.contractType, site.warrantyYears);
            }
            site.maintenanceDue = maintField.getText().trim();
            site.archived = archivedBox.isSelected();
            site.notes = notesArea.getText().trim();
            try {
                HandwerkStore.saveSite(HandwerkStore.connection(), site);
                saved[0] = true;
                d.dispose();
            } catch (Exception ex) {
                Log.Debug(HandwerkUi.class, ex);
                yabs.error(ex.getMessage());
            }
        });
        JButton cancelBtn = new JButton(yabs.tr("common.cancel"));
        cancelBtn.addActionListener(e -> d.dispose());

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        actions.add(cancelBtn);
        actions.add(okBtn);

        actions.setBackground(ModernTheme.background());
        actions.setBorder(ModernTheme.padding(4, 10));
        JScrollPane formScroll = new JScrollPane(form);
        formScroll.setBorder(BorderFactory.createEmptyBorder());
        d.setLayout(new BorderLayout());
        d.add(formScroll, BorderLayout.CENTER);
        d.add(actions, BorderLayout.SOUTH);
        d.setSize(new Dimension(ModernTheme.px(780), ModernTheme.px(620)));
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
        return saved[0];
    }

    // ------------------------------------------- item metadata & compliance

    static boolean editItemMetaDialog(Component parent, final Item item, final ExtensionContext yabs) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog d = new JDialog(owner, yabs.tr("item.meta.title", item.__getCnumber()),
                JDialog.ModalityType.APPLICATION_MODAL);
        final boolean[] saved = {false};

        final ItemMeta im = HandwerkStore.loadItemMetaSafe(item.__getIDS());
        final ContactMeta cm = HandwerkStore.loadContactMetaSafe(item.__getContactsids());
        List<Site> sites = HandwerkStore.loadSitesForContactSafe(item.__getContactsids(), false);

        final JComboBox<Site> siteBox = new JComboBox<Site>();
        Site noneSite = new Site();
        noneSite.id = 0;
        noneSite.siteName = yabs.tr("common.none");
        siteBox.addItem(noneSite);
        Site selected = noneSite;
        for (Site s : sites) {
            siteBox.addItem(s);
            if (s.id == im.siteId) {
                selected = s;
            }
        }
        siteBox.setSelectedItem(selected);

        final JTextField snapshotField = new JTextField(im.siteSnapshot, 28);
        boolean defaultPrivate = HandwerkStore.CUSTOMER_PRIVATE.equalsIgnoreCase(cm.customerKind);
        boolean isNewMeta = false;
        try {
            isNewMeta = !HandwerkStore.hasItemMeta(HandwerkStore.connection(), item.__getIDS());
        } catch (Exception ignored) {
        }
        final JCheckBox credit35aBox = new JCheckBox(yabs.tr("item.meta.credit35a"),
                isNewMeta ? defaultPrivate : im.laborTaxCreditEnabled);
        final JCheckBox cashBox = new JCheckBox(yabs.tr("item.meta.cashPayment"), im.cashPayment);
        final JCheckBox notice14bBox = new JCheckBox(yabs.tr("item.meta.notice14b"),
                isNewMeta ? defaultPrivate : im.privateRetentionNotice);
        final JCheckBox rc13bBox = new JCheckBox(yabs.tr("item.meta.reverseCharge"),
                isNewMeta ? HandwerkStore.CUSTOMER_CONSTRUCTION_13B.equalsIgnoreCase(cm.customerKind) : im.reverseChargeEnabled);

        final JTextField retPctField = new JTextField(im.retentionPercent.toPlainString(), 8);
        final JComboBox<String> retBasisBox = new JComboBox<String>(new String[]{
            HandwerkStore.BASIS_GROSS, HandwerkStore.BASIS_NET
        });
        retBasisBox.setSelectedItem(im.retentionBasis);
        final JTextField retReleaseField = new JTextField(im.retentionReleaseDate, 12);
        final JTextField retBondField = new JTextField(im.retentionBondRef, 20);
        final JTextArea notesArea = new JTextArea(im.notes, 3, 28);

        siteBox.addActionListener(e -> {
            Site s = (Site) siteBox.getSelectedItem();
            if (s != null && s.id > 0) {
                snapshotField.setText(s.displayLabel());
                if (s.retentionPercent != null && s.retentionPercent.signum() > 0) {
                    retPctField.setText(s.retentionPercent.toPlainString());
                }
                retBasisBox.setSelectedItem(s.retentionBasis);
                if (!s.warrantyUntil.isEmpty() && retReleaseField.getText().trim().isEmpty()) {
                    retReleaseField.setText(s.warrantyUntil);
                }
            }
        });

        for (JTextField f : new JTextField[]{snapshotField, retPctField, retReleaseField, retBondField}) {
            ModernTheme.roomy(f);
        }
        ModernTheme.roomyCombo(siteBox);
        ModernTheme.roomyCombo(retBasisBox);
        retBasisBox.setRenderer(labels(v -> HandwerkStore.BASIS_NET.equals(v) ? yabs.tr("site.basis.net") : yabs.tr("site.basis.gross")));
        retPctField.setText(im.retentionPercent.stripTrailingZeros().toPlainString());
        retReleaseField.putClientProperty("JTextField.placeholderText", yabs.tr("site.datePlaceholder"));
        snapshotField.putClientProperty("JTextField.placeholderText", yabs.tr("item.meta.siteSnapshot.hint"));
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        JPanel checks = new JPanel(new java.awt.GridLayout(0, 2, ModernTheme.px(12), ModernTheme.px(6)));
        checks.setOpaque(false);
        for (JCheckBox c : new JCheckBox[]{credit35aBox, notice14bBox, cashBox, rc13bBox}) {
            c.setOpaque(false);
            checks.add(c);
        }
        credit35aBox.setToolTipText(yabs.tr("item.meta.credit35a.tip"));
        notice14bBox.setToolTipText(yabs.tr("item.meta.notice14b.tip"));
        rc13bBox.setToolTipText(yabs.tr("item.meta.reverseCharge.tip"));

        Card siteCard = new Card(yabs.tr("hub.d.site"));
        siteCard.row(Card.field(yabs.tr("item.meta.site"), siteBox, 1));
        siteCard.row(Card.field(yabs.tr("item.meta.siteSnapshot"), snapshotField, 1));
        Card taxCard = new Card(yabs.tr("item.meta.section.tax"));
        taxCard.addFull(checks);
        Card retCard = new Card(yabs.tr("item.meta.section.retention"));
        retCard.row(Card.field(yabs.tr("site.retentionPercent"), retPctField, 1),
                Card.field(yabs.tr("site.retentionBasis"), retBasisBox, 2),
                Card.field(yabs.tr("item.meta.retentionRelease"), retReleaseField, 2));
        retCard.row(Card.field(yabs.tr("item.meta.retentionBond"), retBondField, 1));
        Card notesCard = new Card(yabs.tr("common.notes"));
        notesCard.addFull(notesScroll, 1);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBackground(ModernTheme.background());
        form.setBorder(ModernTheme.padding(8, 8));
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(0, 0, ModernTheme.px(8), 0);
        form.add(siteCard, g);
        form.add(taxCard, g);
        form.add(retCard, g);
        g.weighty = 1;
        g.fill = GridBagConstraints.BOTH;
        form.add(notesCard, g);

        JButton okBtn = new PrimaryButton(yabs.tr("common.save"), null);
        okBtn.addActionListener(e -> {
            Site s = (Site) siteBox.getSelectedItem();
            im.siteId = s == null ? 0 : s.id;
            im.siteSnapshot = snapshotField.getText().trim();
            im.laborTaxCreditEnabled = credit35aBox.isSelected();
            im.cashPayment = cashBox.isSelected();
            im.privateRetentionNotice = notice14bBox.isSelected();
            im.reverseChargeEnabled = rc13bBox.isSelected();
            im.retentionPercent = HandwerkStore.parseDecimal(retPctField.getText(), BigDecimal.ZERO);
            im.retentionBasis = String.valueOf(retBasisBox.getSelectedItem());
            RetentionResult ret = HandwerkValidator.computeRetention(
                    item.getNetAfterDiscount(), item.getGrossAmount(), im);
            im.retentionAmount = ret.retentionAmount;
            im.retentionReleaseDate = retReleaseField.getText().trim();
            im.retentionBondRef = retBondField.getText().trim();
            im.notes = notesArea.getText().trim();
            try {
                HandwerkStore.saveItemMeta(HandwerkStore.connection(), im);
                saved[0] = true;
                d.dispose();
            } catch (Exception ex) {
                Log.Debug(HandwerkUi.class, ex);
                yabs.error(ex.getMessage());
            }
        });
        JButton cancelBtn = new JButton(yabs.tr("common.cancel"));
        cancelBtn.addActionListener(e -> d.dispose());

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        actions.add(cancelBtn);
        actions.add(okBtn);
        actions.setBackground(ModernTheme.background());
        actions.setBorder(ModernTheme.padding(4, 10));
        d.getRootPane().setDefaultButton(okBtn);

        JScrollPane formScroll = new JScrollPane(form);
        formScroll.setBorder(BorderFactory.createEmptyBorder());
        formScroll.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        d.setLayout(new BorderLayout());
        d.add(formScroll, BorderLayout.CENTER);
        d.add(actions, BorderLayout.SOUTH);
        fit(d, owner, 720, 640);
        d.setVisible(true);
        return saved[0];
    }

    // ------------------------------------------- § 35a line cost-type dialog

    static void editLineCostTypesDialog(Component parent, final Item item, final ExtensionContext yabs) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog d = new JDialog(owner, yabs.tr("split.dialog.title", item.__getCnumber()),
                JDialog.ModalityType.APPLICATION_MODAL);

        final List<LineInput> lines = HandwerkPlugin.lineInputsOf(item);
        final Map<Integer, LineCostType> overrides = HandwerkStore.loadLineCostTypesSafe(item.__getIDS());

        final DefaultTableModel model = new DefaultTableModel(new Object[]{
            yabs.tr("split.col.desc"),
            yabs.tr("split.col.net"),
            yabs.tr("split.col.type"),
            yabs.tr("split.col.laborShare")
        }, 0) {
            @Override
            public boolean isCellEditable(int row, int col) {
                return col == 2 || col == 3;
            }
        };

        for (LineInput li : lines) {
            LineCostType ov = overrides.get(li.subItemId);
            String type = HandwerkValidator.classifyLine(li, ov);
            BigDecimal share = ov != null && ov.laborSharePercent != null
                    ? ov.laborSharePercent
                    : (HandwerkValidator.isTaxDeductible35a(type) ? new BigDecimal("100.00") : BigDecimal.ZERO);
            model.addRow(new Object[]{
                li.description,
                li.netTotal.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                type,
                share.setScale(2, RoundingMode.HALF_UP).toPlainString()
            });
        }

        final JTable table = new JTable(model);
        JComboBox<String> typeEditor = new JComboBox<String>(new String[]{
            HandwerkStore.COST_LABOR,
            HandwerkStore.COST_TRAVEL,
            HandwerkStore.COST_MACHINE,
            HandwerkStore.COST_MATERIAL,
            HandwerkStore.COST_OTHER
        });
        table.getColumnModel().getColumn(2).setCellEditor(new javax.swing.DefaultCellEditor(typeEditor));

        final JLabel summaryLabel = new JLabel();
        Runnable updateSummary = () -> {
            Map<Integer, LineCostType> tmp = new java.util.HashMap<Integer, LineCostType>();
            for (int i = 0; i < lines.size(); i++) {
                LineCostType ct = new LineCostType();
                ct.itemId = item.__getIDS();
                ct.subItemId = lines.get(i).subItemId;
                ct.costType = String.valueOf(model.getValueAt(i, 2));
                ct.laborSharePercent = HandwerkStore.parseDecimal(String.valueOf(model.getValueAt(i, 3)), BigDecimal.ZERO);
                tmp.put(ct.subItemId, ct);
            }
            LaborSplitSummary sp = HandwerkValidator.computeLaborSplit(lines, tmp, BigDecimal.ZERO);
            summaryLabel.setText(yabs.tr("split.summary",
                    sp.laborNet.toPlainString(), sp.laborGross.toPlainString(),
                    sp.materialGross.toPlainString(), sp.estimatedCredit35a.toPlainString()));
        };
        model.addTableModelListener(e -> updateSummary.run());
        updateSummary.run();

        JButton saveBtn = new JButton(yabs.tr("common.save"));
        saveBtn.addActionListener(e -> {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            try {
                for (int i = 0; i < lines.size(); i++) {
                    LineCostType ct = new LineCostType();
                    ct.itemId = item.__getIDS();
                    ct.subItemId = lines.get(i).subItemId;
                    ct.costType = String.valueOf(model.getValueAt(i, 2));
                    ct.laborSharePercent = HandwerkStore.parseDecimal(
                            String.valueOf(model.getValueAt(i, 3)),
                            HandwerkValidator.isTaxDeductible35a(ct.costType) ? new BigDecimal("100.00") : BigDecimal.ZERO);
                    HandwerkStore.saveLineCostType(HandwerkStore.connection(), ct);
                }
                yabs.notify(yabs.tr("split.saved"));
                d.dispose();
            } catch (Exception ex) {
                Log.Debug(HandwerkUi.class, ex);
                yabs.error(ex.getMessage());
            }
        });
        JButton cancelBtn = new JButton(yabs.tr("common.cancel"));
        cancelBtn.addActionListener(e -> d.dispose());

        JPanel south = new JPanel(new BorderLayout(8, 8));
        south.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        south.add(summaryLabel, BorderLayout.CENTER);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.add(cancelBtn);
        btns.add(saveBtn);
        south.add(btns, BorderLayout.EAST);

        d.setLayout(new BorderLayout());
        d.add(new JScrollPane(table), BorderLayout.CENTER);
        d.add(south, BorderLayout.SOUTH);
        fit(d, owner, 760, 440);
        d.setVisible(true);
    }

    // --------------------------------------------- BoQ / GAEB pricing dialog

    static void openBoqDialog(Component parent, final Item item, final ExtensionContext yabs) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog d = new JDialog(owner, yabs.tr("boq.dialog.title", item.__getCnumber()),
                JDialog.ModalityType.APPLICATION_MODAL);

        final BoqDocument[] boqHolder = {HandwerkStore.loadBoqForItemSafe(item.__getIDS())};
        if (boqHolder[0] != null) {
            HandwerkPlugin.syncBoqPricesFromSubItems(boqHolder[0], item);
        }

        final DefaultTableModel model = new DefaultTableModel(new Object[]{
            yabs.tr("boq.col.oz"),
            yabs.tr("boq.col.type"),
            yabs.tr("boq.col.shortText"),
            yabs.tr("boq.col.qty"),
            yabs.tr("boq.col.unit"),
            yabs.tr("boq.col.unitPrice"),
            yabs.tr("boq.col.total")
        }, 0) {
            @Override
            public boolean isCellEditable(int row, int col) {
                return col == 5;
            }
        };
        final JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        final JTextArea longTextArea = new JTextArea(6, 40);
        longTextArea.setEditable(false);
        longTextArea.setLineWrap(true);
        longTextArea.setWrapStyleWord(true);
        final JTextArea bidderTextArea = new JTextArea(3, 40);
        bidderTextArea.setLineWrap(true);
        bidderTextArea.setWrapStyleWord(true);
        final JLabel totalLabel = new JLabel();

        Runnable reload = () -> {
            model.setRowCount(0);
            BoqDocument boq = boqHolder[0];
            if (boq == null) {
                totalLabel.setText(yabs.tr("boq.none"));
                longTextArea.setText("");
                bidderTextArea.setText("");
                return;
            }
            for (BoqPosition p : boq.positions) {
                model.addRow(new Object[]{
                    p.ordinalNo,
                    p.positionType.name(),
                    p.shortText,
                    p.quantity.stripTrailingZeros().toPlainString(),
                    p.unit,
                    p.unitPrice.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    p.lineTotal().toPlainString()
                });
            }
            totalLabel.setText(yabs.tr("boq.summary",
                    boq.formatCode, boq.positions.size(), boq.totalNet().toPlainString(), boq.currency,
                    boq.countMandatoryUnpriced()));
        };
        reload.run();

        final int[] lastRow = {-1};
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || boqHolder[0] == null) {
                return;
            }
            if (lastRow[0] >= 0 && lastRow[0] < boqHolder[0].positions.size()) {
                boqHolder[0].positions.get(lastRow[0]).bidderText = bidderTextArea.getText().trim();
            }
            int row = table.getSelectedRow();
            lastRow[0] = row;
            if (row >= 0 && row < boqHolder[0].positions.size()) {
                BoqPosition p = boqHolder[0].positions.get(row);
                longTextArea.setText((p.categoryPath.isEmpty() ? "" : "[" + p.categoryPath + "]\n\n") + p.longText);
                bidderTextArea.setText(p.bidderText);
            }
        });

        model.addTableModelListener(e -> {
            if (e.getColumn() == 5 && boqHolder[0] != null) {
                int row = e.getFirstRow();
                if (row >= 0 && row < boqHolder[0].positions.size()) {
                    BoqPosition p = boqHolder[0].positions.get(row);
                    p.unitPrice = HandwerkStore.parseDecimal(String.valueOf(model.getValueAt(row, 5)), BigDecimal.ZERO);
                    model.setValueAt(p.lineTotal().toPlainString(), row, 6);
                    totalLabel.setText(yabs.tr("boq.summary",
                            boqHolder[0].formatCode, boqHolder[0].positions.size(),
                            boqHolder[0].totalNet().toPlainString(), boqHolder[0].currency,
                            boqHolder[0].countMandatoryUnpriced()));
                }
            }
        });

        JButton importBtn = new JButton(yabs.tr("boq.btn.import"));
        importBtn.addActionListener(e -> {
            d.dispose();
            HandwerkPlugin.importBoqIntoItem(item, yabs);
        });

        JButton exportBtn = new JButton(yabs.tr("boq.btn.export"));
        exportBtn.addActionListener(e -> {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            if (boqHolder[0] != null) {
                if (lastRow[0] >= 0 && lastRow[0] < boqHolder[0].positions.size()) {
                    boqHolder[0].positions.get(lastRow[0]).bidderText = bidderTextArea.getText().trim();
                }
                try {
                    HandwerkStore.saveBoqDocument(HandwerkStore.connection(), boqHolder[0]);
                    HandwerkPlugin.applyBoqPricesToSubItems(boqHolder[0], item);
                } catch (Exception ex) {
                    Log.Debug(HandwerkUi.class, ex);
                }
            }
            HandwerkPlugin.exportBoqFromItem(item, yabs);
        });

        JButton saveBtn = new JButton(yabs.tr("common.save"));
        saveBtn.addActionListener(e -> {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            if (boqHolder[0] != null) {
                if (lastRow[0] >= 0 && lastRow[0] < boqHolder[0].positions.size()) {
                    boqHolder[0].positions.get(lastRow[0]).bidderText = bidderTextArea.getText().trim();
                }
                try {
                    HandwerkStore.saveBoqDocument(HandwerkStore.connection(), boqHolder[0]);
                    HandwerkPlugin.applyBoqPricesToSubItems(boqHolder[0], item);
                    yabs.refreshView(item);
                    yabs.notify(yabs.tr("boq.saved"));
                } catch (Exception ex) {
                    Log.Debug(HandwerkUi.class, ex);
                    yabs.error(ex.getMessage());
                }
            }
            d.dispose();
        });

        JButton closeBtn = new JButton(yabs.tr("common.close"));
        closeBtn.addActionListener(e -> d.dispose());

        JPanel detailPanel = new JPanel(new BorderLayout(6, 6));
        JPanel longPanel = new JPanel(new BorderLayout());
        longPanel.setBorder(BorderFactory.createTitledBorder(yabs.tr("boq.longText")));
        longPanel.add(new JScrollPane(longTextArea), BorderLayout.CENTER);
        JPanel bidderPanel = new JPanel(new BorderLayout());
        bidderPanel.setBorder(BorderFactory.createTitledBorder(yabs.tr("boq.bidderText")));
        bidderPanel.add(new JScrollPane(bidderTextArea), BorderLayout.CENTER);
        detailPanel.add(longPanel, BorderLayout.CENTER);
        detailPanel.add(bidderPanel, BorderLayout.SOUTH);

        JSplitPane splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), detailPanel);
        splitPane.setDividerLocation(260);

        JPanel south = new JPanel(new BorderLayout(8, 8));
        south.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        south.add(totalLabel, BorderLayout.CENTER);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.add(importBtn);
        btns.add(exportBtn);
        btns.add(saveBtn);
        btns.add(closeBtn);
        south.add(btns, BorderLayout.EAST);

        d.setLayout(new BorderLayout());
        d.add(splitPane, BorderLayout.CENTER);
        d.add(south, BorderLayout.SOUTH);
        fit(d, owner, 920, 600);
        d.setVisible(true);
    }

    // ----------------------------------------- site measurements (Aufmaß)

    static void openMeasurementsDialog(Component parent, final Item item, final ExtensionContext yabs) {
        MeasurementDialog.open(parent, item, yabs);
    }

    /**
     * Sizes a dialog to its content, at least the given (unscaled) size, at
     * most 92% of the screen, and centers it
     */
    static void fit(java.awt.Window d, java.awt.Component owner, int minW, int minH) {
        d.pack();
        java.awt.Rectangle screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int w = Math.max(d.getWidth(), mpv5.ui.modern.ModernTheme.px(minW));
        int h = Math.max(d.getHeight(), mpv5.ui.modern.ModernTheme.px(minH));
        d.setSize(Math.min(w, (int) (screen.width * 0.92)), Math.min(h, (int) (screen.height * 0.92)));
        d.setLocationRelativeTo(owner);
    }

    // ----------------------------------------- time sheets (Regieberichte)

    static void openTimeSheetsDialog(Component parent, final Item item, final ExtensionContext yabs) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog d = new JDialog(owner, yabs.tr("ts.dialog.title", item.__getCnumber()),
                JDialog.ModalityType.APPLICATION_MODAL);

        final ItemMeta im = HandwerkStore.loadItemMetaSafe(item.__getIDS());
        final DefaultTableModel model = readOnlyModel(
            yabs.tr("ts.col.date"),
            yabs.tr("ts.col.worker"),
            yabs.tr("ts.col.role"),
            yabs.tr("ts.col.hours"),
            yabs.tr("ts.col.km"),
            yabs.tr("ts.col.desc"),
            yabs.tr("ts.col.signedBy"),
            yabs.tr("ts.col.billed"));
        final JTable table = styledTable(model, 3, 4);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        int[] widths = {90, 140, 110, 70, 80, 280, 130, 90};
        for (int c = 0; c < widths.length; c++) {
            table.getColumnModel().getColumn(c).setPreferredWidth(ModernTheme.px(widths[c]));
        }

        //the material taken from the warehouse for the order (YaBS core)
        final boolean warehouse = WarehouseLink.available();
        final DefaultTableModel materialModel = readOnlyModel(
            mpv5.globals.Messages.WAREHOUSE_C_DATE.toString(),
            mpv5.globals.Messages.WAREHOUSE_C_NUMBER.toString(),
            mpv5.globals.Messages.WAREHOUSE_C_PRODUCT.toString(),
            mpv5.globals.Messages.WAREHOUSE_C_QUANTITY.toString(),
            mpv5.globals.Messages.WAREHOUSE_C_LOCATION.toString(),
            mpv5.globals.Messages.WAREHOUSE_C_NOTE.toString(),
            yabs.tr("ts.col.billed"));
        final JTable materialTable = styledTable(materialModel, 3);
        int[] materialWidths = {90, 90, 280, 80, 130, 180, 90};
        for (int c = 0; c < materialWidths.length; c++) {
            materialTable.getColumnModel().getColumn(c).setPreferredWidth(ModernTheme.px(materialWidths[c]));
        }
        final JLabel noMaterial = new JLabel(yabs.tr("ts.material.none"));
        noMaterial.setForeground(ModernTheme.muted());

        @SuppressWarnings("unchecked")
        final List<TimeSheet>[] holder = new List[1];
        final JLabel summary = new JLabel(" ");
        summary.setForeground(ModernTheme.muted());

        Runnable reload = () -> {
            model.setRowCount(0);
            holder[0] = HandwerkStore.loadTimeSheetsForItemSafe(item.__getIDS());
            BigDecimal hours = BigDecimal.ZERO;
            BigDecimal km = BigDecimal.ZERO;
            for (TimeSheet t : holder[0]) {
                model.addRow(new Object[]{
                    t.workDate, t.workerName, roleLabel(yabs, t.workerRole),
                    t.hours.toPlainString(), t.travelKm.toPlainString(),
                    t.description, t.signedBy,
                    t.billed ? "✓" : yabs.tr("common.no")
                });
                hours = hours.add(t.hours);
                km = km.add(t.travelKm);
            }
            materialModel.setRowCount(0);
            List<mpv5.handler.Warehouse.Move> material = WarehouseLink.material(item);
            for (mpv5.handler.Warehouse.Move m : material) {
                materialModel.addRow(new Object[]{
                    m.date, m.productNumber, m.productName,
                    mpv5.utils.numberformat.FormatNumber.formatDezimal(m.quantity.negate()),
                    m.locationName, m.note,
                    m.billed ? "✓" : yabs.tr("common.no")
                });
            }
            noMaterial.setVisible(material.isEmpty());
            summary.setText(yabs.tr("ts.summary", hours.stripTrailingZeros().toPlainString(),
                    km.stripTrailingZeros().toPlainString(), material.size()));
        };
        reload.run();

        final JTextField dateField = ModernTheme.roomy(new JTextField(LocalDate.now().toString(), 9));
        final JTextField workerField = ModernTheme.roomy(new JTextField(12));
        final JComboBox<String> roleBox = ModernTheme.roomyCombo(new JComboBox<String>(new String[]{
            HandwerkStore.ROLE_JOURNEYMAN, HandwerkStore.ROLE_MASTER, HandwerkStore.ROLE_APPRENTICE
        }));
        //stored as JOURNEYMAN etc., shown translated
        roleBox.setRenderer(new javax.swing.DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index,
                    boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, roleLabel(yabs, String.valueOf(value)), index, selected, focus);
            }
        });
        final JTextField hoursField = ModernTheme.roomy(new JTextField("1.0", 5));
        final JTextField kmField = ModernTheme.roomy(new JTextField("0", 5));
        final JTextField descField = ModernTheme.roomy(new JTextField(16));
        final JTextField signedField = ModernTheme.roomy(new JTextField(10));
        hoursField.setHorizontalAlignment(JTextField.RIGHT);
        kmField.setHorizontalAlignment(JTextField.RIGHT);

        PrimaryButton addBtn = new PrimaryButton(yabs.tr("common.add"), null);
        addBtn.addActionListener(e -> {
            TimeSheet t = new TimeSheet();
            t.siteId = im.siteId;
            t.itemId = item.__getIDS();
            t.workDate = dateField.getText().trim();
            t.workerName = workerField.getText().trim();
            t.workerRole = String.valueOf(roleBox.getSelectedItem());
            t.hours = HandwerkStore.parseDecimal(hoursField.getText(), BigDecimal.ZERO);
            t.travelKm = HandwerkStore.parseDecimal(kmField.getText(), BigDecimal.ZERO);
            t.description = descField.getText().trim();
            t.signedBy = signedField.getText().trim();
            try {
                HandwerkStore.saveTimeSheet(HandwerkStore.connection(), t);
                descField.setText("");
                reload.run();
                descField.requestFocusInWindow();
            } catch (Exception ex) {
                yabs.error(ex.getMessage());
            }
        });
        descField.addActionListener(e -> addBtn.doClick());

        JButton delBtn = new JButton(yabs.tr("common.delete"));
        delBtn.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(e -> delBtn.setEnabled(table.getSelectedRow() >= 0));
        delBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0) {
                row = table.convertRowIndexToModel(row);
            }
            if (row >= 0 && row < holder[0].size()) {
                try {
                    HandwerkStore.deleteTimeSheet(HandwerkStore.connection(), holder[0].get(row).id);
                    reload.run();
                } catch (Exception ex) {
                    yabs.error(ex.getMessage());
                }
            }
        });

        PrimaryButton transferBtn = new PrimaryButton(yabs.tr(warehouse ? "ts.transferAll" : "ts.transferBtn"), null);
        transferBtn.addActionListener(e -> {
            int added = HandwerkPlugin.transferTimeSheetsToItem(item, holder[0], Settings.load(), yabs);
            int material = 0;
            if (warehouse && WarehouseLink.unbilled(item) > 0) {
                try {
                    material = mpv5.handler.Warehouse.billInto(mpv5.handler.Warehouse.connection(), item);
                    yabs.refreshView(item);
                } catch (Exception ex) {
                    Log.Debug(HandwerkUi.class, ex);
                    yabs.error(ex.getMessage());
                }
            }
            reload.run();
            yabs.notify(warehouse ? yabs.tr("ts.transferred.material", added, material) : yabs.tr("ts.transferred", added));
        });

        JButton closeBtn = new JButton(yabs.tr("common.close"));
        closeBtn.addActionListener(e -> d.dispose());

        Card form = new Card(yabs.tr("ts.form"));
        form.row(Card.field(yabs.tr("ts.col.date"), dateField, 0.15),
                Card.field(yabs.tr("ts.col.worker"), workerField, 0.3),
                Card.field(yabs.tr("ts.col.role"), roleBox, 0.2),
                Card.field(yabs.tr("ts.col.hours"), hoursField, 0.1),
                Card.field(yabs.tr("ts.col.km"), kmField, 0.1));
        form.row(Card.field(yabs.tr("ts.col.desc"), descField, 0.6),
                Card.field(yabs.tr("ts.col.signedBy"), signedField, 0.3),
                Card.field(null, addBtn, 0.1));

        Card sheets = new Card(yabs.tr("ts.sheets"));
        sheets.headerAction(delBtn);
        sheets.addFull(tableScroll(table), 1);

        JPanel center = new JPanel(new GridBagLayout());
        center.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.weightx = 1;
        g.fill = GridBagConstraints.BOTH;
        g.gridy = 0;
        g.weighty = 0.6;
        center.add(sheets, g);
        if (warehouse) {
            Card mat = new Card(yabs.tr("ts.material"));
            JButton book = new JButton(yabs.tr("ts.material.book"));
            book.addActionListener(e -> {
                WarehouseLink.bookFor(d, item);
                reload.run();
            });
            mat.headerAction(book);
            mat.addFull(noMaterial);
            mat.addFull(tableScroll(materialTable), 1);
            g.gridy = 1;
            g.weighty = 0.4;
            g.insets = new Insets(ModernTheme.px(10), 0, 0, 0);
            center.add(mat, g);
        }

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        buttons.setOpaque(false);
        buttons.add(transferBtn);
        buttons.add(closeBtn);
        south.add(summary, BorderLayout.WEST);
        south.add(buttons, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        content.setBackground(ModernTheme.background());
        content.setBorder(ModernTheme.padding(12, 14));
        content.add(form, BorderLayout.NORTH);
        content.add(center, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        d.setContentPane(content);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(),
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setSize(new Dimension(ModernTheme.px(1040), ModernTheme.px(warehouse ? 720 : 560)));
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
    }

    static DefaultTableModel readOnlyModel(Object... columns) {
        return new DefaultTableModel(columns, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int col) {
                return false;
            }
        };
    }

    /**
     * A table in the look of YaBS, the given columns right aligned (numbers)
     */
    static JTable styledTable(DefaultTableModel model, int... rightAligned) {
        JTable t = new JTable(model);
        ModernTheme.style(t);
        t.setAutoCreateRowSorter(true);
        t.getTableHeader().setReorderingAllowed(false);
        javax.swing.table.DefaultTableCellRenderer right = new javax.swing.table.DefaultTableCellRenderer();
        right.setHorizontalAlignment(JLabel.RIGHT);
        for (int c : rightAligned) {
            t.getColumnModel().getColumn(c).setCellRenderer(right);
        }
        ModernTheme.tabLeaves(t);
        return t;
    }

    private static JScrollPane tableScroll(JTable t) {
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        sp.setPreferredSize(new Dimension(ModernTheme.px(400), ModernTheme.px(120)));
        return sp;
    }

    // --------------------------------------------------- start page

    static void openOverviewTab(final ExtensionContext yabs) {
        HandwerkHub.open(yabs);
    }

    // --------------------------------------------------- validation popup

    static void showValidationResult(Component parent, List<String> warnings, ExtensionContext yabs) {
        if (warnings == null || warnings.isEmpty()) {
            JOptionPane.showMessageDialog(parent, yabs.tr("val.ok"),
                    yabs.tr("val.title"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        StringBuilder sb = new StringBuilder(yabs.tr("val.header")).append("\n\n");
        for (String w : warnings) {
            sb.append("\u2022 ").append(w).append("\n");
        }
        JOptionPane.showMessageDialog(parent, sb.toString(),
                yabs.tr("val.title"), JOptionPane.WARNING_MESSAGE);
    }

    // --------------------------------------------------------------- helpers

    static String certStatus(String validUntil, int leadDays, LocalDate today, ExtensionContext yabs) {
        if (HandwerkValidator.isCertificateExpired(validUntil, today)) {
            return yabs.tr("status.expired");
        }
        if (HandwerkValidator.isCertificateExpiringSoon(validUntil, leadDays, today)) {
            return yabs.tr("status.expiringSoon");
        }
        return yabs.tr("status.valid");
    }

    static String customerKindLabel(String kind, ExtensionContext yabs) {
        if (HandwerkStore.CUSTOMER_COMMERCIAL.equalsIgnoreCase(kind)) {
            return yabs.tr("kind.commercial");
        }
        if (HandwerkStore.CUSTOMER_CONSTRUCTION_13B.equalsIgnoreCase(kind)) {
            return yabs.tr("kind.construction13b");
        }
        if (HandwerkStore.CUSTOMER_PUBLIC.equalsIgnoreCase(kind)) {
            return yabs.tr("kind.public");
        }
        return yabs.tr("kind.private");
    }

    /**
     * A list renderer showing a text for the stored code
     */
    static javax.swing.ListCellRenderer<Object> labels(java.util.function.Function<Object, String> text) {
        return new javax.swing.DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index, boolean sel, boolean focus) {
                return super.getListCellRendererComponent(list, text.apply(value), index, sel, focus);
            }
        };
    }

    private static GridBagConstraints gbc() {
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 6, 4, 6);
        g.anchor = GridBagConstraints.WEST;
        g.fill = GridBagConstraints.HORIZONTAL;
        return g;
    }

    private static void addRow(JPanel panel, GridBagConstraints g, int row, String label, Component comp) {
        g.gridx = 0;
        g.gridy = row;
        g.gridwidth = 1;
        g.weightx = 0;
        panel.add(new JLabel(label), g);
        g.gridx = 1;
        g.weightx = 1;
        panel.add(comp, g);
    }

    private static void addActionRow(JPanel panel, GridBagConstraints g, int row, JButton btn, String desc) {
        g.gridx = 0;
        g.gridy = row;
        g.gridwidth = 1;
        g.weightx = 0;
        panel.add(btn, g);
        g.gridx = 1;
        g.weightx = 1;
        panel.add(new JLabel("<html><div style='width:380px'>" + desc + "</div></html>"), g);
    }

    /**
     * @return the role of a worker (JOURNEYMAN, MASTER, APPRENTICE) in the
     * language of YaBS
     */
    static String roleLabel(ExtensionContext yabs, String role) {
        if (role == null || role.isEmpty()) {
            return "";
        }
        return yabs.trOrDefault("role." + role, role);
    }

}
