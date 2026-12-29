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
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseSearch;
import mpv5.db.objects.Contact;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.beans.LabeledDateChooser;
import mpv5.ui.dialogs.ChooseCustomerDialog;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import org.openyabs.pricelist.PriceListService.Catalog;
import org.openyabs.pricelist.PriceRules.PriceList;

/**
 * The dialogs of the price lists
 */
final class PriceListDialogs {

    private PriceListDialogs() {
    }

    /**
     * Equalizes the preferred and minimum height of all given controls in a row.
     */
    static void sameHeight(JComponent... components) {
        int h = ModernTheme.px(30);
        for (JComponent c : components) {
            if (c != null) {
                h = Math.max(h, c.getPreferredSize().height);
            }
        }
        for (JComponent c : components) {
            if (c != null) {
                Dimension pref = c.getPreferredSize();
                Dimension sized = new Dimension(pref.width, h);
                c.setPreferredSize(sized);
                c.setMinimumSize(new Dimension(c.getMinimumSize().width, h));
            }
        }
    }

    // ------------------------------------------------------------- frame
    /**
     * @param ok checks and saves; returns the problem to show, null to close
     * @return true if it was closed with the main button
     */
    static boolean show(Component parent, String title, JComponent content, String okText, ExtensionContext yabs, Callable<String> ok) {
        Window owner = parent == null ? null : parent instanceof Window ? (Window) parent : SwingUtilities.getWindowAncestor(parent);
        final JDialog d = new JDialog(owner, title, JDialog.ModalityType.APPLICATION_MODAL);
        final boolean[] done = {false};
        JLabel error = new JLabel(" ");
        error.setForeground(Applets.DANGER);
        PrimaryButton okButton = new PrimaryButton(okText, null);
        okButton.addActionListener(e -> {
            String problem;
            try {
                problem = ok.call();
            } catch (Exception x) {
                Log.Debug(PriceListDialogs.class, x);
                problem = yabs.tr("error", String.valueOf(x.getMessage()));
            }
            if (problem == null) {
                done[0] = true;
                d.dispose();
            } else {
                error.setText(problem);
                d.pack();
            }
        });
        JButton cancel = new JButton(yabs.tr("cancel"));
        cancel.addActionListener(e -> d.dispose());
        sameHeight(cancel, okButton);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(okButton);
        JPanel bottom = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(6)));
        bottom.setOpaque(false);
        bottom.add(error, BorderLayout.NORTH);
        bottom.add(buttons, BorderLayout.EAST);
        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(14, 16));
        root.add(content, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.getRootPane().setDefaultButton(okButton);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.pack();
        //wrapped hints know their height only after they got a width
        d.pack();
        d.setMinimumSize(d.getSize());
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
        return done[0];
    }

    /**
     * From / until with an optional end
     */
    private static final class Validity {

        final LabeledDateChooser from = ModernTheme.plain(new LabeledDateChooser());
        final LabeledDateChooser to = ModernTheme.plain(new LabeledDateChooser());
        final JCheckBox limited;

        Validity(ExtensionContext yabs, LocalDate f, LocalDate t) {
            limited = new JCheckBox(yabs.tr("field.limited"), t != null);
            limited.setOpaque(false);
            from.setDate(PriceListService.date(f == null ? LocalDate.now() : f));
            to.setDate(PriceListService.date(t == null ? endOfYear(f) : t));
            //as high as the other fields
            int height = ModernTheme.roomy(new JTextField("0")).getPreferredSize().height;
            for (LabeledDateChooser d : new LabeledDateChooser[]{from, to}) {
                Dimension size = new Dimension(Math.max(ModernTheme.px(150), d.getDateChooser().getPreferredSize().width), height);
                d.getDateChooser().setPreferredSize(size);
                d.getDateChooser().setMinimumSize(size);
            }
            to.getDateChooser().setVisible(t != null);
            limited.addActionListener(e -> to.getDateChooser().setVisible(limited.isSelected()));
        }

        static LocalDate endOfYear(LocalDate f) {
            return LocalDate.of((f == null ? LocalDate.now() : f).getYear(), 12, 31);
        }

        void addTo(Card card, ExtensionContext yabs) {
            JPanel p = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
            p.setOpaque(false);
            p.add(limited, BorderLayout.WEST);
            p.add(to.getDateChooser(), BorderLayout.CENTER);
            card.row(Card.field(yabs.tr("field.from"), from.getDateChooser()), Card.field(yabs.tr("field.to"), p));
        }

        LocalDate from() {
            return local(from.getDate());
        }

        LocalDate to() {
            return limited.isSelected() ? local(to.getDate()) : null;
        }

        private static LocalDate local(Date d) {
            return PriceListService.local(d);
        }

        String problem(ExtensionContext yabs) {
            return to() != null && to().isBefore(from()) ? yabs.tr("problem.dates") : null;
        }
    }

    // ------------------------------------------------------------- new list
    enum Basis {
        STANDARD, DISCOUNT, GROUP, EMPTY, COPY, DOCUMENTS
    }

    private static final class GroupChoice {

        final int id;
        final String label;

        GroupChoice(int id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * @param customer the customer the list is for, may be null
     * @return the new list (draft), null if cancelled
     */
    static PriceList create(Component parent, ExtensionContext yabs, Catalog catalog, Contact customer) {
        final Contact[] chosen = {customer};
        final PriceList[] result = {null};
        final JTextField name = ModernTheme.roomy(new JTextField(defaultName(yabs, customer), 34));
        final JTextField who = ModernTheme.roomy(new JTextField(customer == null ? "" : PriceListService.name(customer), 24));
        who.setEditable(false);
        final JComboBox<String> basis = ModernTheme.roomyCombo(new JComboBox<String>());
        for (Basis b : Basis.values()) {
            basis.addItem(yabs.tr("basis." + b.name()));
        }
        final JTextField discount = ModernTheme.roomy(new JTextField("5", 8));
        final JComboBox<GroupChoice> groupCombo = ModernTheme.roomyCombo(new JComboBox<GroupChoice>());
        if (catalog != null && catalog.groups != null) {
            List<Map.Entry<Integer, String>> sortedGroups = new ArrayList<Map.Entry<Integer, String>>(catalog.groups.entrySet());
            sortedGroups.sort((a, b) -> a.getValue().compareToIgnoreCase(b.getValue()));
            for (Map.Entry<Integer, String> g : sortedGroups) {
                groupCombo.addItem(new GroupChoice(g.getKey(), g.getValue()));
            }
        }
        final JTextField groupDiscount = ModernTheme.roomy(new JTextField("0", 8));
        final JComboBox<PriceList> source = ModernTheme.roomyCombo(new JComboBox<PriceList>());
        final JTextField change = ModernTheme.roomy(new JTextField("0", 8));
        try {
            for (PriceList l : PriceListStore.all(PriceListStore.connection())) {
                source.addItem(l);
            }
        } catch (Exception e) {
            Log.Debug(PriceListDialogs.class, e);
        }
        final Validity validity = new Validity(yabs, LocalDate.now(), null);
        final String[] lastAutoName = {defaultName(yabs, customer)};

        JButton pick = new JButton(yabs.tr("choose"));
        sameHeight(who, pick);
        pick.addActionListener(e -> {
            Contact c = ChooseCustomerDialog.choose(pick, null);
            if (c != null) {
                boolean ownName = !name.getText().trim().equals(lastAutoName[0]);
                chosen[0] = c;
                who.setText(PriceListService.name(c));
                if (!ownName) {
                    lastAutoName[0] = defaultName(yabs, c);
                    name.setText(lastAutoName[0]);
                }
            }
        });
        JPanel w = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        w.setOpaque(false);
        w.add(who, BorderLayout.CENTER);
        w.add(pick, BorderLayout.EAST);

        final JLabel info = new JLabel(" ");
        info.setForeground(ModernTheme.muted());
        //wide enough for the longest explanation
        int widest = 0;
        for (Basis b : Basis.values()) {
            widest = Math.max(widest, info.getFontMetrics(info.getFont()).stringWidth(yabs.tr("basis." + b.name() + ".info")));
        }
        info.setPreferredSize(new Dimension(widest + ModernTheme.px(8), info.getPreferredSize().height));
        Card card = new Card(yabs.tr("new.card"));
        card.row(Card.field(yabs.tr("field.customer"), w));
        card.row(Card.field(yabs.tr("field.name"), name));
        card.row(Card.field(yabs.tr("field.basis"), basis));
        card.addFull(info);

        final Card discountRow = new Card(null).flat();
        discountRow.row(Card.field(yabs.tr("field.discount"), discount));
        final Card groupRow = new Card(null).flat();
        groupRow.row(Card.field(yabs.tr("field.group"), groupCombo, 2), Card.field(yabs.tr("field.discount"), groupDiscount));
        final Card copyRow = new Card(null).flat();
        copyRow.row(Card.field(yabs.tr("field.source"), source, 2), Card.field(yabs.tr("field.change"), change));
        card.addFull(discountRow);
        card.addFull(groupRow);
        card.addFull(copyRow);
        validity.addTo(card, yabs);

        Runnable syncAutoName = () -> {
            Basis b = Basis.values()[basis.getSelectedIndex()];
            if (chosen[0] == null && b == Basis.GROUP && groupCombo.getSelectedItem() instanceof GroupChoice) {
                boolean ownName = !name.getText().trim().equals(lastAutoName[0]);
                if (!ownName) {
                    String year = String.valueOf(LocalDate.now().getYear());
                    lastAutoName[0] = ((GroupChoice) groupCombo.getSelectedItem()).label + " " + year;
                    name.setText(lastAutoName[0]);
                }
            } else if (chosen[0] == null && b != Basis.GROUP) {
                boolean ownName = !name.getText().trim().equals(lastAutoName[0]);
                if (!ownName) {
                    lastAutoName[0] = defaultName(yabs, null);
                    name.setText(lastAutoName[0]);
                }
            }
        };

        Runnable update = () -> {
            Basis b = Basis.values()[basis.getSelectedIndex()];
            discountRow.setVisible(b == Basis.DISCOUNT);
            groupRow.setVisible(b == Basis.GROUP);
            copyRow.setVisible(b == Basis.COPY);
            info.setText(yabs.tr("basis." + b.name() + ".info"));
            syncAutoName.run();
            Window win = SwingUtilities.getWindowAncestor(card);
            if (win != null) {
                win.pack();
            }
        };
        basis.addActionListener(e -> update.run());
        groupCombo.addActionListener(e -> syncAutoName.run());
        update.run();

        show(parent, yabs.tr("new.title"), card, yabs.tr("new.ok"), yabs, () -> {
            Basis b = Basis.values()[basis.getSelectedIndex()];
            if (name.getText().trim().isEmpty()) {
                return yabs.tr("problem.name");
            }
            if (validity.problem(yabs) != null) {
                return validity.problem(yabs);
            }
            BigDecimal percent = PriceListService.decimal(b == Basis.DISCOUNT ? discount.getText()
                    : b == Basis.GROUP ? groupDiscount.getText()
                    : b == Basis.COPY ? change.getText() : "0");
            if (!isPercent(percent)) {
                return yabs.tr("problem.percent");
            }
            if (b == Basis.DOCUMENTS && chosen[0] == null) {
                return yabs.tr("problem.customer");
            }
            if (b == Basis.GROUP && !(groupCombo.getSelectedItem() instanceof GroupChoice)) {
                return yabs.tr("problem.group");
            }
            if (b == Basis.COPY && source.getSelectedItem() == null) {
                return yabs.tr("problem.source");
            }
            Connection c = PriceListStore.connection();
            PriceList l;
            if (b == Basis.COPY) {
                l = PriceListService.copy(c, (PriceList) source.getSelectedItem(), name.getText().trim(), validity.from(), validity.to(), percent, false);
            } else {
                l = new PriceList();
                l.name = name.getText().trim();
                l.validFrom = validity.from();
                l.validTo = validity.to();
                l.discount = b == Basis.STANDARD ? BigDecimal.ZERO : b == Basis.DISCOUNT ? percent : null;
                if (b == Basis.GROUP) {
                    GroupChoice g = (GroupChoice) groupCombo.getSelectedItem();
                    l.groups.put(g.id, percent);
                    l.showStandard = percent.signum() != 0;
                } else {
                    l.showStandard = b == Basis.DISCOUNT;
                }
                PriceListStore.save(c, l);
            }
            if (chosen[0] != null) {
                PriceListStore.assign(c, l.id, chosen[0].__getIDS());
                if (b == Basis.DOCUMENTS && PriceListService.addLastPrices(c, l, chosen[0].__getIDS(), catalog) == 0) {
                    yabs.notify(yabs.tr("documents.none"));
                }
            }
            result[0] = l;
            return null;
        });
        return result[0];
    }

    private static String defaultName(ExtensionContext yabs, Contact c) {
        String year = String.valueOf(LocalDate.now().getYear());
        return c == null ? yabs.tr("name.default", year) : PriceListService.name(c) + " " + year;
    }

    static boolean isPercent(BigDecimal d) {
        return d != null && d.abs().compareTo(new BigDecimal("100")) <= 0;
    }

    // ------------------------------------------------------------- edit
    static boolean edit(Component parent, ExtensionContext yabs, PriceList l) {
        JTextField name = ModernTheme.roomy(new JTextField(l.name, 34));
        Validity validity = new Validity(yabs, l.validFrom, l.validTo);
        JSpinner decimals = new JSpinner(new SpinnerNumberModel(Math.max(0, Math.min(4, l.decimals)), 0, 4, 1));
        JComboBox<String> gross = ModernTheme.roomyCombo(new JComboBox<String>(new String[]{yabs.tr("field.net"), yabs.tr("field.gross")}));
        gross.setSelectedIndex(l.gross ? 1 : 0);
        JCheckBox standard = new JCheckBox(yabs.tr("field.showStandard"), l.showStandard);
        standard.setOpaque(false);
        JTextArea note = new JTextArea(l.note, 4, 34);
        note.setLineWrap(true);
        note.setWrapStyleWord(true);
        ModernTheme.tabLeaves(note);
        Card card = new Card(yabs.tr("edit.card"));
        card.row(Card.field(yabs.tr("field.name"), name));
        validity.addTo(card, yabs);
        card.row(Card.field(yabs.tr("field.display"), gross, 2), Card.field(yabs.tr("field.decimals"), decimals));
        card.addFull(standard);
        card.row(Card.field(yabs.tr("field.note"), new JScrollPane(note)));
        return show(parent, yabs.tr("edit.title"), card, yabs.tr("save"), yabs, () -> {
            if (name.getText().trim().isEmpty()) {
                return yabs.tr("problem.name");
            }
            if (validity.problem(yabs) != null) {
                return validity.problem(yabs);
            }
            l.name = name.getText().trim();
            l.validFrom = validity.from();
            l.validTo = validity.to();
            l.decimals = ((Number) decimals.getValue()).intValue();
            l.gross = gross.getSelectedIndex() == 1;
            l.showStandard = standard.isSelected();
            l.note = note.getText();
            PriceListStore.save(PriceListStore.connection(), l);
            return null;
        });
    }

    // ------------------------------------------------------------- new version
    static PriceList renew(Component parent, ExtensionContext yabs, PriceList from) {
        LocalDate start = from.validTo != null && !from.validTo.isBefore(LocalDate.now()) ? from.validTo.plusDays(1)
                : LocalDate.of(LocalDate.now().getYear() + 1, 1, 1);
        JTextField name = ModernTheme.roomy(new JTextField(nextName(from.name, start), 34));
        JTextField change = ModernTheme.roomy(new JTextField("0", 8));
        Validity validity = new Validity(yabs, start, from.validTo == null ? null : Validity.endOfYear(start));
        Card card = new Card(yabs.tr("renew.card"));
        card.addFull(Applets.plainHint(yabs.tr("renew.info")));
        card.row(Card.field(yabs.tr("field.name"), name, 2), Card.field(yabs.tr("field.change"), change));
        validity.addTo(card, yabs);
        final PriceList[] result = {null};
        show(parent, yabs.tr("renew.title", from.name), card, yabs.tr("renew.ok"), yabs, () -> {
            BigDecimal percent = PriceListService.decimal(change.getText());
            if (name.getText().trim().isEmpty()) {
                return yabs.tr("problem.name");
            }
            if (!isPercent(percent)) {
                return yabs.tr("problem.percent");
            }
            if (validity.problem(yabs) != null) {
                return validity.problem(yabs);
            }
            if (from.validFrom != null && !validity.from().isAfter(from.validFrom)) {
                return yabs.tr("problem.successor", PriceListDocument.day(from.validFrom));
            }
            result[0] = PriceListService.renew(PriceListStore.connection(), from, name.getText().trim(), validity.from(), validity.to(), percent);
            return null;
        });
        return result[0];
    }

    /**
     * "Dealers 2026" becomes "Dealers 2027"
     */
    static String nextName(String name, LocalDate start) {
        String year = String.valueOf(start.getYear());
        String next = name.replaceAll("\\b20\\d\\d\\b", year);
        return next.equals(name) && !name.contains(year) ? name + " " + year : next;
    }

    // ------------------------------------------------------------- discounts
    /**
     * General discount and discounts of product groups
     */
    static boolean discounts(Component parent, ExtensionContext yabs, PriceList l, Catalog catalog) {
        JTextField general = ModernTheme.roomy(new JTextField(l.discount == null ? "" : PriceListDocument.number(l.discount), 8));
        final List<Integer> ids = new ArrayList<Integer>(catalog.groups.keySet());
        ids.sort((a, b) -> path(a, catalog).compareToIgnoreCase(path(b, catalog)));
        final DefaultTableModel model = new DefaultTableModel(new Object[]{yabs.tr("col.group"), yabs.tr("col.discount")}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 1;
            }
        };
        for (Integer id : ids) {
            BigDecimal d = l.groups.get(id);
            model.addRow(new Object[]{path(id, catalog), d == null ? "" : PriceListDocument.number(d)});
        }
        final JTable table = table(model);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        JScrollPane sp = new JScrollPane(table);
        sp.setPreferredSize(new Dimension(ModernTheme.px(480), ModernTheme.px(240)));
        Card card = new Card(yabs.tr("discounts.card"));
        card.addFull(Applets.plainHint(yabs.tr("discounts.info")));
        card.row(Card.field(yabs.tr("field.general"), general));
        card.addFull(sp, 1);
        return show(parent, yabs.tr("discounts.title"), card, yabs.tr("save"), yabs, () -> {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            BigDecimal g = PriceListService.decimal(general.getText());
            if (!general.getText().trim().isEmpty() && !isPercent(g)) {
                return yabs.tr("problem.percent");
            }
            Map<Integer, BigDecimal> groups = new java.util.HashMap<Integer, BigDecimal>();
            for (int i = 0; i < ids.size(); i++) {
                String s = String.valueOf(model.getValueAt(i, 1)).trim();
                BigDecimal d = PriceListService.decimal(s);
                if (!s.isEmpty() && !isPercent(d)) {
                    return yabs.tr("problem.percent");
                }
                if (d != null) {
                    groups.put(ids.get(i), d);
                }
            }
            l.discount = g;
            l.groups = groups;
            PriceListStore.save(PriceListStore.connection(), l);
            return null;
        });
    }

    private static String path(int group, Catalog c) {
        String s = "";
        Integer g = group;
        for (int depth = 0; g != null && g > 0 && depth < 50; depth++) {
            s = c.groups.getOrDefault(g, "") + (s.isEmpty() ? "" : " / " + s);
            Integer up = c.parents.get(g);
            g = g.equals(up) ? null : up;
        }
        return s;
    }

    static JTable table(javax.swing.table.TableModel model) {
        JTable t = new JTable(model);
        ModernTheme.style(t);
        return t;
    }

    // ------------------------------------------------------------- change selected prices
    enum Bulk {
        DISCOUNT, CHANGE, FIX, REMOVE
    }

    static final class BulkChange {

        Bulk what;
        BigDecimal percent;
    }

    static BulkChange bulk(Component parent, ExtensionContext yabs, int count) {
        JComboBox<String> what = ModernTheme.roomyCombo(new JComboBox<String>());
        for (Bulk b : Bulk.values()) {
            what.addItem(yabs.tr("bulk." + b.name()));
        }
        what.setPrototypeDisplayValue("MMMMMMMMMMMMMMMMMMMMMMMMMMMMMMMM");
        what.setPreferredSize(new Dimension(ModernTheme.px(360), what.getPreferredSize().height));
        JTextField percent = ModernTheme.roomy(new JTextField("", 12));
        what.addActionListener(e -> percent.setEnabled(what.getSelectedIndex() < 2));
        Card card = new Card(yabs.tr("bulk.card", String.valueOf(count)));
        card.setPreferredSize(new Dimension(ModernTheme.px(440), ModernTheme.px(160)));
        card.row(Card.field(yabs.tr("bulk.what"), what));
        card.row(Card.field(yabs.tr("bulk.percent"), percent));
        final BulkChange r = new BulkChange();
        return show(parent, yabs.tr("bulk.title"), card, yabs.tr("bulk.ok"), yabs, () -> {
            r.what = Bulk.values()[what.getSelectedIndex()];
            r.percent = PriceListService.decimal(percent.getText());
            return what.getSelectedIndex() < 2 && !isPercent(r.percent) ? yabs.tr("problem.percent") : null;
        }) ? r : null;
    }

    // ------------------------------------------------------------- customers
    private static final class Hit {

        final int id;
        final String text;

        Hit(int id, String text) {
            this.id = id;
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * Several customers at once
     */
    static List<Integer> customers(Component parent, ExtensionContext yabs, List<Integer> without) {
        final List<Hit> all = new ArrayList<Hit>();
        String t = Context.getContact().getDbIdentity() + ".";
        for (Object[] r : new DatabaseSearch(Context.getContact()).getValuesFor(t + "ids," + t + "cname," + t + "prename," + t + "company," + t + "cnumber," + t + "city")) {
            int id = Integer.parseInt(String.valueOf(r[0]));
            if (!without.contains(id)) {
                String person = (str(r[2]) + " " + str(r[1])).trim();
                String company = str(r[3]);
                String s = company.isEmpty() || company.equalsIgnoreCase(person) ? person : company + (person.isEmpty() ? "" : " (" + person + ")");
                for (Object o : new Object[]{r[4], r[5]}) {
                    s += str(o).isEmpty() ? "" : "  \u00b7  " + str(o);
                }
                all.add(new Hit(id, s));
            }
        }
        all.sort((a, b) -> a.text.compareToIgnoreCase(b.text));
        final java.util.Set<Integer> selected = new java.util.LinkedHashSet<Integer>();
        final DefaultTableModel model = new DefaultTableModel(new Object[]{"", yabs.tr("col.customer")}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public Class<?> getColumnClass(int c) {
                return c == 0 ? Boolean.class : Hit.class;
            }

            @Override
            public boolean isCellEditable(int row, int c) {
                return c == 0;
            }

            @Override
            public void setValueAt(Object v, int row, int c) {
                super.setValueAt(v, row, c);
                int id = ((Hit) getValueAt(row, 1)).id;
                if (Boolean.TRUE.equals(v)) {
                    selected.add(id);
                } else {
                    selected.remove(id);
                }
            }
        };
        JTextField search = ModernTheme.roomy(new JTextField(30));
        Runnable fill = () -> {
            String[] needle = search.getText().toLowerCase(Locale.ROOT).trim().split("\\s+");
            model.setRowCount(0);
            for (Hit h : all) {
                if (matches(h.text, needle)) {
                    model.addRow(new Object[]{selected.contains(h.id), h});
                }
            }
        };
        onType(search, fill);
        fill.run();
        JTable table = table(model);
        table.setDefaultRenderer(Hit.class, new javax.swing.table.DefaultTableCellRenderer());
        table.getColumnModel().getColumn(0).setMaxWidth(ModernTheme.px(40));
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                if (row >= 0 && table.columnAtPoint(e.getPoint()) == 1) {
                    model.setValueAt(!Boolean.TRUE.equals(model.getValueAt(row, 0)), row, 0);
                }
            }
        });
        JScrollPane sp = new JScrollPane(table);
        sp.setPreferredSize(new Dimension(ModernTheme.px(520), ModernTheme.px(320)));
        Card card = new Card(yabs.tr("customers.card"));
        card.row(Card.field(yabs.tr("search"), search));
        card.addFull(sp, 1);
        return show(parent, yabs.tr("customers.title"), card, yabs.tr("customers.ok"), yabs,
                () -> selected.isEmpty() ? yabs.tr("problem.customer") : null) ? new ArrayList<Integer>(selected) : new ArrayList<Integer>();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    static boolean matches(String text, String[] words) {
        String t = text.toLowerCase(Locale.ROOT);
        return Arrays.stream(words).allMatch(t::contains);
    }

    static void onType(JTextField f, Runnable r) {
        f.getDocument().addDocumentListener(new DocumentListener() {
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
        });
    }

    /**
     * Which list of the customer counts first
     */
    static boolean order(Component parent, ExtensionContext yabs, Contact contact, Supplier<List<PriceList>> lists) {
        final DefaultListModel<PriceList> model = new DefaultListModel<PriceList>();
        for (PriceList l : lists.get()) {
            model.addElement(l);
        }
        final JList<PriceList> list = new JList<PriceList>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setSelectedIndex(0);
        list.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
                PriceList p = (PriceList) v;
                return super.getListCellRendererComponent(l, (i + 1) + ".  " + p.name + "  \u00b7  " + PriceListDocument.validity(p, yabs::tr), i, s, f);
            }
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        buttons.setOpaque(false);
        for (int by : new int[]{-1, 1}) {
            JButton b = new JButton(yabs.tr(by < 0 ? "order.up" : "order.down"));
            b.addActionListener(e -> {
                int i = list.getSelectedIndex();
                if (i >= 0 && i + by >= 0 && i + by < model.size()) {
                    PriceList p = model.remove(i);
                    model.add(i + by, p);
                    list.setSelectedIndex(i + by);
                }
            });
            buttons.add(b);
        }
        JScrollPane sp = new JScrollPane(list);
        sp.setPreferredSize(new Dimension(ModernTheme.px(460), ModernTheme.px(160)));
        Card card = new Card(PriceListService.name(contact));
        card.addFull(Applets.plainHint(yabs.tr("order.info")));
        card.addFull(sp, 1);
        card.addFull(buttons);
        return show(parent, yabs.tr("order.title"), card, yabs.tr("save"), yabs, () -> {
            List<Integer> ids = new ArrayList<Integer>();
            for (int i = 0; i < model.size(); i++) {
                ids.add(model.get(i).id);
            }
            PriceListStore.order(PriceListStore.connection(), contact.__getIDS(), ids);
            return null;
        });
    }

    static boolean ask(Component parent, ExtensionContext yabs, String title, String text) {
        Object[] options = {title, yabs.tr("cancel")};
        return JOptionPane.showOptionDialog(parent, text, title, JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[1]) == 0;
    }
}
