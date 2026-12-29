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
package org.openyabs.pricelist;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.PrivacyContributor;
import mpv5.plugin.api.SearchResult;
import mpv5.plugin.api.YabsExtension;
import mpv5.ui.dialogs.DialogForFile;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.SetupPage;
import mpv5.ui.panels.DataPanel;
import mpv5.usermanagement.MPSecurityManager;
import org.openyabs.pricelist.PriceListService.Deviation;
import org.openyabs.pricelist.PriceListService.ProductOffer;
import org.openyabs.pricelist.PriceListStore.Sent;
import org.openyabs.pricelist.PriceListStore.Settings;
import org.openyabs.pricelist.PriceRules.PriceList;

/**
 * Individual price lists for customers: calculate, assign, release, send as
 * PDF; offers, orders and invoices then use the prices by themselves.
 */
public final class PriceListPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.pricelist";
    public static final String I18N_EN = "/org/openyabs/pricelist/i18n/messages_en.properties";
    public static final String I18N_DE = "/org/openyabs/pricelist/i18n/messages_de.properties";

    private ExtensionContext ctx;
    private PriceListPanel panel;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return ctx != null ? ctx.tr("plugin.name") : "Price lists / Preislisten";
    }

    @Override
    public String description() {
        return ctx != null ? ctx.tr("plugin.description")
                : "Individual price lists for customers: calculate, release, send as PDF and use the prices in documents.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "OpenYaBS Community";
    }

    @Override
    public String minYabsVersion() {
        return "2.0.45";
    }

    @Override
    public String license() {
        return GPL_3;
    }

    @Override
    public List<String> screenshots() {
        return Collections.singletonList("https://raw.githubusercontent.com/wiki/anti43/openyabs/images/plugin-price-lists.png");
    }

    @Override
    public void start(final ExtensionContext yabs) throws Exception {
        ctx = yabs;
        ClassLoader cl = PriceListPlugin.class.getClassLoader();
        yabs.addTranslationBundle("en", I18N_EN, cl);
        yabs.addTranslationBundle("de", I18N_DE, cl);
        if (PriceListStore.hasDatabase()) {
            PriceListStore.initSchema(PriceListStore.connection());
            try {
                PriceListDocument.resolveTemplate();
            } catch (Exception e) {
                Log.Debug(PriceListPlugin.class, e);
            }
        }
        yabs.addPriceProvider(PriceListService::pricesFor);
        yabs.addSetup(yabs.tr("cmd.setup"), yabs.tr("setup.title"), yabs.tr("setup.description"), () -> settingsPage(yabs));
        yabs.addCommand(yabs.tr("cmd.open"), yabs.tr("cmd.open.desc"), () -> open(yabs, 0));
        yabs.addCommand(yabs.tr("cmd.customer"), yabs.tr("cmd.customer.desc"), () -> forCurrentCustomer(yabs));
        yabs.addCommand(yabs.tr("cmd.check"), yabs.tr("cmd.check.desc"), () -> check(yabs));
        yabs.addSearchProvider(needle -> search(yabs, needle));
        yabs.addPrivacyContributor(new Privacy(yabs));
        yabs.onView(view -> {
            if (PriceListStore.hasDatabase()) {
                decorate(yabs, view);
            }
        });
        if (PriceListStore.hasDatabase()) {
            remind(yabs);
        }
    }

    @Override
    public void stop() {
        ctx = null;
        panel = null;
    }

    // ------------------------------------------------------------- page
    private void open(ExtensionContext yabs, int listId) {
        if (!PriceListStore.hasDatabase()) {
            yabs.notify(yabs.tr("problem.database"));
            return;
        }
        if (!MPSecurityManager.check(Context.getProduct(), MPSecurityManager.VIEW)) {
            yabs.notify(yabs.tr("problem.rights"));
            return;
        }
        if (panel == null) {
            panel = new PriceListPanel(yabs);
            if (listId > 0) {
                panel.reload(listId);
            }
        } else {
            panel.reload(listId);
        }
        yabs.openTab(yabs.tr("title"), panel);
    }

    private void forCurrentCustomer(ExtensionContext yabs) {
        DataPanel view = yabs.currentView();
        DatabaseObject o = view == null ? null : view.getDataOwner();
        Contact c = o instanceof Contact && o.__getIDS() > 0 ? (Contact) o
                : o instanceof Item && ((Item) o).__getContactsids() > 0 ? PriceListService.contact(((Item) o).__getContactsids()) : null;
        if (c == null) {
            yabs.notify(yabs.tr("cmd.customer.none"));
            return;
        }
        openFor(yabs, c);
    }

    /**
     * Opens the list of the customer that counts now, or creates the first one
     */
    private void openFor(ExtensionContext yabs, Contact c) {
        List<PriceList> l = listsOf(c.__getIDS());
        open(yabs, l.isEmpty() ? 0 : l.get(0).id);
        if (l.isEmpty() && panel != null) {
            panel.createFor(c);
        }
    }

    /**
     * @return the lists of the customer in use or in work: valid ones first
     */
    private static List<PriceList> listsOf(int contactId) {
        List<PriceList> now = new ArrayList<PriceList>();
        List<PriceList> other = new ArrayList<PriceList>();
        try {
            for (PriceList l : PriceListStore.ofCustomer(PriceListStore.connection(), contactId)) {
                boolean over = l.validTo != null && l.validTo.isBefore(LocalDate.now());
                if (l.isActive() && l.isValid(LocalDate.now())) {
                    now.add(l);
                } else if (!PriceRules.ARCHIVED.equals(l.status) && !over) {
                    other.add(l);
                }
            }
        } catch (Exception e) {
            Log.Debug(PriceListPlugin.class, e);
        }
        now.addAll(other);
        return now;
    }

    // ------------------------------------------------------------- views
    private void decorate(ExtensionContext yabs, DataPanel view) {
        DatabaseObject o = view == null ? null : view.getDataOwner();
        if (!(view instanceof JComponent)) {
            return;
        }
        if (o instanceof Contact && o.__getIDS() > 0 && free(view, DataPanel.PROPERTY_PLUGIN_BANNER)) {
            List<PriceList> l = listsOf(o.__getIDS());
            if (l.isEmpty()) {
                if (((JComponent) view).getClientProperty(DataPanel.PROPERTY_PLUGIN_BANNER) != null) {
                    view.setPluginBanner(null);
                }
                return;
            }
            List<String> names = new ArrayList<String>();
            for (PriceList p : l) {
                names.add(p.name + " (" + PriceListPanel.status(p, LocalDate.now(), yabs::tr) + ")");
            }
            JPanel banner = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
            banner.setName(ID);
            banner.setBackground(ModernTheme.accentSoft());
            banner.setBorder(ModernTheme.padding(4, 8));
            banner.add(new JLabel(yabs.tr("banner", String.join(", ", names))), BorderLayout.CENTER);
            JButton b = new JButton(yabs.tr("banner.open"));
            b.addActionListener(e -> open(yabs, l.get(0).id));
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            right.setOpaque(false);
            right.add(b);
            banner.add(right, BorderLayout.EAST);
            view.setPluginBanner(banner);
        } else if (o instanceof Item && ((Item) o).__getContactsids() > 0 && free(view, DataPanel.PROPERTY_PLUGIN_BADGE)) {
            Item item = (Item) o;
            List<PriceList> valid = new ArrayList<PriceList>();
            try {
                valid = PriceListService.valid(PriceListStore.ofCustomer(PriceListStore.connection(), item.__getContactsids()),
                        PriceListService.local(item.__getDateadded()));
            } catch (Exception e) {
                Log.Debug(PriceListPlugin.class, e);
            }
            if (valid.isEmpty()) {
                if (((JComponent) view).getClientProperty(DataPanel.PROPERTY_PLUGIN_BADGE) != null) {
                    view.setPluginBadge(null);
                }
                return;
            }
            JLabel badge = new JLabel(yabs.tr("badge", valid.get(0).name));
            badge.setName(ID);
            badge.setOpaque(true);
            badge.setBackground(ModernTheme.accentSoft());
            badge.setBorder(ModernTheme.padding(2, 8));
            badge.setToolTipText(yabs.tr("badge.tip"));
            badge.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            badge.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    check(yabs);
                }
            });
            view.setPluginBadge(badge);
        } else if (o instanceof Product && o.__getIDS() > 0) {
            decorateProduct(yabs, view, (Product) o);
        }
    }

    private void decorateProduct(ExtensionContext yabs, DataPanel view, Product product) {
        List<ProductOffer> offers = Collections.emptyList();
        try {
            offers = PriceListService.listsForProduct(PriceListStore.connection(), product);
        } catch (Exception e) {
            Log.Debug(PriceListPlugin.class, e);
        }
        boolean canBadge = free(view, DataPanel.PROPERTY_PLUGIN_BADGE);
        boolean canBanner = free(view, DataPanel.PROPERTY_PLUGIN_BANNER);
        if (offers.isEmpty()) {
            if (canBadge && ((JComponent) view).getClientProperty(DataPanel.PROPERTY_PLUGIN_BADGE) != null) {
                view.setPluginBadge(null);
            }
            if (canBanner && ((JComponent) view).getClientProperty(DataPanel.PROPERTY_PLUGIN_BANNER) != null) {
                view.setPluginBanner(null);
            }
            return;
        }
        final List<ProductOffer> found = offers;
        LocalDate today = LocalDate.now();
        if (canBadge) {
            String text = found.size() == 1
                    ? yabs.tr("product.badge.one", found.get(0).list.name, summarizePrice(yabs, found.get(0)))
                    : yabs.tr("product.badge.many", String.valueOf(found.size()));
            JLabel badge = new JLabel(text);
            badge.setName(ID);
            badge.setOpaque(true);
            badge.setBackground(ModernTheme.accentSoft());
            badge.setForeground(ModernTheme.accent());
            badge.setBorder(ModernTheme.padding(2, 8));
            badge.setToolTipText(yabs.tr("product.badge.tip"));
            badge.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            badge.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    showProductPriceLists((Component) view, yabs, product, found);
                }
            });
            view.setPluginBadge(badge);
        }
        if (canBanner) {
            List<String> parts = new ArrayList<String>();
            for (ProductOffer po : found.subList(0, Math.min(3, found.size()))) {
                parts.add(po.list.name + " (" + PriceListPanel.status(po.list, today, yabs::tr) + ": " + summarizePrice(yabs, po) + ")");
            }
            String summary = String.join("  \u00b7  ", parts) + (found.size() > 3 ? "  \u2026" : "");
            JPanel banner = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
            banner.setName(ID);
            banner.setBackground(ModernTheme.accentSoft());
            banner.setBorder(ModernTheme.padding(4, 10));
            banner.add(new JLabel(yabs.tr("banner", summary)), BorderLayout.CENTER);
            JButton details = ModernTheme.keyboardFocusable(new JButton(yabs.tr("product.showAll")));
            details.addActionListener(e -> showProductPriceLists((Component) view, yabs, product, found));
            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
            right.setOpaque(false);
            right.add(details);
            if (found.size() == 1) {
                JButton openBtn = ModernTheme.keyboardFocusable(new JButton(yabs.tr("banner.open")));
                openBtn.addActionListener(e -> open(yabs, found.get(0).list.id));
                right.add(openBtn);
            }
            banner.add(right, BorderLayout.EAST);
            view.setPluginBanner(banner);
        }
    }

    private static String summarizePrice(ExtensionContext yabs, ProductOffer po) {
        List<String> tiers = new ArrayList<String>();
        for (Map.Entry<java.math.BigDecimal, java.math.BigDecimal> e : po.prices.entrySet()) {
            String price = PriceListDocument.money(e.getValue(), po.list.decimals);
            if (e.getKey().signum() > 0) {
                tiers.add(yabs.tr("product.tier", PriceListDocument.number(e.getKey()), price));
            } else {
                tiers.add(price);
            }
        }
        return String.join(", ", tiers);
    }

    private void showProductPriceLists(Component parent, ExtensionContext yabs, Product product, List<ProductOffer> offers) {
        final java.math.BigDecimal standard = PriceListService.nn(product.__getExternalnetvalue());
        final List<Integer> rowListIds = new ArrayList<Integer>();
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(
                new Object[]{yabs.tr("field.name"), yabs.tr("col.status"), yabs.tr("col.validity"),
                    yabs.tr("col.source"), yabs.tr("col.minimum"), yabs.tr("col.discount"),
                    yabs.tr("col.price"), yabs.tr("col.customers")}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        LocalDate today = LocalDate.now();
        for (ProductOffer po : offers) {
            for (Map.Entry<java.math.BigDecimal, java.math.BigDecimal> e : po.prices.entrySet()) {
                java.math.BigDecimal std = e.getKey().signum() > 0 ? standard : standard;
                java.math.BigDecimal pct = PriceRules.percent(std, e.getValue());
                model.addRow(new Object[]{
                    po.list.name,
                    PriceListPanel.status(po.list, today, yabs::tr),
                    PriceListDocument.validity(po.list, yabs::tr),
                    yabs.tr("source." + po.source.name()),
                    e.getKey().signum() == 0 ? "" : PriceListDocument.number(e.getKey()),
                    pct == null ? "" : PriceListDocument.number(pct) + " %",
                    PriceListDocument.money(e.getValue(), po.list.decimals),
                    po.customers
                });
                rowListIds.add(po.list.id);
            }
        }
        javax.swing.JTable table = PriceListDialogs.table(model);
        table.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        if (model.getRowCount() > 0) {
            table.setRowSelectionInterval(0, 0);
        }
        int[] widths = {200, 120, 160, 120, 65, 80, 95, 70};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(widths[i]));
        }
        JScrollPane sp = new JScrollPane(table);
        sp.setPreferredSize(new java.awt.Dimension(ModernTheme.px(820), ModernTheme.px(Math.min(340, Math.max(140, model.getRowCount() * 30 + 40)))));
        Card card = new Card(yabs.tr("product.dialog.card", PriceListService.nn(product.__getCnumber()) + " " + PriceListService.nn(product.__getCname())));
        card.addFull(mpv5.ui.modern.Applets.plainHint(yabs.tr("product.dialog.hint", PriceListDocument.money(standard, 2))));
        card.addFull(sp, 1);

        final int[] openId = {0};
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0) {
                    openId[0] = rowListIds.get(table.getSelectedRow());
                    java.awt.Window w = javax.swing.SwingUtilities.getWindowAncestor(table);
                    if (w != null) {
                        w.dispose();
                    }
                }
            }
        });
        boolean ok = PriceListDialogs.show(parent, yabs.tr("product.dialog.title"), card, yabs.tr("banner.open"), yabs, () -> {
            int row = table.getSelectedRow();
            if (row >= 0 && row < rowListIds.size()) {
                openId[0] = rowListIds.get(row);
            }
            return null;
        });
        if ((ok || openId[0] > 0) && openId[0] > 0) {
            open(yabs, openId[0]);
        }
    }

    private static boolean free(DataPanel view, String property) {
        Object now = ((JComponent) view).getClientProperty(property);
        return now == null || now instanceof Component && ID.equals(((Component) now).getName());
    }

    private void check(ExtensionContext yabs) {
        DataPanel view = yabs.currentView();
        DatabaseObject o = view == null ? null : view.getDataOwner();
        if (!(o instanceof Item) || o.__getIDS() <= 0) {
            yabs.notify(yabs.tr("check.noDocument"));
            return;
        }
        List<Deviation> l = PriceListService.check((Item) o);
        StringBuilder b = new StringBuilder(yabs.tr(l.isEmpty() ? "check.ok" : "check.differs"));
        for (Deviation d : l.subList(0, Math.min(20, l.size()))) {
            b.append("\n\u2022 ").append(yabs.tr("check.line", d.position, PriceListDocument.number(d.quantity),
                    PriceListDocument.money(d.actual, 4), PriceListDocument.money(d.expected, 4)));
        }
        if (l.size() > 20) {
            b.append("\n\u2026");
        }
        JOptionPane.showMessageDialog(view instanceof Component ? (Component) view : null, b.toString(), yabs.tr("cmd.check"),
                l.isEmpty() ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.WARNING_MESSAGE);
    }

    // ------------------------------------------------------------- search, reminder
    private List<SearchResult> search(ExtensionContext yabs, String needle) {
        if (needle == null || needle.trim().isEmpty() || !PriceListStore.hasDatabase()
                || !MPSecurityManager.check(Context.getProduct(), MPSecurityManager.VIEW)) {
            return Collections.emptyList();
        }
        List<SearchResult> r = new ArrayList<SearchResult>();
        try {
            for (PriceList l : PriceListStore.all(PriceListStore.connection())) {
                if (l.name.toLowerCase(Locale.ROOT).contains(needle.trim().toLowerCase(Locale.ROOT))) {
                    r.add(new SearchResult(yabs.tr("pdf.title", l.name), PriceListPanel.status(l, LocalDate.now(), yabs::tr), () -> open(yabs, l.id)));
                }
            }
        } catch (Exception e) {
            Log.Debug(PriceListPlugin.class, e);
        }
        return r;
    }

    /**
     * @return the released lists that end soon and have no new version yet
     */
    static List<PriceList> ending(List<PriceList> all, LocalDate today, int days) {
        List<PriceList> r = new ArrayList<PriceList>();
        for (PriceList l : all) {
            if (l.isActive() && l.validTo != null && !l.validTo.isBefore(today) && !l.validTo.isAfter(today.plusDays(days))
                    && all.stream().noneMatch(n -> n.replacesId == l.id)) {
                r.add(l);
            }
        }
        return r;
    }

    private static void remind(ExtensionContext yabs) {
        try {
            for (PriceList l : ending(PriceListStore.all(PriceListStore.connection()), LocalDate.now(), Settings.load().remindDays)) {
                yabs.notify(yabs.tr("remind", l.name, PriceListDocument.day(l.validTo)));
            }
        } catch (Exception e) {
            Log.Debug(PriceListPlugin.class, e);
        }
    }

    // ------------------------------------------------------------- settings
    private JComponent settingsPage(ExtensionContext yabs) {
        Settings s = Settings.load();
        SetupPage page = new SetupPage(yabs.tr("setup.title"), yabs.tr("setup.subtitle"));

        JButton go = new PrimaryButton(yabs.tr("cmd.open"), null);
        go.addActionListener(e -> open(yabs, 0));
        page.action(yabs.tr("setup.start"), go, yabs.tr("setup.start.title"), yabs.tr("setup.start.text"));

        JButton create = ModernTheme.keyboardFocusable(new JButton(yabs.tr("new.button")));
        create.addActionListener(e -> {
            open(yabs, 0);
            if (panel != null) {
                panel.createFor(null);
            }
        });
        page.action(yabs.tr("setup.start"), create, yabs.tr("setup.create.title"), yabs.tr("setup.create.text"));

        // Status card showing readiness
        int activeCount = 0;
        int draftCount = 0;
        if (PriceListStore.hasDatabase()) {
            try {
                LocalDate today = LocalDate.now();
                for (PriceList l : PriceListStore.all(PriceListStore.connection())) {
                    if (l.isActive() && l.isValid(today)) {
                        activeCount++;
                    } else if (PriceRules.DRAFT.equals(l.status)) {
                        draftCount++;
                    }
                }
            } catch (Exception e) {
                Log.Debug(PriceListPlugin.class, e);
            }
        }
        boolean mailOk = PriceListMail.isMailConfigured();
        JLabel listStatus = new JLabel(yabs.tr("setup.status.lists", String.valueOf(activeCount), String.valueOf(draftCount)));
        JLabel mailStatus = new JLabel(yabs.tr(mailOk ? "setup.status.mailOk" : "setup.status.mailMissing"));
        mailStatus.setForeground(mailOk ? new java.awt.Color(46, 140, 80) : new java.awt.Color(196, 126, 0));
        page.card(new Card(yabs.tr("setup.status"))
                .row(Card.field(yabs.tr("setup.status.listsLabel"), listStatus),
                        Card.field(yabs.tr("setup.status.mailLabel"), mailStatus)));

        JTextField subject = ModernTheme.roomy(new JTextField(s.mailSubject.isEmpty() ? yabs.tr("mail.subject.default") : s.mailSubject));
        JTextArea text = area(s.mailText.isEmpty() ? yabs.tr("mail.text.default") : s.mailText, 8);
        JTextArea closing = area(s.closing, 3);

        final javax.swing.JComboBox<String> templateBox = ModernTheme.roomyCombo(new javax.swing.JComboBox<String>());
        Runnable fillTemplates = () -> {
            String current = mpv5.globals.GlobalSettings.hasProperty(PriceListDocument.SETTING_TEMPLATE)
                    ? PriceListService.nn(mpv5.globals.GlobalSettings.getProperty(PriceListDocument.SETTING_TEMPLATE)) : "";
            templateBox.removeAllItems();
            int idx = -1;
            for (mpv5.db.objects.Template t : PriceListDocument.availableTemplates()) {
                String nm = PriceListService.nn(t.__getCname());
                templateBox.addItem(nm);
                if (nm.equals(current) || (current.isEmpty() && nm.equals(PriceListDocument.DEFAULT_TEMPLATE_NAME))) {
                    idx = templateBox.getItemCount() - 1;
                }
            }
            if (idx >= 0) {
                templateBox.setSelectedIndex(idx);
            }
        };
        fillTemplates.run();

        JButton importTpl = ModernTheme.keyboardFocusable(new JButton(yabs.tr("setup.template.import")));
        importTpl.addActionListener(e -> {
            try {
                mpv5.db.objects.Template t = PriceListDocument.importDefaultTemplate();
                mpv5.globals.GlobalSettings.setProperty(PriceListDocument.SETTING_TEMPLATE, PriceListService.nn(t.__getCname()));
                mpv5.globals.GlobalSettings.save();
                fillTemplates.run();
                yabs.notify(yabs.tr("setup.template.imported", PriceListService.nn(t.__getCname())));
            } catch (Exception ex) {
                Log.Debug(PriceListPlugin.class, ex);
                yabs.error(yabs.tr("error", String.valueOf(ex.getMessage())));
            }
        });
        JPanel tplRow = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        tplRow.setOpaque(false);
        tplRow.add(templateBox, BorderLayout.CENTER);
        tplRow.add(importTpl, BorderLayout.EAST);

        JSpinner days = new JSpinner(new SpinnerNumberModel(Math.max(0, Math.min(365, s.remindDays)), 0, 365, 1));
        page.card(new Card(yabs.tr("setup.mail"))
                .row(Card.field(yabs.tr("setup.subject"), subject))
                .row(Card.field(yabs.tr("setup.text"), new JScrollPane(text)))
                .addFull(mpv5.ui.modern.Applets.plainHint(yabs.tr("setup.placeholders"))));
        page.card(new Card(yabs.tr("setup.pdf"))
                .row(Card.field(yabs.tr("setup.template"), tplRow))
                .addFull(mpv5.ui.modern.Applets.plainHint(yabs.tr("setup.template.hint")))
                .row(Card.field(yabs.tr("setup.closing"), new JScrollPane(closing))));
        page.card(new Card(yabs.tr("setup.reminder"))
                .row(Card.field(yabs.tr("setup.days"), days))
                .addFull(mpv5.ui.modern.Applets.plainHint(yabs.tr("setup.days.hint"))));
        PrimaryButton save = SetupPage.saveButton(yabs.tr("save"));
        save.addActionListener(e -> {
            //the default texts are not stored: they follow the language
            s.mailSubject = subject.getText().trim().equals(yabs.tr("mail.subject.default")) ? "" : subject.getText().trim();
            s.mailText = text.getText().trim().equals(yabs.tr("mail.text.default").trim()) ? "" : text.getText().trim();
            s.closing = closing.getText().trim();
            s.remindDays = ((Number) days.getValue()).intValue();
            s.save();
            Object sel = templateBox.getSelectedItem();
            if (sel != null) {
                mpv5.globals.GlobalSettings.setProperty(PriceListDocument.SETTING_TEMPLATE, String.valueOf(sel));
                mpv5.globals.GlobalSettings.save();
            }
            yabs.notify(yabs.tr("setup.saved"));
        });
        return page.build(save);
    }

    private static JTextArea area(String text, int rows) {
        JTextArea a = new JTextArea(text, rows, 40);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        return ModernTheme.tabLeaves(a);
    }

    // ------------------------------------------------------------- GDPR
    private static final class Privacy implements PrivacyContributor {

        private final ExtensionContext yabs;

        Privacy(ExtensionContext yabs) {
            this.yabs = yabs;
        }

        @Override
        public Map<String, String> exportData(Contact contact) {
            if (contact == null || contact.__getIDS() <= 0 || !PriceListStore.hasDatabase()) {
                return Collections.emptyMap();
            }
            try {
                Connection c = PriceListStore.connection();
                StringBuilder b = new StringBuilder();
                for (PriceList l : PriceListStore.ofCustomer(c, contact.__getIDS())) {
                    b.append(l.name).append(" (").append(PriceListDocument.validity(l, yabs::tr)).append(")\n");
                }
                for (Sent s : PriceListStore.sent(c, 0, contact.__getIDS())) {
                    PriceList l = PriceListStore.load(c, s.listId);
                    b.append(s.at).append("  ").append(l == null ? s.listId : l.name).append("  ").append(s.recipient).append('\n');
                }
                return b.length() == 0 ? Collections.<String, String>emptyMap() : Collections.singletonMap("price_lists.txt", b.toString());
            } catch (Exception e) {
                Log.Debug(PriceListPlugin.class, e);
                return Collections.emptyMap();
            }
        }

        @Override
        public void onDeleteFinally(Contact contact) {
            if (contact == null || contact.__getIDS() <= 0 || !PriceListStore.hasDatabase()) {
                return;
            }
            try {
                Connection c = PriceListStore.connection();
                for (Sent s : PriceListStore.sent(c, 0, contact.__getIDS())) {
                    PriceListService.deleteFile(yabs.dataFolder(), s);
                }
                PriceListStore.deleteCustomer(c, contact.__getIDS());
            } catch (Exception e) {
                Log.Debug(PriceListPlugin.class, e);
            }
        }
    }
}
