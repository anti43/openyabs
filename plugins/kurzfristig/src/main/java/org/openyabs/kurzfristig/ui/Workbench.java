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
import java.awt.Component;
import java.awt.FlowLayout;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.table.DefaultTableModel;
import mpv5.plugin.api.ExtensionContext;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.DocumentType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.rates.RateEntry;
import org.openyabs.kurzfristig.rates.RateKeys;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * The main view: employees, time records, payroll runs, payroll records,
 * statutory values, month end; the assistants are started from here.
 */
public final class Workbench {

    private Workbench() {
    }

    /**
     * read-only table model
     */
    static DefaultTableModel model(String... columns) {
        return new DefaultTableModel(columns, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
    }

    static JSpinner yearSpinner(int y) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(y, 2020, 2100, 1));
        s.setEditor(new JSpinner.NumberEditor(s, "#"));
        return s;
    }

    public static JComponent create(ExtensionContext ctx, ShortTermService svc) {
        JTabbedPane tabs = new JTabbedPane();
        Runnable[] refresh = new Runnable[5];
        tabs.addTab("Beschäftigte", employees(ctx, svc, refresh));
        tabs.addTab("Arbeitszeiten", workLogs(svc, refresh));
        tabs.addTab("Abrechnungen", runs(ctx, svc, refresh));
        tabs.addTab("Entgeltunterlagen", documents(ctx, svc, refresh));
        tabs.addTab("Rechengrößen", rates(svc, refresh));
        tabs.addChangeListener(e -> {
            Runnable r = refresh[tabs.getSelectedIndex()];
            if (r != null) {
                r.run();
            }
        });

        JButton hire = new JButton("Aushilfe einstellen …");
        JButton pay = new JButton("Monat abrechnen …");
        JButton close = new JButton("Monatsabschluss …");
        JButton yearEnd = new JButton("Jahresabschluss …");
        yearEnd.addActionListener(e -> {
            YearEndWizard.open(tabs, ctx, svc, YearEndWizard.defaultYear());
            if (refresh[tabs.getSelectedIndex()] != null) {
                refresh[tabs.getSelectedIndex()].run();
            }
        });
        hire.addActionListener(e -> {
            if (OnboardingWizard.open(tabs, ctx, svc, null) && refresh[0] != null) {
                refresh[0].run();
            }
        });
        pay.addActionListener(e -> {
            PayrollWizard.open(tabs, ctx, svc, null, PayrollWizard.defaultYear(), PayrollWizard.defaultMonth());
            if (refresh[tabs.getSelectedIndex()] != null) {
                refresh[tabs.getSelectedIndex()].run();
            }
        });
        close.addActionListener(e -> {
            MonthEndWizard.open(tabs, ctx, svc, PayrollWizard.defaultYear(), PayrollWizard.defaultMonth());
            if (refresh[tabs.getSelectedIndex()] != null) {
                refresh[tabs.getSelectedIndex()].run();
            }
        });
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.add(new JLabel("Assistenten:"));
        bar.add(hire);
        bar.add(pay);
        bar.add(close);
        bar.add(yearEnd);
        JPanel root = new JPanel(new BorderLayout());
        root.add(bar, BorderLayout.NORTH);
        root.add(tabs, BorderLayout.CENTER);
        if (refresh[0] != null) {
            refresh[0].run();
        }
        return root;
    }

    private static JPanel withButtons(JComponent center, JComponent... buttons) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT));
        for (JComponent c : buttons) {
            b.add(c);
        }
        p.add(b, BorderLayout.NORTH);
        p.add(center, BorderLayout.CENTER);
        return p;
    }

    // ---------------------------------------------------------------- employees
    private static JComponent employees(ExtensionContext ctx, ShortTermService svc, Runnable[] refresh) {
        DefaultTableModel m = model("Pers.-Nr.", "Name", "Geburtsdatum", "Status", "SV-Nummer", "Krankenkasse", "Aktiv");
        JTable t = new JTable(m);
        List<Employee> list = new ArrayList<>();
        refresh[0] = () -> {
            m.setRowCount(0);
            list.clear();
            try {
                list.addAll(svc.repo().listEmployees(false));
            } catch (Exception e) {
                Ui.error(t, e);
            }
            for (Employee e : list) {
                m.addRow(new Object[]{e.personnelNumber, e.fullName(), Ui.date(e.birthDate), e.statusGroup.label(), e.svNumber,
                    e.healthInsurer, e.active ? "ja" : "nein"});
            }
        };
        JButton edit = new JButton("Stammdaten …");
        JButton contracts = new JButton("Verträge …");
        JButton newContract = new JButton("Neuer Vertrag …");
        JButton questionnaire = new JButton("Personalfragebogen");
        JButton account = new JButton("Lohnkonto …");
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
        edit.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp != null && editEmployee(t, svc, emp)) {
                refresh[0].run();
            }
        });
        contracts.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp != null) {
                contracts(t, svc, emp);
            }
        });
        newContract.addActionListener(e -> {
            Employee emp = selected(t, list);
            if (emp != null) {
                OnboardingWizard.open(t, ctx, svc, emp);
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
        return withButtons(new JScrollPane(t), edit, contracts, newContract, questionnaire, account);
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
        p.addTab("Person", new JScrollPane(f.masterData()));
        p.addTab("Status & Steuer", new JScrollPane(f.statusData()));
        p.setPreferredSize(new java.awt.Dimension(640, 520));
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
        DefaultTableModel m = model("Nr.", "Art", "Beginn", "Ende", "Stundenlohn", "Besteuerung", "Status");
        JTable t = new JTable(m);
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
                    Money.de(c.agreedHourlyWage), c.taxMode.label(), c.status});
            }
        };
        load.run();
        JButton edit = new JButton("Ändern …");
        edit.addActionListener(e -> {
            Contract c = selected(t, list);
            if (c == null) {
                return;
            }
            ContractForm f = new ContractForm();
            f.load(c);
            while (JOptionPane.showConfirmDialog(t, new JScrollPane(f.form()), "Vertrag " + c.contractNumber, JOptionPane.OK_CANCEL_OPTION,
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
        });
        JPanel p = withButtons(new JScrollPane(t), edit);
        p.setPreferredSize(new java.awt.Dimension(760, 320));
        JOptionPane.showMessageDialog(parent, p, "Verträge " + emp.fullName(), JOptionPane.PLAIN_MESSAGE);
    }

    // ---------------------------------------------------------------- work logs
    private static JComponent workLogs(ShortTermService svc, Runnable[] refresh) {
        JSpinner year = yearSpinner(LocalDate.now().getYear());
        JSpinner month = new JSpinner(new SpinnerNumberModel(LocalDate.now().getMonthValue(), 1, 12, 1));
        JComboBox<PayrollWizard.Choice> contract = new JComboBox<>();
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
        refresh[1] = () -> {
            loadContracts.run();
            show.run();
        };
        return withButtons(panel, new JLabel("Monat"), month, new JLabel("Jahr"), year, new JLabel("Vertrag"), contract);
    }

    // ---------------------------------------------------------------- runs
    private static JComponent runs(ExtensionContext ctx, ShortTermService svc, Runnable[] refresh) {
        JSpinner year = yearSpinner(PayrollWizard.defaultYear());
        JSpinner month = new JSpinner(new SpinnerNumberModel(PayrollWizard.defaultMonth(), 1, 12, 1));
        DefaultTableModel m = model("Beschäftigte(r)", "Zeitraum", "Tage", "Brutto", "Besteuerung", "Steuern", "Umlagen", "Auszahlung", "AG-Kosten", "Status");
        JTable t = new JTable(m);
        List<PayrollRun> list = new ArrayList<>();
        refresh[2] = () -> {
            m.setRowCount(0);
            list.clear();
            try {
                list.addAll(svc.repo().listRuns((int) year.getValue(), (int) month.getValue()));
                for (PayrollRun r : list) {
                    Employee e = svc.repo().findEmployee(r.employeeId);
                    m.addRow(new Object[]{e == null ? "?" : e.fullName(), r.periodLabel(), r.totalDaysWorked, Money.de(r.grossWage), r.taxModeUsed.label(),
                        Money.de(r.totalTax()), Money.de(r.totalUmlagen()), Money.de(r.netPayout), Money.de(r.totalEmployerCost),
                        r.isLocked() ? "festgeschrieben " + Ui.DATE.format(r.lockedAt.toLocalDate()) : "Entwurf"});
                }
            } catch (Exception e) {
                Ui.error(t, e);
            }
        };
        year.addChangeListener(e -> refresh[2].run());
        month.addChangeListener(e -> refresh[2].run());
        JButton calc = new JButton("Abrechnen …");
        JButton slip = new JButton("Entgeltabrechnung");
        JButton sheet = new JButton("Arbeitszeitnachweis");
        JButton verify = new JButton("Prüfsumme prüfen");
        calc.addActionListener(e -> {
            int r = t.getSelectedRow();
            PayrollWizard.open(t, ctx, svc, r < 0 ? null : list.get(t.convertRowIndexToModel(r)).contractId, (int) year.getValue(), (int) month.getValue());
            refresh[2].run();
        });
        slip.addActionListener(e -> {
            PayrollRun r = selected(t, list);
            if (r != null) {
                try {
                    ctx.openFile(svc.payslip(r.id, true));
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
        });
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
        return withButtons(new JScrollPane(t), new JLabel("Monat"), month, new JLabel("Jahr"), year, calc, slip, sheet, verify);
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
        DefaultTableModel m = model("Art", "Titel", "Datei", "Archiviert", "Aufbewahren bis", "SHA-256");
        JTable t = new JTable(m);
        JLabel missing = new JLabel(" ");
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
                missing.setText(miss.isEmpty() ? "Entgeltunterlagen vollständig."
                        : "<html><span style='color:#b45309'>Es fehlen: " + String.join(", ", miss.stream().map(DocumentType::label).toList()) + "</span></html>");
            } catch (Exception ex) {
                Ui.error(t, ex);
            }
        };
        refresh[3] = () -> {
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
        open.addActionListener(e -> {
            ArchivedDocument d = selected(t, list);
            if (d != null) {
                ctx.openFile(svc.archive().file(d));
            }
        });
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
        JPanel p = withButtons(new JScrollPane(t), new JLabel("Beschäftigte(r)"), emp, open, upload, verify);
        p.add(missing, BorderLayout.SOUTH);
        return p;
    }

    // ---------------------------------------------------------------- rates
    private static JComponent rates(ShortTermService svc, Runnable[] refresh) {
        DefaultTableModel m = model("Rechengröße", "Gültig ab", "Wert", "Einheit", "Beschreibung");
        JTable t = new JTable(m);
        refresh[4] = () -> {
            m.setRowCount(0);
            try {
                for (RateEntry r : svc.repo().listRates()) {
                    m.addRow(new Object[]{r.key(), Ui.date(r.validFrom()), r.value().toPlainString(), r.unit(), r.description()});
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
            Ui.Form f = new Ui.Form().row("Rechengröße", key).row("Gültig ab", from).row("Wert (Sätze als Dezimalzahl, z. B. 0,0080)", value)
                    .row("Einheit", unit).row("Beschreibung", desc)
                    .full(new JLabel("<html><i>Bestehende Werte bleiben unverändert (Versionierung). Festgeschriebene Abrechnungen behalten ihre Werte.</i></html>"));
            while (JOptionPane.showConfirmDialog(t, f, "Rechengröße hinzufügen", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                try {
                    svc.repo().addRate(new RateEntry(0, (String) key.getSelectedItem(), Ui.parseDate(from.getText(), "Gültig ab"),
                            Ui.parseMoney(value.getText(), "Wert"), (String) unit.getSelectedItem(), "", desc.getText().trim()));
                    break;
                } catch (Exception ex) {
                    Ui.error(t, ex);
                }
            }
            refresh[4].run();
        });
        return withButtons(new JScrollPane(t), add);
    }
}
