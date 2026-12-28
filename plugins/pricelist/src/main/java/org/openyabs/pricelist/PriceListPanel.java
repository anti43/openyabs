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
import java.awt.Font;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import mpv5.db.common.Context;
import mpv5.db.objects.Contact;
import mpv5.logging.Log;
import mpv5.mail.SimpleMail;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.dialogs.DialogForFile;
import mpv5.ui.dialogs.MailPreviewDialog;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.usermanagement.MPSecurityManager;
import org.openyabs.pricelist.PriceListService.Catalog;
import org.openyabs.pricelist.PriceListService.Line;
import org.openyabs.pricelist.PriceListService.Shipping;
import org.openyabs.pricelist.PriceListStore.Sent;
import org.openyabs.pricelist.PriceRules.Entry;
import org.openyabs.pricelist.PriceRules.PriceList;

/**
 * The page "price lists": all lists, below the chosen one with its steps
 * prices, customers, release, send. One button always leads to the next step.
 */
final class PriceListPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /**
     * What is to be done next with a list
     */
    enum Step {
        PRICES, CUSTOMERS, RELEASE, SEND, RENEW, DONE
    }

    /**
     * A customer of the list
     */
    private static final class Receiver {

        Contact contact;
        PriceListMail mail;
        Shipping shipping = Shipping.OPEN;
        Sent last;
        int position;
        int lists;
    }

    private final ExtensionContext yabs;
    private final boolean editable = MPSecurityManager.check(Context.getProduct(), MPSecurityManager.EDIT);
    private final JTextField search = ModernTheme.roomy(new JTextField(18));
    private final JCheckBox archived;
    private final DefaultTableModel listModel;
    private final JTable listTable;
    private final DefaultTableModel customerModel;
    private final JTable customerTable;
    private final JLabel title = ModernTheme.heading(" ");
    private final JLabel state = new JLabel(" ");
    private final JPanel steps = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(4), 0));
    private final PrimaryButton next;
    private final JPanel detail = new JPanel(new BorderLayout(0, ModernTheme.px(6)));
    private final JTabbedPane tabs = new JTabbedPane();
    private final PriceTable prices;
    private final List<JButton> single = new ArrayList<JButton>();
    private final List<PriceList> lists = new ArrayList<PriceList>();
    private final List<PriceList> shown = new ArrayList<PriceList>();
    private final List<Receiver> receivers = new ArrayList<Receiver>();
    private Catalog catalog;
    private PriceList list;
    private boolean hasPrices;
    private boolean customersKnown;
    private int loading;
    private boolean filling;

    PriceListPanel(ExtensionContext yabs) {
        super(new BorderLayout(0, ModernTheme.px(10)));
        this.yabs = yabs;
        setBackground(ModernTheme.background());
        setBorder(ModernTheme.padding(14, 16));

        //the lists
        PrimaryButton create = new PrimaryButton(yabs.tr("new.button"), null);
        create.addActionListener(e -> createFor(null));
        create.setEnabled(editable);
        archived = new JCheckBox(yabs.tr("show.archived"));
        archived.setOpaque(false);
        archived.addActionListener(e -> showLists());
        PriceListDialogs.onType(search, this::showLists);
        JPanel left = row(FlowLayout.LEFT, ModernTheme.heading(yabs.tr("title")), new JLabel("   " + yabs.tr("search")), search, archived);
        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.add(left, BorderLayout.WEST);
        bar.add(row(FlowLayout.RIGHT, create), BorderLayout.EAST);
        add(bar, BorderLayout.NORTH);

        listModel = readOnly("field.name", "col.status", "col.validity", "col.prices", "col.customers", "col.sent");
        listTable = PriceListDialogs.table(listModel);
        listTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        widths(listTable, 240, 150, 190, 290, 60, 80);
        listTable.getSelectionModel().addListSelectionListener(e -> {
            int r = listTable.getSelectedRow();
            if (!e.getValueIsAdjusting() && !filling && r >= 0 && r < shown.size()) {
                open(shown.get(r));
            }
        });

        //the chosen list
        next = new PrimaryButton(" ", null);
        next.addActionListener(e -> doNext());
        JButton more = new JButton(yabs.tr("more"));
        more.addActionListener(e -> menu().show(more, 0, more.getHeight()));
        steps.setOpaque(false);
        JPanel head = new JPanel(new BorderLayout(0, ModernTheme.px(6)));
        head.setOpaque(false);
        JPanel line = new JPanel(new BorderLayout());
        line.setOpaque(false);
        line.add(row(FlowLayout.LEFT, title, state), BorderLayout.CENTER);
        line.add(row(FlowLayout.RIGHT, more, next), BorderLayout.EAST);
        head.add(line, BorderLayout.NORTH);
        head.add(steps, BorderLayout.CENTER);
        detail.setOpaque(false);
        detail.setBorder(ModernTheme.padding(8, 0));
        detail.add(head, BorderLayout.NORTH);
        prices = new PriceTable(yabs, editable, () -> refresh(list == null ? 0 : list.id));
        tabs.addTab(yabs.tr("tab.prices"), prices);

        customerModel = readOnly("col.customer", "col.customerNumber", "col.mail", "col.priority", "col.shipping");
        customerTable = PriceListDialogs.table(customerModel);
        widths(customerTable, 260, 90, 220, 110, 320);
        customerTable.getSelectionModel().addListSelectionListener(e -> buttons());
        customerTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    preview();
                }
            }
        });
        JButton add = button("customers.add", this::addCustomers, false);
        JButton drop = button("customers.remove", this::removeCustomer, true);
        JButton order = button("customers.order", this::orderLists, true);
        add.setEnabled(editable);
        JPanel customers = new JPanel(new BorderLayout(0, ModernTheme.px(6)));
        customers.setOpaque(false);
        customers.setBorder(ModernTheme.padding(8, 0));
        JPanel actions = new JPanel(new BorderLayout());
        actions.setOpaque(false);
        actions.add(editable ? row(FlowLayout.LEFT, add, drop, order) : row(FlowLayout.LEFT), BorderLayout.WEST);
        actions.add(row(FlowLayout.RIGHT, button("send.preview", this::preview, true), button("send.mark", this::markSent, true),
                button("send.mail", this::sendOne, true)), BorderLayout.EAST);
        customers.add(actions, BorderLayout.NORTH);
        customers.add(new JScrollPane(customerTable), BorderLayout.CENTER);
        tabs.addTab(yabs.tr("tab.customers"), customers);
        detail.add(tabs, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(listTable), detail);
        split.setBorder(null);
        split.setOpaque(false);
        split.setDividerLocation(ModernTheme.px(190));
        split.setResizeWeight(0.25);
        add(split, BorderLayout.CENTER);
        reload(0);
    }

    // ------------------------------------------------------------- helpers
    private static JPanel row(int align, Component... c) {
        JPanel p = new JPanel(new FlowLayout(align, ModernTheme.px(6), 0));
        p.setOpaque(false);
        for (Component x : c) {
            p.add(x);
        }
        return p;
    }

    private JButton button(String key, Runnable action, boolean needsCustomer) {
        JButton b = new JButton(yabs.tr(key));
        b.addActionListener(e -> action.run());
        if (needsCustomer) {
            single.add(b);
        }
        return b;
    }

    private DefaultTableModel readOnly(String... keys) {
        Object[] names = new Object[keys.length];
        for (int i = 0; i < keys.length; i++) {
            names[i] = yabs.tr(keys[i]);
        }
        return new DefaultTableModel(names, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private static void widths(JTable t, int... w) {
        for (int i = 0; i < w.length; i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
        }
    }

    private void failed(Exception e) {
        Log.Debug(PriceListPanel.class, e);
        yabs.error(yabs.tr("error", String.valueOf(e.getMessage())));
    }

    private interface Work {

        void run(Connection c) throws Exception;
    }

    private void with(Work w) {
        try {
            w.run(PriceListStore.connection());
        } catch (Exception e) {
            failed(e);
        }
    }

    // ------------------------------------------------------------- the lists
    /**
     * Reads everything again, also products changed elsewhere
     *
     * @param select the list to open, 0: as before
     */
    void reload(int select) {
        catalog = PriceListService.catalog();
        int id = select > 0 ? select : list == null ? 0 : list.id;
        refresh(id);
        if (list == null && !shown.isEmpty()) {
            refresh(shown.get(0).id);
        }
    }

    /**
     * Reads the lists again and opens one of them
     */
    private void refresh(int id) {
        with(c -> {
            lists.clear();
            lists.addAll(PriceListStore.all(c));
            PriceList found = null;
            for (PriceList l : lists) {
                found = l.id == id ? l : found;
            }
            if (found != null && PriceRules.ARCHIVED.equals(found.status)) {
                archived.setSelected(true);
            }
            showLists();
            open(found);
        });
    }

    private void showLists() {
        with(c -> {
            Map<Integer, int[]> counts = PriceListStore.counts(c);
            String[] words = search.getText().toLowerCase(Locale.ROOT).trim().split("\\s+");
            filling = true;
            shown.clear();
            listModel.setRowCount(0);
            for (PriceList l : lists) {
                if (PriceRules.ARCHIVED.equals(l.status) && !archived.isSelected() || !PriceListDialogs.matches(l.name, words)) {
                    continue;
                }
                int[] n = counts.getOrDefault(l.id, new int[3]);
                List<String> what = new ArrayList<String>();
                if (l.discount != null) {
                    what.add(yabs.tr("prices.general", PriceListDocument.number(l.discount)));
                }
                if (!l.groups.isEmpty()) {
                    what.add(yabs.tr("prices.groups", String.valueOf(l.groups.size())));
                }
                if (n[0] > 0) {
                    what.add(yabs.tr("prices.articles", String.valueOf(n[0])));
                }
                shown.add(l);
                listModel.addRow(new Object[]{l.name, status(l, LocalDate.now(), yabs::tr), PriceListDocument.validity(l, yabs::tr),
                    String.join(", ", what), n[1], n[1] == 0 ? "" : n[2] + " / " + n[1]});
                if (list != null && l.id == list.id) {
                    listTable.setRowSelectionInterval(shown.size() - 1, shown.size() - 1);
                }
            }
            filling = false;
        });
    }

    static String status(PriceList l, LocalDate today, PriceListDocument.Texts t) {
        if (!l.isActive()) {
            return t.tr("status." + l.status);
        }
        return l.validFrom != null && l.validFrom.isAfter(today) ? t.tr("status.future", PriceListDocument.day(l.validFrom))
                : t.tr(l.isValid(today) ? "status.ACTIVE" : "status.expired");
    }

    private void open(PriceList l) {
        boolean other = list == null || l == null || list.id != l.id;
        list = l;
        detail.setVisible(l != null);
        if (l == null) {
            return;
        }
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).id == l.id && listTable.getSelectedRow() != i) {
                filling = true;
                listTable.setRowSelectionInterval(i, i);
                filling = false;
            }
        }
        if (other) {
            receivers.clear();
            customersKnown = false;
        }
        with(c -> {
            hasPrices = l.discount != null || !l.groups.isEmpty() || !PriceListStore.entries(c, l.id, 0).isEmpty();
            prices.setList(l, catalog);
        });
        head();
        loadCustomers();
    }

    /**
     * The state of the shipping needs the prices of each customer: in the
     * background
     */
    private void loadCustomers() {
        final int ticket = ++loading;
        final PriceList l = list;
        final Catalog cat = catalog;
        yabs.background(() -> {
            List<Receiver> r = new ArrayList<Receiver>();
            try {
                Connection c = PriceListStore.connection();
                List<Sent> sent = PriceListStore.sent(c, l.id, 0);
                Map<Integer, Map<Integer, List<Entry>>> cache = new HashMap<Integer, Map<Integer, List<Entry>>>();
                for (int id : PriceListStore.customers(c, l.id)) {
                    Contact contact = PriceListService.contact(id);
                    if (contact == null) {
                        continue;
                    }
                    Receiver x = new Receiver();
                    x.contact = contact;
                    x.mail = PriceListMail.of(yabs, c, l, contact, cat, cache);
                    x.shipping = PriceListService.shipping(sent, id, x.mail.digest);
                    for (Sent s : sent) {
                        if (x.last == null && s.contactId == id) {
                            x.last = s;
                        }
                    }
                    for (PriceList o : PriceListStore.ofCustomer(c, id)) {
                        if (!PriceRules.ARCHIVED.equals(o.status)) {
                            x.lists++;
                            x.position = o.id == l.id ? x.lists : x.position;
                        }
                    }
                    r.add(x);
                }
                r.sort((a, b) -> PriceListService.name(a.contact).compareToIgnoreCase(PriceListService.name(b.contact)));
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
            return r;
        }, r -> {
            if (ticket == loading) {
                showCustomers(r);
            }
        });
    }

    private void showCustomers(List<Receiver> r) {
        List<Integer> selected = new ArrayList<Integer>();
        for (Receiver x : selectedReceivers()) {
            selected.add(x.contact.__getIDS());
        }
        receivers.clear();
        receivers.addAll(r);
        customersKnown = true;
        customerModel.setRowCount(0);
        for (Receiver x : r) {
            String when = x.last == null ? "" : x.last.at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
            String to = x.last == null || x.last.recipient.isEmpty() ? yabs.tr("sent.otherWay") : x.last.recipient;
            String address = PriceListMail.address(x.contact);
            customerModel.addRow(new Object[]{PriceListService.name(x.contact), PriceListService.nn(x.contact.__getCNumber()),
                address.isEmpty() ? yabs.tr("mail.none") : address,
                x.lists < 2 ? "" : yabs.tr("priority.of", String.valueOf(x.position), String.valueOf(x.lists)),
                yabs.tr("shipping." + x.shipping.name(), when, to)});
            if (selected.contains(x.contact.__getIDS())) {
                customerTable.addRowSelectionInterval(customerModel.getRowCount() - 1, customerModel.getRowCount() - 1);
            }
        }
        head();
        buttons();
    }

    private List<Receiver> selectedReceivers() {
        List<Receiver> l = new ArrayList<Receiver>();
        for (int i : customerTable.getSelectedRows()) {
            if (i < receivers.size()) {
                l.add(receivers.get(i));
            }
        }
        return l;
    }

    private void buttons() {
        for (JButton b : single) {
            b.setEnabled(customerTable.getSelectedRowCount() > 0);
        }
    }

    // ------------------------------------------------------------- the steps
    static Step next(PriceList l, boolean hasPrices, int customers, int open, boolean successor, LocalDate today, int remindDays) {
        if (PriceRules.ARCHIVED.equals(l.status)) {
            return Step.DONE;
        }
        boolean ends = l.validTo != null && !l.validTo.isAfter(today.plusDays(remindDays));
        if (l.isActive() && l.validTo != null && l.validTo.isBefore(today)) {
            return successor ? Step.DONE : Step.RENEW;
        }
        return !hasPrices ? Step.PRICES : customers == 0 ? Step.CUSTOMERS : !l.isActive() ? Step.RELEASE
                : open > 0 ? Step.SEND : ends && !successor ? Step.RENEW : Step.DONE;
    }

    private int open() {
        int n = 0;
        for (Receiver r : receivers) {
            n += r.shipping == Shipping.SENT ? 0 : 1;
        }
        return n;
    }

    private boolean hasSuccessor() {
        for (PriceList l : lists) {
            if (l.replacesId == list.id) {
                return true;
            }
        }
        return false;
    }

    private Step step() {
        return next(list, hasPrices, receivers.size(), open(), hasSuccessor(), LocalDate.now(), PriceListStore.Settings.load().remindDays);
    }

    private void head() {
        if (list == null) {
            return;
        }
        Step now = step();
        title.setText(list.name);
        state.setText(status(list, LocalDate.now(), yabs::tr) + "  \u00b7  " + PriceListDocument.validity(list, yabs::tr));
        state.setForeground(ModernTheme.muted());
        boolean[] done = {hasPrices, !receivers.isEmpty(), list.isActive(), list.isActive() && !receivers.isEmpty() && open() == 0};
        steps.removeAll();
        for (int i = 0; i < done.length; i++) {
            Step s = Step.values()[i];
            JLabel l = new JLabel((done[i] ? "\u2713 " : (i + 1) + ". ") + yabs.tr("step." + s.name()));
            l.setFont(ModernTheme.font(0, s == now ? Font.BOLD : Font.PLAIN));
            l.setForeground(s == now ? ModernTheme.accent() : done[i] ? ModernTheme.foreground() : ModernTheme.muted());
            steps.add(l);
            if (i < done.length - 1) {
                JLabel arrow = new JLabel(" \u2192 ");
                arrow.setForeground(ModernTheme.muted());
                steps.add(arrow);
            }
        }
        steps.revalidate();
        steps.repaint();
        next.setText(yabs.tr("next." + now.name(), String.valueOf(open())));
        //as long as the customers are read, the step is not sure; sending changes nothing in the list
        next.setVisible(now != Step.DONE && customersKnown && (editable || now == Step.SEND));
        tabs.setTitleAt(1, yabs.tr("tab.customers") + (receivers.isEmpty() ? "" : " (" + receivers.size() + ")"));
    }

    private void doNext() {
        prices.stopEditing();
        switch (step()) {
            case PRICES:
                tabs.setSelectedIndex(0);
                prices.focusPrices();
                break;
            case CUSTOMERS:
                addCustomers();
                break;
            case RELEASE:
                release();
                break;
            case SEND:
                tabs.setSelectedIndex(1);
                sendAll();
                break;
            case RENEW:
                renew();
                break;
            default:
        }
    }

    private JPopupMenu menu() {
        JPopupMenu m = new JPopupMenu();
        if (editable) {
            item(m, "menu.edit", () -> changed(PriceListDialogs.edit(this, yabs, list)));
            item(m, "menu.discounts", () -> changed(PriceListDialogs.discounts(this, yabs, list, catalog)));
            item(m, "menu.documents", this::fromDocuments);
            m.addSeparator();
        }
        item(m, "menu.preview", () -> pdf(null));
        item(m, "menu.csv", this::csv);
        if (editable) {
            m.addSeparator();
            item(m, "menu.renew", this::renew);
            if (list.isActive()) {
                item(m, "menu.draft", () -> status(PriceRules.DRAFT, "menu.draft", "draft.ask"));
            }
            if (PriceRules.ARCHIVED.equals(list.status)) {
                item(m, "menu.restore", () -> status(PriceRules.DRAFT, null, null));
            } else {
                item(m, "menu.archive", () -> status(PriceRules.ARCHIVED, "menu.archive", "archive.ask"));
            }
            item(m, "menu.delete", this::delete);
        }
        return m;
    }

    private void item(JPopupMenu m, String key, Runnable r) {
        JMenuItem i = new JMenuItem(yabs.tr(key));
        i.addActionListener(e -> {
            prices.stopEditing();
            r.run();
        });
        m.add(i);
    }

    private void changed(boolean yes) {
        //also after cancel: the dialog may have changed nothing, but reading again is cheap
        refresh(list.id);
    }

    // ------------------------------------------------------------- actions
    /**
     * @param customer null: no customer yet
     */
    void createFor(Contact customer) {
        if (!editable) {
            yabs.notify(yabs.tr("problem.rights"));
            return;
        }
        PriceList l = PriceListDialogs.create(this, yabs, catalog, customer);
        if (l != null) {
            search.setText("");
            refresh(l.id);
            tabs.setSelectedIndex(0);
        }
    }

    private void addCustomers() {
        with(c -> {
            List<Integer> ids = PriceListDialogs.customers(this, yabs, PriceListStore.customers(c, list.id));
            for (int id : ids) {
                PriceListStore.assign(c, list.id, id);
            }
            if (!ids.isEmpty()) {
                tabs.setSelectedIndex(1);
                refresh(list.id);
            }
        });
    }

    private void removeCustomer() {
        List<Receiver> l = selectedReceivers();
        if (l.isEmpty() || !PriceListDialogs.ask(this, yabs, yabs.tr("customers.remove"), yabs.tr("customers.remove.ask", String.valueOf(l.size())))) {
            return;
        }
        with(c -> {
            for (Receiver r : l) {
                PriceListStore.unassign(c, list.id, r.contact.__getIDS());
            }
            refresh(list.id);
        });
    }

    private void orderLists() {
        List<Receiver> l = selectedReceivers();
        if (l.size() != 1) {
            yabs.notify(yabs.tr("problem.one"));
            return;
        }
        PriceListDialogs.order(this, yabs, l.get(0).contact, () -> {
            List<PriceList> r = new ArrayList<PriceList>();
            with(c -> r.addAll(PriceListStore.ofCustomer(c, l.get(0).contact.__getIDS())));
            return r;
        });
        refresh(list.id);
    }

    private void fromDocuments() {
        with(c -> {
            Contact contact = receivers.size() == 1 ? receivers.get(0).contact : mpv5.ui.dialogs.ChooseCustomerDialog.choose(this, null);
            if (contact != null) {
                int n = PriceListService.addLastPrices(c, list, contact.__getIDS(), catalog);
                yabs.notify(n == 0 ? yabs.tr("documents.none") : yabs.tr("documents.done", String.valueOf(n)));
                refresh(list.id);
            }
        });
    }

    private void renew() {
        PriceList l = PriceListDialogs.renew(this, yabs, list);
        if (l != null) {
            refresh(l.id);
            tabs.setSelectedIndex(0);
        }
    }

    private void status(String status, String key, String question) {
        if (question != null && !PriceListDialogs.ask(this, yabs, yabs.tr(key), yabs.tr(question, list.name))) {
            return;
        }
        with(c -> {
            list.status = status;
            PriceListStore.save(c, list);
            int id = PriceRules.ARCHIVED.equals(status) && !archived.isSelected() ? 0 : list.id;
            refresh(id);
        });
    }

    private void delete() {
        if (!PriceListDialogs.ask(this, yabs, yabs.tr("menu.delete"), yabs.tr("delete.ask", list.name))) {
            return;
        }
        with(c -> {
            for (Sent s : PriceListStore.sent(c, list.id, 0)) {
                PriceListService.deleteFile(yabs.dataFolder(), s);
            }
            PriceListStore.delete(c, list.id);
            refresh(0);
        });
    }

    private void release() {
        with(c -> {
            List<Line> all = PriceListService.lines(c, list, 0, catalog);
            if (all.isEmpty()) {
                yabs.notify(yabs.tr("problem.noArticles"));
                return;
            }
            StringBuilder b = new StringBuilder(yabs.tr("release.text", list.name, PriceListDocument.validity(list, yabs::tr),
                    String.valueOf(receivers.size()), String.valueOf(all.size())));
            int loss = 0;
            for (Line l : all) {
                for (BigDecimal p : l.prices.values()) {
                    if (l.article.cost.signum() > 0 && p.compareTo(l.article.cost) < 0) {
                        loss++;
                        break;
                    }
                }
            }
            List<String> hints = new ArrayList<String>();
            if (loss > 0) {
                hints.add(yabs.tr("release.loss", String.valueOf(loss)));
            }
            int noMail = 0;
            for (Receiver r : receivers) {
                noMail += PriceListMail.address(r.contact).isEmpty() ? 1 : 0;
            }
            if (noMail > 0) {
                hints.add(yabs.tr("release.noMail", String.valueOf(noMail)));
            }
            LocalDate from = list.validFrom != null ? list.validFrom : LocalDate.now();
            PriceList old = list.replacesId > 0 ? PriceListStore.load(c, list.replacesId) : null;
            if (old != null && (old.validTo == null || !old.validTo.isBefore(from))) {
                hints.add(yabs.tr("release.replaces", old.name, PriceListDocument.day(from.minusDays(1))));
            }
            for (String h : hints) {
                b.append("\n\u2022 ").append(h);
            }
            if (PriceListDialogs.ask(this, yabs, yabs.tr("next.RELEASE"), b.toString())) {
                PriceListService.release(c, list);
                tabs.setSelectedIndex(1);
                refresh(list.id);
            }
        });
    }

    // ------------------------------------------------------------- sending
    private void preview() {
        List<Receiver> l = selectedReceivers();
        if (!l.isEmpty()) {
            pdf(l.get(0));
        }
    }

    /**
     * @param r null: the list without customer
     */
    private void pdf(Receiver r) {
        with(c -> {
            PriceListMail m = r != null ? r.mail : PriceListMail.of(yabs, c, list, null, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
            yabs.openFile(m.pdf());
        });
    }

    private void csv() {
        with(c -> {
            PriceListMail m = PriceListMail.of(yabs, c, list, null, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
            DialogForFile d = new DialogForFile(DialogForFile.FILES_ONLY, m.fileName() + ".csv");
            if (d.saveFile()) {
                Files.write(d.getFile().toPath(), PriceListDocument.csv(list, m.lines, m.letter(), yabs::tr).getBytes(StandardCharsets.UTF_8));
                yabs.notify(yabs.tr("csv.done", d.getFile().getName()));
            }
        });
    }

    /**
     * Customers may only get what is really valid
     */
    private boolean maySend() {
        if (!list.isActive()) {
            yabs.notify(yabs.tr("problem.notReleased"));
            return false;
        }
        return true;
    }

    private void markSent() {
        List<Receiver> l = selectedReceivers();
        if (l.isEmpty() || !maySend() || !PriceListDialogs.ask(this, yabs, yabs.tr("send.mark"), yabs.tr("send.mark.ask", String.valueOf(l.size())))) {
            return;
        }
        with(c -> {
            for (Receiver r : l) {
                r.mail.record(r.mail.pdf(), "");
            }
            refresh(list.id);
        });
    }

    private void sendOne() {
        List<Receiver> l = selectedReceivers();
        if (l.isEmpty() || !maySend() || !mailReady()) {
            return;
        }
        if (l.size() > 1) {
            send(l);
            return;
        }
        Receiver r = l.get(0);
        with(c -> {
            File pdf = r.mail.pdf();
            List<String> log = java.util.Collections.synchronizedList(new ArrayList<String>());
            SimpleMail m = r.mail.mail(log);
            if (!MailPreviewDialog.confirm(m, java.util.Collections.singletonList(pdf))) {
                return;
            }
            final int id = list.id;
            yabs.background(() -> {
                try {
                    m.set(pdf, null);
                    if (m.isSent()) {
                        r.mail.record(pdf, m.getRecipientsAddress());
                        return yabs.tr("send.done", "1");
                    }
                } catch (Exception e) {
                    Log.Debug(PriceListPanel.class, e);
                    log.add(String.valueOf(e.getMessage()));
                }
                return yabs.tr("send.failed") + "\n" + String.join("\n", log);
            }, message -> {
                yabs.popup(message);
                sent(id);
            });
        });
    }

    private void sent(int id) {
        if (list != null && list.id == id) {
            refresh(id);
        } else {
            showLists();
        }
    }

    private boolean mailReady() {
        if (!PriceListMail.isMailConfigured()) {
            JOptionPane.showMessageDialog(this, yabs.tr("mail.notConfigured"), yabs.tr("send.mail"), JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        return true;
    }

    private void sendAll() {
        List<Receiver> l = new ArrayList<Receiver>();
        for (Receiver r : receivers) {
            if (r.shipping != Shipping.SENT) {
                l.add(r);
            }
        }
        if (maySend() && mailReady()) {
            if (l.size() == 1) {
                int i = receivers.indexOf(l.get(0));
                customerTable.setRowSelectionInterval(i, i);
                sendOne();
            } else {
                send(l);
            }
        }
    }

    /**
     * Several customers, after one question naming them
     */
    private void send(List<Receiver> all) {
        List<Receiver> to = new ArrayList<Receiver>();
        List<String> without = new ArrayList<String>();
        StringBuilder names = new StringBuilder();
        for (Receiver r : all) {
            if (PriceListMail.address(r.contact).isEmpty()) {
                without.add(PriceListService.name(r.contact));
            } else {
                to.add(r);
                if (to.size() <= 15) {
                    names.append("\n\u2022 ").append(PriceListService.name(r.contact)).append(" \u2013 ").append(PriceListMail.address(r.contact));
                }
            }
        }
        if (to.size() > 15) {
            names.append("\n\u2026 ").append(yabs.tr("send.more", String.valueOf(to.size() - 15)));
        }
        String missing = without.isEmpty() ? "" : "\n\n" + yabs.tr("send.withoutMail", String.join(", ", without.subList(0, Math.min(10, without.size())))
                + (without.size() > 10 ? " \u2026" : ""));
        if (to.isEmpty()) {
            JOptionPane.showMessageDialog(this, missing.trim(), yabs.tr("send.mail"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (!PriceListDialogs.ask(this, yabs, yabs.tr("send.now"), yabs.tr("send.ask", list.name, String.valueOf(to.size())) + names + missing)) {
            return;
        }
        final int id = list.id;
        next.setEnabled(false);
        yabs.notify(yabs.tr("send.running", String.valueOf(to.size())));
        yabs.background(() -> {
            int ok = 0;
            StringBuilder problems = new StringBuilder();
            for (Receiver r : to) {
                String problem = r.mail.send();
                if (problem == null) {
                    ok++;
                } else {
                    problems.append("\n\u2022 ").append(PriceListService.name(r.contact)).append(": ").append(problem);
                }
            }
            return yabs.tr("send.done", String.valueOf(ok)) + (problems.length() == 0 ? "" : "\n\n" + yabs.tr("send.problems") + problems);
        }, message -> {
            next.setEnabled(true);
            yabs.popup(message);
            sent(id);
        });
    }
}
