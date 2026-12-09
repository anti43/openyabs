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
package org.openyabs.kurzfristig.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.table.DefaultTableModel;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.export.BankDays;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.DocumentType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.rates.RateEntry;
import org.openyabs.kurzfristig.rates.RateKeys;
import org.openyabs.kurzfristig.service.SettingsStore;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * The main view in the style of the YaBS overviews: a header with the state
 * of the current payroll month and the assistants, below the tabs for
 * employees, working times, payroll runs, payroll records and statutory
 * values.
 */
public final class Workbench {

    private static final int EMPLOYEES = 0;
    private static final int WORK_LOGS = 1;
    private static final int RUNS = 2;
    private static final int DOCUMENTS = 3;
    private static final int RATES = 4;

    private Workbench() {
    }

    static JSpinner yearSpinner(int y) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(y, 2020, 2100, 1));
        s.setEditor(new JSpinner.NumberEditor(s, "#"));
        return s;
    }

    static JSpinner monthSpinner(int m) {
        return new JSpinner(new SpinnerNumberModel(m, 1, 12, 1));
    }

    public static JComponent create(ExtensionContext ctx, ShortTermService svc) {
        JTabbedPane tabs = new JTabbedPane();
        Runnable[] refresh = new Runnable[5];
        Runnable[] hire = new Runnable[1];
        Overview overview = new Overview(svc);
        tabs.addTab("Beschäftigte", employees(ctx, svc, refresh, hire, overview::refresh));
        tabs.addTab("Arbeitszeiten", workLogs(svc, refresh));
        tabs.addTab("Abrechnungen", runs(ctx, svc, refresh, overview::refresh));
        tabs.addTab("Entgeltunterlagen", documents(ctx, svc, refresh));
        tabs.addTab("Rechengrößen", rates(svc, refresh));
        Runnable again = () -> {
            Runnable r = refresh[tabs.getSelectedIndex()];
            if (r != null) {
                r.run();
            }
            overview.refresh();
        };
        tabs.addChangeListener(e -> {
            Runnable r = refresh[tabs.getSelectedIndex()];
            if (r != null) {
                r.run();
            }
        });

        hire[0] = () -> {
            if (OnboardingWizard.open(tabs, ctx, svc, null)) {
                tabs.setSelectedIndex(EMPLOYEES);
            }
            again.run();
        };
        PrimaryButton pay = new PrimaryButton("Monat abrechnen …", null);
        pay.setToolTipText("Arbeitszeiten erfassen, prüfen, abrechnen und festschreiben");
        pay.addActionListener(e -> {
            PayrollWizard.open(tabs, ctx, svc, null, PayrollWizard.defaultYear(), PayrollWizard.defaultMonth());
            again.run();
        });
        JButton hireButton = new JButton("Aushilfe einstellen …");
        hireButton.setToolTipText("Person, Status, Vertrag, Prüfung, Meldungen und Unterlagen");
        hireButton.addActionListener(e -> hire[0].run());
        JButton close = new JButton("Monatsabschluss …");
        close.setToolTipText("SV-Meldeportal, Mein ELSTER, DATEV-Export und SEPA-Überweisung");
        close.addActionListener(e -> {
            MonthEndWizard.open(tabs, ctx, svc, PayrollWizard.defaultYear(), PayrollWizard.defaultMonth());
            again.run();
        });
        JButton yearEnd = new JButton("Jahresabschluss …");
        yearEnd.setToolTipText("UV-Jahresmeldung, Lohnnachweis, Lohnsteuerbescheinigungen, Lohnkonten");
        yearEnd.addActionListener(e -> {
            YearEndWizard.open(tabs, ctx, svc, YearEndWizard.defaultYear());
            again.run();
        });
        JButton settings = new JButton("Einstellungen");
        settings.setToolTipText("Arbeitgeber, Kirchensteuer, Berufsgenossenschaft, Auszahlungskonto, Konten");
        settings.addActionListener(e -> ctx.openTab("Kurzfristige Beschäftigung: Einstellungen", SettingsPage.create(ctx, () -> svc)));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        actions.setOpaque(false);
        actions.add(settings);
        actions.add(yearEnd);
        actions.add(close);
        actions.add(hireButton);
        actions.add(pay);

        JPanel top = new JPanel(new BorderLayout(ModernTheme.px(12), 0));
        top.setOpaque(false);
        top.add(overview.title(), BorderLayout.WEST);
        top.add(actions, BorderLayout.EAST);

        JPanel head = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        head.setOpaque(false);
        head.add(top, BorderLayout.NORTH);
        head.add(overview.tiles(), BorderLayout.CENTER);
        head.add(overview.banner(), BorderLayout.SOUTH);

        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(12, 14));
        root.add(head, BorderLayout.NORTH);
        root.add(tabs, BorderLayout.CENTER);
        again.run();
        return root;
    }

    /**
     * The header: title, state of the payroll month in tiles, a banner if
     * something is missing
     */
    private static final class Overview {

        private final ShortTermService svc;
        private final JLabel subtitle = new JLabel(" ");
        private final Tile people = new Tile("Beschäftigte");
        private final Tile month = new Tile("Abrechnungen");
        private final Tile payout = new Tile("Auszahlung");
        private final Tile deadline = new Tile("Nächste Frist");
        private final JLabel banner = new JLabel();
        private final JPanel bannerBox = new JPanel(new BorderLayout());

        Overview(ShortTermService svc) {
            this.svc = svc;
        }

        JComponent title() {
            JLabel t = new JLabel("Kurzfristige Beschäftigung");
            t.setFont(ModernTheme.font(9, Font.BOLD));
            subtitle.setForeground(ModernTheme.muted());
            JPanel p = new JPanel();
            p.setOpaque(false);
            p.setLayout(new BoxLayout(p, BoxLayout.PAGE_AXIS));
            p.add(t);
            p.add(subtitle);
            return p;
        }

        JComponent tiles() {
            JPanel p = new JPanel(new GridLayout(1, 0, ModernTheme.px(10), 0));
            p.setOpaque(false);
            p.add(people);
            p.add(month);
            p.add(payout);
            p.add(deadline);
            return p;
        }

        JComponent banner() {
            banner.setForeground(new Color(120, 53, 15));
            bannerBox.setBackground(new Color(255, 247, 237));
            bannerBox.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(253, 186, 116)),
                    ModernTheme.padding(7, 12)));
            bannerBox.add(banner);
            bannerBox.setVisible(false);
            return bannerBox;
        }

        void refresh() {
            int y = PayrollWizard.defaultYear();
            int m = PayrollWizard.defaultMonth();
            String period = String.format("%02d/%d", m, y);
            EmployerSettings s = svc.settings();
            subtitle.setText((s.employerName == null || s.employerName.isBlank() ? "Arbeitgeber nicht eingetragen" : s.employerName)
                    + "  ·  Abrechnungsmonat " + period);
            List<String> todo = new ArrayList<>();
            try {
                List<Employee> all = svc.repo().listEmployees(false);
                long active = all.stream().filter(e -> e.active).count();
                List<Contract> contracts = svc.repo().listContractsInMonth(y, m);
                people.set(String.valueOf(active), contracts.size() + " mit Vertrag im " + period, null);

                List<PayrollRun> runs = svc.repo().listRuns(y, m);
                long locked = runs.stream().filter(PayrollRun::isLocked).count();
                long open = contracts.size() - locked;
                if (contracts.isEmpty()) {
                    month.set("–", "keine Verträge im " + period, null);
                } else if (open <= 0) {
                    month.set(locked + " / " + contracts.size(), "alle festgeschrieben", Tables.GREEN);
                } else {
                    month.set(locked + " / " + contracts.size(), open + " offen – „Monat abrechnen“", Tables.AMBER);
                }
                month.caption("Abrechnungen " + period);

                BigDecimal net = BigDecimal.ZERO;
                BigDecimal cost = BigDecimal.ZERO;
                for (PayrollRun r : runs) {
                    if (r.isLocked()) {
                        net = net.add(r.netPayout);
                        cost = cost.add(r.totalEmployerCost);
                    }
                }
                payout.caption("Auszahlung " + period);
                payout.set(Money.de(net) + " €", "Arbeitgeberkosten " + Money.de(cost) + " €", null);

                LocalDate today = LocalDate.now();
                TreeMap<LocalDate, String> dates = new TreeMap<>();
                LocalDate prev = today.minusMonths(1);
                LocalDate tax = today.withDayOfMonth(10);
                dates.put(tax.isBefore(today) ? tax.plusMonths(1) : tax, "Lohnsteuer-Anmeldung "
                        + String.format("%02d/%d", (tax.isBefore(today) ? today : prev).getMonthValue(), (tax.isBefore(today) ? today : prev).getYear()));
                LocalDate contribution = BankDays.nthLastBankDay(today.getYear(), today.getMonthValue(), 5);
                if (!contribution.isBefore(today)) {
                    dates.put(contribution, "Beitragsnachweis " + String.format("%02d/%d", today.getMonthValue(), today.getYear()));
                }
                LocalDate uv = LocalDate.of(today.getYear(), 2, 16);
                if (!uv.isBefore(today)) {
                    dates.put(uv, "UV-Jahresmeldung und Lohnnachweis " + (today.getYear() - 1));
                }
                var next = dates.firstEntry();
                long days = java.time.temporal.ChronoUnit.DAYS.between(today, next.getKey());
                deadline.set(Ui.DATE.format(next.getKey()), next.getValue() + (days <= 3 ? "  ·  in " + days + " Tag" + (days == 1 ? "" : "en") : ""),
                        days <= 3 ? Tables.AMBER : null);

                if (!SettingsStore.isConfigured() || s.betriebsnummer == null || s.betriebsnummer.isBlank()) {
                    todo.add("Arbeitgeberdaten und Betriebsnummer fehlen – bitte unter „Einstellungen“ eintragen.");
                }
            } catch (Exception ex) {
                todo.add("Daten konnten nicht geladen werden: " + ex.getMessage());
            }
            banner.setText("<html>" + String.join("<br>", todo.stream().map(Ui::escape).toList()) + "</html>");
            bannerBox.setVisible(!todo.isEmpty());
        }
    }

    /**
     * A key figure: caption, value, a line below
     */
    private static final class Tile extends Card {

        private static final long serialVersionUID = 1L;
        private final JLabel caption = new JLabel();
        private final JLabel value = new JLabel(" ");
        private final JLabel sub = new JLabel(" ");

        Tile(String caption) {
            super(null);
            this.caption.setText(caption);
            this.caption.setFont(ModernTheme.font(-1, Font.BOLD));
            this.caption.setForeground(ModernTheme.muted());
            value.setFont(ModernTheme.font(8, Font.BOLD));
            sub.setFont(ModernTheme.font(-1, Font.PLAIN));
            sub.setForeground(ModernTheme.muted());
            JPanel p = new JPanel();
            p.setOpaque(false);
            p.setLayout(new BoxLayout(p, BoxLayout.PAGE_AXIS));
            p.add(this.caption);
            p.add(value);
            p.add(sub);
            addFull(p);
        }

        void caption(String c) {
            caption.setText(c);
        }

        void set(String v, String line, Color color) {
            value.setText(v);
            value.setForeground(color == null ? ModernTheme.foreground() : color);
            sub.setText(line);
            sub.setForeground(color == null ? ModernTheme.muted() : color);
        }
    }

    // ---------------------------------------------------------------- employees
    private static JComponent employees(ExtensionContext ctx, ShortTermService svc, Runnable[] refresh, Runnable[] hire, Runnable onChanged) {
        DefaultTableModel m = Tables.model("Name", "Pers.-Nr.", "Geburtsdatum", "Status", "Versicherungsnummer", "Krankenkasse", "Zustand");
        JTable t = Tables.table(m);
        Tables.widths(t, 200, 80, 100, 140, 150, 200, 90);
        Tables.state(t, 6);
        List<Employee> list = new ArrayList<>();
        refresh[EMPLOYEES] = () -> {
            m.setRowCount(0);
            list.clear();
            try {
                list.addAll(svc.repo().listEmployees(false));
            } catch (Exception e) {
                Ui.error(t, e);
            }
            for (Employee e : list) {
                m.addRow(new Object[]{e.fullName(), e.personnelNumber, Ui.date(e.birthDate), e.statusGroup.label(), e.svNumber,
                    e.healthInsurer, e.active ? "aktiv" : "inaktiv"});
            }
        };
        JButton edit = new JButton("Stammdaten …");
        JButton contracts = new JButton("Verträge …");
        JButton newContract = new JButton("Neuer Vertrag …");
        JButton questionnaire = new JButton("Personalfragebogen");
        JButton account = new JButton("Lohnkonto …");
        questionnaire.setToolTipText("Personalfragebogen als PDF (zum Ausfüllen und Unterschreiben)");
        account.setToolTipText("Lohnkonto eines Jahres als PDF");
        account.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp == null) {
                return;
            }
            String y = JOptionPane.showInputDialog(t, "Lohnkonto für das Jahr:", String.valueOf(YearEndWizard.defaultYear()));
            if (y == null) {
                return;
            }
            try {
                ctx.openFile(svc.payrollAccount(emp.id, Integer.parseInt(y.trim()), true));
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
        });
        Runnable editSelected = () -> {
            Employee emp = selected(t, list);
            if (emp != null && editEmployee(t, svc, emp)) {
                refresh[EMPLOYEES].run();
                onChanged.run();
            }
        };
        edit.addActionListener(e -> editSelected.run());
        Tables.onDoubleClick(t, editSelected);
        contracts.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp != null) {
                contracts(t, svc, emp);
                onChanged.run();
            }
        });
        newContract.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp != null) {
                OnboardingWizard.open(t, ctx, svc, emp);
                refresh[EMPLOYEES].run();
                onChanged.run();
            }
        });
        questionnaire.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp != null) {
                try {
                    ctx.openFile(svc.questionnaire(emp.id, null, true));
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
        });
        Tables.needsSelection(t, edit, contracts, newContract, questionnaire, account);
        JButton start = new JButton("Aushilfe einstellen …");
        start.addActionListener(e -> hire[0].run());
        JComponent card = Tables.card(t, "Noch keine Beschäftigten",
                "Der Assistent „Aushilfe einstellen“ erfasst Stammdaten und Status, prüft die Zeitgrenzen und erzeugt Personalfragebogen und Meldehilfen.", start);
        return Tables.page(new JComponent[]{hint("Doppelklick öffnet die Stammdaten.")},
                new JComponent[]{questionnaire, account, contracts, newContract, edit}, card, null);
    }

    private static JLabel hint(String text) {
        JLabel l = new JLabel(text);
        l.setFont(ModernTheme.font(-1, Font.PLAIN));
        return l;
    }

    private static <T> T selected(JTable t, List<T> list) {
        int r = t.getSelectedRow();
        if (r < 0) {
            Ui.info(t, "Bitte zuerst eine Zeile wählen.");
            return null;
        }
        return list.get(t.convertRowIndexToModel(r));
    }

    static boolean editEmployee(Component parent, ShortTermService svc, Employee emp) {
        EmployeeForm f = new EmployeeForm();
        f.load(emp);
        JTabbedPane p = new JTabbedPane();
        p.addTab("Person", Ui.scroll(f.masterData()));
        p.addTab("Status & Steuer", Ui.scroll(f.statusData()));
        p.setPreferredSize(new java.awt.Dimension(ModernTheme.px(720), ModernTheme.px(560)));
        while (JOptionPane.showConfirmDialog(parent, p, "Stammdaten " + emp.fullName(), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                f.save(emp);
                svc.repo().saveEmployee(emp);
                return true;
            } catch (Exception ex) {
                Ui.error(parent, ex);
            }
        }
        return false;
    }

    static void contracts(Component parent, ShortTermService svc, Employee emp) {
        DefaultTableModel m = Tables.model("Nr.", "Art", "Beginn", "Ende", "Stundenlohn", "Besteuerung", "Zustand");
        JTable t = Tables.table(m);
        Tables.right(t, 4);
        Tables.state(t, 6);
        List<Contract> list = new ArrayList<>();
        Runnable load = () -> {
            m.setRowCount(0);
            list.clear();
            try {
                list.addAll(svc.repo().listContracts(emp.id));
            } catch (Exception e) {
                Ui.error(t, e);
            }
            for (Contract c : list) {
                m.addRow(new Object[]{c.contractNumber, c.contractType.label(), Ui.date(c.startDate), c.endDate == null ? "offen" : Ui.date(c.endDate),
                    Money.de(c.agreedHourlyWage) + " €", c.taxMode.label(), contractState(c)});
            }
        };
        load.run();
        JButton edit = new JButton("Ändern …");
        Runnable editSelected = () -> {
            Contract c = selected(t, list);
            if (c == null) {
                return;
            }
            ContractForm f = new ContractForm();
            f.load(c);
            JComponent form = Ui.scroll(f.form());
            form.setPreferredSize(new java.awt.Dimension(ModernTheme.px(700), ModernTheme.px(540)));
            while (JOptionPane.showConfirmDialog(t, form, "Vertrag " + c.contractNumber, JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                try {
                    f.save(c);
                    svc.repo().saveContract(c);
                    break;
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
            load.run();
        };
        edit.addActionListener(e -> editSelected.run());
        Tables.onDoubleClick(t, editSelected);
        Tables.needsSelection(t, edit);
        JPanel p = Tables.page(new JComponent[]{hint("Doppelklick öffnet den Vertrag.")}, new JComponent[]{edit},
                Tables.card(t, "Keine Verträge", "Neue Verträge legt der Assistent „Neuer Vertrag“ an.", null), null);
        p.setPreferredSize(new java.awt.Dimension(ModernTheme.px(820), ModernTheme.px(340)));
        JOptionPane.showMessageDialog(parent, p, "Verträge " + emp.fullName(), JOptionPane.PLAIN_MESSAGE);
    }

    private static String contractState(Contract c) {
        LocalDate today = LocalDate.now();
        if (c.endDate != null && c.endDate.isBefore(today)) {
            return "beendet";
        }
        if (c.startDate != null && c.startDate.isAfter(today)) {
            return "ab " + Ui.date(c.startDate);
        }
        return "aktiv";
    }

    // ---------------------------------------------------------------- work logs
    private static JComponent workLogs(ShortTermService svc, Runnable[] refresh) {
        JSpinner year = yearSpinner(PayrollWizard.defaultYear());
        JSpinner month = monthSpinner(PayrollWizard.defaultMonth());
        JComboBox<PayrollWizard.Choice> contract = new JComboBox<>();
        contract.setRenderer(new javax.swing.DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> l, Object v, int i, boolean s, boolean f) {
                return super.getListCellRendererComponent(l, v instanceof PayrollWizard.Choice ch
                        ? ch.employee().fullName() + "  ·  " + ch.contract().contractNumber : v, i, s, f);
            }
        });
        WorkLogPanel panel = new WorkLogPanel(svc);
        Runnable loadContracts = () -> {
            Object old = contract.getSelectedItem();
            contract.removeAllItems();
            try {
                for (Contract c : svc.repo().listContractsInMonth((int) year.getValue(), (int) month.getValue())) {
                    contract.addItem(new PayrollWizard.Choice(c, svc.repo().findEmployee(c.employeeId)));
                }
            } catch (Exception e) {
                Ui.error(contract, e);
            }
            if (old != null) {
                for (int i = 0; i < contract.getItemCount(); i++) {
                    if (contract.getItemAt(i).contract().id == ((PayrollWizard.Choice) old).contract().id) {
                        contract.setSelectedIndex(i);
                    }
                }
            }
        };
        Runnable show = () -> {
            PayrollWizard.Choice ch = (PayrollWizard.Choice) contract.getSelectedItem();
            panel.show(ch == null ? null : ch.contract(), (int) year.getValue(), (int) month.getValue());
        };
        year.addChangeListener(e -> loadContracts.run());
        month.addChangeListener(e -> loadContracts.run());
        contract.addActionListener(e -> show.run());
        Ui.styled(contract);
        contract.setPreferredSize(new java.awt.Dimension(ModernTheme.px(280), contract.getPreferredSize().height));
        refresh[WORK_LOGS] = () -> {
            loadContracts.run();
            show.run();
        };
        panel.filters(new JLabel("Monat"), month, new JLabel("Jahr"), year, new JLabel("Vertrag"), contract);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(10), 0, 0, 0));
        p.add(panel);
        return p;
    }

    // ---------------------------------------------------------------- runs
    private static JComponent runs(ExtensionContext ctx, ShortTermService svc, Runnable[] refresh, Runnable onChanged) {
        JSpinner year = yearSpinner(PayrollWizard.defaultYear());
        JSpinner month = monthSpinner(PayrollWizard.defaultMonth());
        DefaultTableModel m = Tables.model("Beschäftigte(r)", "Zeitraum", "Tage", "Brutto", "Besteuerung", "Steuern", "Umlagen", "Auszahlung", "AG-Kosten", "Zustand");
        JTable t = Tables.table(m);
        Tables.right(t, 2, 3, 5, 6, 7, 8);
        Tables.state(t, 9);
        Tables.widths(t, 180, 80, 50, 90, 170, 90, 80, 90, 90, 150);
        List<PayrollRun> list = new ArrayList<>();
        JLabel sum = new JLabel(" ");
        sum.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(8), ModernTheme.px(2), 0, 0));
        refresh[RUNS] = () -> {
            m.setRowCount(0);
            list.clear();
            BigDecimal gross = BigDecimal.ZERO;
            BigDecimal net = BigDecimal.ZERO;
            BigDecimal cost = BigDecimal.ZERO;
            try {
                list.addAll(svc.repo().listRuns((int) year.getValue(), (int) month.getValue()));
                for (PayrollRun r : list) {
                    Employee e = svc.repo().findEmployee(r.employeeId);
                    m.addRow(new Object[]{e == null ? "?" : e.fullName(), r.periodLabel(), r.totalDaysWorked, Money.de(r.grossWage), r.taxModeUsed.label(),
                        Money.de(r.totalTax()), Money.de(r.totalUmlagen()), Money.de(r.netPayout), Money.de(r.totalEmployerCost),
                        r.isLocked() ? "festgeschrieben" : "Entwurf"});
                    gross = gross.add(r.grossWage);
                    net = net.add(r.netPayout);
                    cost = cost.add(r.totalEmployerCost);
                }
            } catch (Exception e) {
                Ui.error(t, e);
            }
            sum.setText(list.isEmpty() ? " " : "<html><b>" + list.size() + " Abrechnungen · Brutto " + Money.de(gross) + " € · Auszahlung "
                    + Money.de(net) + " € · Arbeitgeberkosten " + Money.de(cost) + " €</b></html>");
        };
        year.addChangeListener(e -> refresh[RUNS].run());
        month.addChangeListener(e -> refresh[RUNS].run());
        JButton calc = new JButton("Abrechnen …");
        JButton slip = new JButton("Entgeltabrechnung");
        JButton sheet = new JButton("Arbeitszeitnachweis");
        JButton verify = new JButton("Prüfsumme prüfen");
        slip.setToolTipText("Entgeltabrechnung als PDF");
        sheet.setToolTipText("Arbeitszeitnachweis (Mindestlohn) als PDF");
        verify.setToolTipText("Prüft, ob die festgeschriebene Abrechnung und ihre Arbeitszeiten unverändert sind");
        calc.addActionListener(e -> {
            int r = t.getSelectedRow();
            PayrollWizard.open(t, ctx, svc, r < 0 ? null : list.get(t.convertRowIndexToModel(r)).contractId, (int) year.getValue(), (int) month.getValue());
            refresh[RUNS].run();
            onChanged.run();
        });
        Runnable openSlip = () -> {
            PayrollRun r = selected(t, list);
            if (r != null) {
                try {
                    ctx.openFile(svc.payslip(r.id, true));
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
        };
        slip.addActionListener(e -> openSlip.run());
        Tables.onDoubleClick(t, openSlip);
        sheet.addActionListener(e -> {
            PayrollRun r = selected(t, list);
            if (r != null) {
                try {
                    ctx.openFile(svc.timesheet(r.id, true));
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
        });
        verify.addActionListener(e -> {
            PayrollRun r = selected(t, list);
            if (r == null) {
                return;
            }
            if (!r.isLocked()) {
                Ui.info(t, "Die Abrechnung ist noch nicht festgeschrieben.");
                return;
            }
            try {
                Ui.info(t, svc.repo().verifyRun(r.id) ? "Die Abrechnung ist unverändert (SHA-256 " + r.contentHash.substring(0, 16) + " …)."
                        : "ACHTUNG: Die Abrechnung oder ihre Arbeitszeiten wurden nach der Festschreibung verändert!");
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
        });
        Tables.needsSelection(t, slip, sheet, verify);
        JComponent card = Tables.card(t, "Keine Abrechnungen in diesem Monat",
                "„Abrechnen“ öffnet den Assistenten: Arbeitszeiten prüfen, Steuern und Umlagen berechnen, festschreiben.", null);
        return Tables.page(new JComponent[]{new JLabel("Monat"), month, new JLabel("Jahr"), year},
                new JComponent[]{verify, sheet, slip, calc}, card, sum);
    }

    // ---------------------------------------------------------------- documents
    private static JComponent documents(ExtensionContext ctx, ShortTermService svc, Runnable[] refresh) {
        JComboBox<Employee> emp = new JComboBox<>();
        emp.setRenderer(new javax.swing.DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> l, Object v, int i, boolean s, boolean f) {
                return super.getListCellRendererComponent(l, v instanceof Employee e ? e.fullName() : v, i, s, f);
            }
        });
        Ui.styled(emp);
        emp.setPreferredSize(new java.awt.Dimension(ModernTheme.px(240), emp.getPreferredSize().height));
        DefaultTableModel m = Tables.model("Art", "Titel", "Datei", "Archiviert", "Aufbewahren bis", "SHA-256");
        JTable t = Tables.table(m);
        Tables.widths(t, 150, 220, 220, 90, 110, 150);
        JLabel missing = new JLabel(" ");
        missing.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(8), ModernTheme.px(2), 0, 0));
        List<ArchivedDocument> list = new ArrayList<>();
        Runnable load = () -> {
            m.setRowCount(0);
            list.clear();
            Employee e = (Employee) emp.getSelectedItem();
            if (e == null) {
                missing.setText(" ");
                return;
            }
            try {
                list.addAll(svc.repo().listDocuments(e.id));
                for (ArchivedDocument d : list) {
                    m.addRow(new Object[]{d.documentType.label(), d.title, d.fileName, Ui.DATE.format(d.archivedAt.toLocalDate()),
                        Ui.date(d.retainUntil), d.sha256.substring(0, Math.min(16, d.sha256.length())) + " …"});
                }
                List<DocumentType> miss = svc.archive().missingTypes(e.id, !svc.repo().listRunsOfEmployee(e.id).isEmpty());
                missing.setText(miss.isEmpty() ? "<html><b style='color:#15803d'>✓ Entgeltunterlagen vollständig.</b></html>"
                        : "<html><b style='color:#b45309'>Es fehlen: " + Ui.escape(String.join(", ", miss.stream().map(DocumentType::label).toList()))
                        + "</b> &nbsp;– mit „Unterlage archivieren“ ergänzen.</html>");
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
        };
        refresh[DOCUMENTS] = () -> {
            Employee old = (Employee) emp.getSelectedItem();
            emp.removeAllItems();
            try {
                for (Employee e : svc.repo().listEmployees(false)) {
                    emp.addItem(e);
                    if (old != null && old.id == e.id) {
                        emp.setSelectedItem(e);
                    }
                }
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
            load.run();
        };
        emp.addActionListener(e -> load.run());
        JButton open = new JButton("Öffnen");
        JButton upload = new JButton("Unterlage archivieren …");
        JButton verify = new JButton("Alle prüfen");
        upload.setToolTipText("Statusnachweis, Meldebestätigung, unterschriebenen Vertrag … schreibgeschützt mit Prüfsumme ablegen");
        verify.setToolTipText("Vergleicht alle Dateien mit den gespeicherten SHA-256-Prüfsummen");
        Runnable openSelected = () -> {
            ArchivedDocument d = selected(t, list);
            if (d != null) {
                ctx.openFile(svc.archive().file(d));
            }
        };
        open.addActionListener(e -> openSelected.run());
        Tables.onDoubleClick(t, openSelected);
        Tables.needsSelection(t, open);
        upload.addActionListener(e -> {
            Employee em = (Employee) emp.getSelectedItem();
            if (em == null) {
                return;
            }
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(t) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            JComboBox<DocumentType> type = new JComboBox<>(DocumentType.values());
            JTextField title = Ui.field(fc.getSelectedFile().getName(), 30);
            if (JOptionPane.showConfirmDialog(t, new Ui.Form().row("Art", type).row("Titel", title), "Unterlage archivieren",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            try {
                svc.archive().archive(em.id, null, null, (DocumentType) type.getSelectedItem(), title.getText().trim(), fc.getSelectedFile());
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
            load.run();
        });
        verify.addActionListener(e -> {
            Employee em = (Employee) emp.getSelectedItem();
            if (em == null) {
                return;
            }
            try {
                List<String> bad = svc.archive().verifyAll(em.id);
                Ui.info(t, bad.isEmpty() ? "Alle " + list.size() + " Unterlagen sind unverändert." : "Abweichungen:\n" + String.join("\n", bad));
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
        });
        JComponent card = Tables.card(t, "Keine Unterlagen archiviert",
                "Personalfragebogen, Entgeltabrechnungen und Arbeitszeitnachweise werden automatisch archiviert. Nachweise (z. B. Immatrikulation) mit „Unterlage archivieren“ ablegen.", null);
        return Tables.page(new JComponent[]{new JLabel("Beschäftigte(r)"), emp}, new JComponent[]{verify, open, upload}, card, missing);
    }

    // ---------------------------------------------------------------- rates
    private static JComponent rates(ShortTermService svc, Runnable[] refresh) {
        DefaultTableModel m = Tables.model("Rechengröße", "Gültig ab", "Wert", "Einheit", "Beschreibung");
        JTable t = Tables.table(m);
        Tables.right(t, 2);
        Tables.widths(t, 220, 90, 90, 70, 420);
        refresh[RATES] = () -> {
            m.setRowCount(0);
            try {
                for (RateEntry r : svc.repo().listRates()) {
                    m.addRow(new Object[]{r.key(), Ui.date(r.validFrom()), r.value().toPlainString().replace('.', ','), r.unit(), r.description()});
                }
            } catch (Exception e) {
                Ui.error(t, e);
            }
        };
        JButton add = new JButton("Neuer Wert ab Stichtag …");
        add.addActionListener(e -> {
            JComboBox<String> key = new JComboBox<>(RateKeys.ALL.toArray(new String[0]));
            JTextField from = Ui.field("01.01." + (LocalDate.now().getYear() + 1), 10);
            JTextField value = Ui.field("", 10);
            JComboBox<String> unit = new JComboBox<>(new String[]{"EUR", "RATE", "DAYS", "MONTHS", "COUNT"});
            JTextField desc = Ui.field("", 30);
            Ui.Form f = new Ui.Form().row("Rechengröße", key).row("Gültig ab", from, "Wert (Sätze als Dezimalzahl, z. B. 0,0080)", value, "Einheit", unit)
                    .row("Beschreibung", desc)
                    .note("Bestehende Werte bleiben unverändert (Versionierung). Festgeschriebene Abrechnungen behalten ihre Werte.");
            f.setPreferredSize(new java.awt.Dimension(ModernTheme.px(640), f.getPreferredSize().height));
            while (JOptionPane.showConfirmDialog(t, f, "Rechengröße hinzufügen", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                try {
                    svc.repo().addRate(new RateEntry(0, (String) key.getSelectedItem(), Ui.parseDate(from.getText(), "Gültig ab"),
                            Ui.parseMoney(value.getText(), "Wert"), (String) unit.getSelectedItem(), "", desc.getText().trim()));
                    break;
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
            refresh[RATES].run();
        });
        JComponent card = Tables.card(t, "Keine Rechengrößen", "Die Werte für 2026 und 2027 werden beim Start angelegt.", null);
        return Tables.page(new JComponent[]{hint("Werte gelten ab ihrem Stichtag; Änderungen sind neue Zeilen.")}, new JComponent[]{add}, card, null);
    }
}
