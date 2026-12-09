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
import java.io.File;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.ModernTheme;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.calc.PayrollResult;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLogStatus;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Assistant "Monatsabrechnung": period and contract, time records (record and
 * approve), calculation with all checks, locking with payslip and time sheet
 * archived as payroll records.
 */
final class PayrollWizard {

    private PayrollWizard() {
    }

    record Choice(Contract contract, Employee employee) {

        @Override
        public String toString() {
            return employee.fullName() + " – " + contract;
        }
    }

    static boolean open(Component parent, ExtensionContext ctx, ShortTermService svc, Long preselectContract, int year, int month) {
        JSpinner yearSp = new JSpinner(new SpinnerNumberModel(year, 2020, 2100, 1));
        yearSp.setEditor(new JSpinner.NumberEditor(yearSp, "#"));
        JSpinner monthSp = new JSpinner(new SpinnerNumberModel(month, 1, 12, 1));
        DefaultListModel<Choice> choices = new DefaultListModel<>();
        JList<Choice> list = new JList<>(choices);
        Map<Long, Boolean> locked = new HashMap<>();
        list.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean f) {
                super.getListCellRendererComponent(l, "", i, sel, false);
                if (v instanceof Choice ch) {
                    Contract c = ch.contract();
                    String muted = sel ? "" : " style='color:#6b7280'";
                    Boolean l0 = locked.get(c.id);
                    String state = l0 == null ? "<span style='color:#b45309'>\u25CF offen</span>"
                            : l0 ? "<span style='color:#15803d'>\u25CF festgeschrieben</span>" : "<span style='color:#b45309'>\u25CF Entwurf</span>";
                    setText("<html><b>" + Ui.escape(ch.employee().fullName()) + "</b> &nbsp; " + (sel ? state.replaceAll("style='[^']*'", "") : state)
                            + "<br><span" + muted + ">" + Ui.escape(c.contractNumber) + "  ·  "
                            + Ui.date(c.startDate) + " – " + (c.endDate == null ? "offen" : Ui.date(c.endDate)) + "  ·  " + Ui.escape(c.contractType.label())
                            + "  ·  " + Money.de(c.agreedHourlyWage) + " €/Std.</span></html>");
                }
                setBorder(ModernTheme.padding(6, 10));
                return this;
            }
        });
        Runnable loadChoices = () -> {
            choices.clear();
            locked.clear();
            try {
                for (PayrollRun r : svc.repo().listRuns((int) yearSp.getValue(), (int) monthSp.getValue())) {
                    locked.put(r.contractId, r.isLocked());
                }
                for (Contract c : svc.repo().listContractsInMonth((int) yearSp.getValue(), (int) monthSp.getValue())) {
                    choices.addElement(new Choice(c, svc.repo().findEmployee(c.employeeId)));
                }
            } catch (Exception e) {
                Ui.error(list, e);
            }
            for (int i = 0; i < choices.size(); i++) {
                if (preselectContract != null && choices.get(i).contract().id == preselectContract) {
                    list.setSelectedIndex(i);
                }
            }
            for (int i = 0; i < choices.size() && list.getSelectedIndex() < 0; i++) {
                if (!Boolean.TRUE.equals(locked.get(choices.get(i).contract().id))) {
                    list.setSelectedIndex(i);
                }
            }
            if (list.getSelectedIndex() < 0 && !choices.isEmpty()) {
                list.setSelectedIndex(0);
            }
        };
        yearSp.addChangeListener(e -> loadChoices.run());
        monthSp.addChangeListener(e -> loadChoices.run());
        loadChoices.run();

        JPanel p1 = new JPanel(new BorderLayout(0, 8));
        JPanel period = Ui.bar();
        period.add(new JLabel("Monat"));
        period.add(monthSp);
        period.add(new JLabel("Jahr"));
        period.add(yearSp);
        p1.add(period, BorderLayout.NORTH);
        p1.add(Ui.scroll(list, 600, 400), BorderLayout.CENTER);
        p1.add(Applets.plainHint("Angezeigt werden alle Verträge, die im Monat laufen. Vorgewählt ist der erste noch nicht festgeschriebene."), BorderLayout.SOUTH);

        WorkLogPanel logs = new WorkLogPanel(svc);

        JTextField lst = Ui.field("", 8);
        JTextField soli = Ui.field("0", 8);
        JEditorPane result = Ui.htmlPane();
        final PayrollResult[] current = {null};
        JPanel p3 = new JPanel(new BorderLayout(0, 6));
        JPanel elstam = Ui.bar();
        JButton recalc = new JButton("Neu berechnen");
        elstam.add(new JLabel("Individuelle Besteuerung (ELStAM) – Lohnsteuer laut Lohnsteuerberechnung (EUR)"));
        elstam.add(lst);
        elstam.add(new JLabel("Solidaritätszuschlag"));
        elstam.add(soli);
        elstam.add(recalc);
        p3.add(elstam, BorderLayout.NORTH);
        p3.add(Ui.scroll(result, 600, 380), BorderLayout.CENTER);

        JCheckBox confirm = new JCheckBox("Ich habe die Abrechnung geprüft. Die Festschreibung ist endgültig (GoBD): Abrechnung und Arbeitszeiten werden unveränderbar.");
        JCheckBox openDocs = new JCheckBox("Entgeltabrechnung und Arbeitszeitnachweis danach öffnen", true);
        JEditorPane summary = Ui.htmlPane();
        JPanel p4 = new JPanel(new BorderLayout(0, 6));
        p4.add(Ui.scroll(summary, 600, 300), BorderLayout.CENTER);
        JPanel checks = new JPanel(new BorderLayout());
        checks.add(confirm, BorderLayout.NORTH);
        checks.add(openDocs, BorderLayout.SOUTH);
        p4.add(checks, BorderLayout.SOUTH);

        Runnable calculate = () -> {
            Choice ch = list.getSelectedValue();
            try {
                current[0] = svc.calculate(ch.contract().id, (int) yearSp.getValue(), (int) monthSp.getValue(), elstamLst(lst), elstamSoli(soli));
                result.setText(resultHtml(current[0]));
                result.setCaretPosition(0);
            } catch (Exception e) {
                result.setText("<html><body><p style='color:#b91c1c'>" + Ui.escape(e.getMessage()) + "</p></body></html>");
            }
        };
        recalc.addActionListener(e -> calculate.run());

        WizardDialog w = new WizardDialog(parent, "Monatsabrechnung kurzfristig Beschäftigte");
        w.finishText("Festschreiben");
        w.step(new WizardDialog.Step("Zeitraum & Vertrag", "Abrechnungsmonat und Vertrag wählen.", p1) {
            @Override
            String leave() {
                if (list.getSelectedValue() == null) {
                    return "Bitte einen Vertrag wählen.";
                }
                try {
                    PayrollRun r = svc.repo().findRun(list.getSelectedValue().contract().id, (int) yearSp.getValue(), (int) monthSp.getValue());
                    if (r != null && r.isLocked()) {
                        return "Die Abrechnung " + r.periodLabel() + " ist bereits festgeschrieben (" + Ui.DATE.format(r.lockedAt.toLocalDate())
                                + "). Korrekturen erfolgen im Folgemonat.";
                    }
                } catch (Exception e) {
                    return e.getMessage();
                }
                return null;
            }
        });
        w.step(new WizardDialog.Step("Arbeitszeiten", "Tägliche Arbeitszeiten erfassen und freigeben. Nur freigegebene Zeiten können festgeschrieben werden.", logs) {
            @Override
            void enter() {
                logs.show(list.getSelectedValue().contract(), (int) yearSp.getValue(), (int) monthSp.getValue());
            }

            @Override
            String leave() {
                if (logs.logs().isEmpty()) {
                    return "Keine Arbeitszeiten im Monat erfasst.";
                }
                if (logs.logs().stream().anyMatch(x -> x.status == WorkLogStatus.DRAFT)) {
                    if (Ui.confirm(logs, "Es gibt noch nicht freigegebene Arbeitszeiten. Jetzt alle freigeben?")) {
                        logs.approveAll();
                    } else {
                        return "Bitte die Arbeitszeiten freigeben.";
                    }
                }
                return null;
            }
        });
        w.step(new WizardDialog.Step("Berechnung", "Prüfung von Zeitgrenzen, Mindestlohn, Berufsmäßigkeit und Pauschalsteuer; Steuern, Umlagen, Auszahlung.", p3) {
            @Override
            void enter() {
                boolean individual = list.getSelectedValue().contract().taxMode == TaxMode.INDIVIDUAL_ELSTAM;
                calculate.run();
                //only for individual taxation (contract, or flat tax not permitted this month)
                elstam.setVisible(individual || (current[0] != null && current[0].run.taxModeUsed == TaxMode.INDIVIDUAL_ELSTAM));
                p3.revalidate();
            }

            @Override
            String leave() {
                calculate.run();
                if (current[0] == null) {
                    return "Die Berechnung ist fehlgeschlagen.";
                }
                return current[0].canLock() ? null : "Die Abrechnung enthält Fehler (" + Ui.summary(current[0].checks) + ") und kann nicht festgeschrieben werden. Der Entwurf ist gespeichert.";
            }
        });
        w.step(new WizardDialog.Step("Festschreiben", "Abschluss nach GoBD: Entgeltabrechnung und Arbeitszeitnachweis werden erzeugt und als Entgeltunterlagen archiviert.", p4) {
            @Override
            void enter() {
                summary.setText(summaryHtml(list.getSelectedValue(), current[0]));
                summary.setCaretPosition(0);
            }

            @Override
            String leave() {
                return confirm.isSelected() ? null : "Bitte die Festschreibung bestätigen.";
            }
        });
        w.onFinish(() -> {
            try {
                Choice ch = list.getSelectedValue();
                List<ArchivedDocument> docs = svc.lock(ch.contract().id, (int) yearSp.getValue(), (int) monthSp.getValue(), elstamLst(lst), elstamSoli(soli));
                ctx.notify("Abrechnung " + String.format("%02d/%d", (int) monthSp.getValue(), (int) yearSp.getValue()) + " für " + ch.employee().fullName() + " festgeschrieben.");
                if (openDocs.isSelected()) {
                    for (ArchivedDocument d : docs) {
                        File f = svc.archive().file(d);
                        ctx.openFile(f);
                    }
                }
                return null;
            } catch (Exception e) {
                return e.getMessage();
            }
        });
        return w.open(1050, 720);
    }

    private static BigDecimal elstamLst(JTextField f) {
        return f.getText().isBlank() ? null : Ui.parseMoney(f.getText(), "Lohnsteuer");
    }

    private static BigDecimal elstamSoli(JTextField f) {
        return f.getText().isBlank() ? BigDecimal.ZERO : Ui.parseMoney(f.getText(), "Solidaritätszuschlag");
    }

    static String resultHtml(PayrollResult r) {
        PayrollRun x = r.run;
        StringBuilder sb = new StringBuilder("<html><body>");
        sb.append("<table cellpadding='3' style='border-collapse:collapse'>");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"Arbeitstage / Stunden", x.totalDaysWorked + " / " + Money.de(x.totalHours)});
        rows.add(new String[]{"<b>Bruttoentgelt</b>", "<b>" + Money.de(x.grossWage) + "</b>"});
        rows.add(new String[]{"Besteuerung", x.taxModeUsed.label()});
        rows.add(new String[]{"Lohnsteuer", Money.de(x.lohnsteuerAmount)});
        rows.add(new String[]{"Solidaritätszuschlag", Money.de(x.soliAmount)});
        rows.add(new String[]{"Kirchensteuer", Money.de(x.kirchensteuerAmount)});
        rows.add(new String[]{"Steuer trägt", x.taxBorneByEmployer ? "Arbeitgeber" : "Arbeitnehmer"});
        rows.add(new String[]{"KV / PV / RV / AV", "0,00 (Personengruppe 110, Beitragsgruppe 0000)"});
        rows.add(new String[]{"Umlage U1 / U2 / U3", Money.de(x.u1Amount) + " / " + Money.de(x.u2Amount) + " / " + Money.de(x.u3Amount)});
        rows.add(new String[]{"BG-Schätzung", Money.de(x.bgEstimateAmount)});
        rows.add(new String[]{"<b>Auszahlungsbetrag</b>", "<b>" + Money.de(x.netPayout) + "</b>"});
        rows.add(new String[]{"<b>Arbeitgeberkosten gesamt</b>", "<b>" + Money.de(x.totalEmployerCost) + "</b>"});
        rows.add(new String[]{"Arbeitstage / Kalendertage im Jahr", r.workingDaysInYear + " / " + r.calendarDaysInYear});
        for (String[] row : rows) {
            sb.append("<tr><td>").append(row[0]).append("</td><td align='right'>").append(row[1]).append("</td></tr>");
        }
        sb.append("</table><hr>");
        String findings = Ui.html(r.checks.findings());
        sb.append(findings, findings.indexOf("<body") + findings.substring(findings.indexOf("<body")).indexOf('>') + 1, findings.lastIndexOf("</body>"));
        return sb.append("</body></html>").toString();
    }

    static String summaryHtml(Choice ch, PayrollResult r) {
        if (r == null) {
            return "<html><body>Keine Berechnung.</body></html>";
        }
        return "<html><body><p><b>" + Ui.escape(ch.employee().fullName()) + "</b>, Vertrag "
                + Ui.escape(ch.contract().contractNumber) + ", Abrechnungsmonat " + r.run.periodLabel() + "</p>"
                + "<p>Bruttoentgelt <b>" + Money.de(r.run.grossWage) + " EUR</b>, Auszahlung <b>" + Money.de(r.run.netPayout)
                + " EUR</b>, Arbeitgeberkosten <b>" + Money.de(r.run.totalEmployerCost) + " EUR</b>.</p>"
                + "<p>Mit „Festschreiben“ werden</p><ul><li>die Abrechnung mit einer SHA-256-Prüfsumme festgeschrieben,</li>"
                + "<li>alle " + r.run.totalDaysWorked + " Arbeitstage des Monats auf <i>Festgeschrieben</i> gesetzt,</li>"
                + "<li>Entgeltabrechnung und Arbeitszeitnachweis erzeugt und als Entgeltunterlagen archiviert,</li>"
                + "<li>alle Schritte im GoBD-Änderungsprotokoll vermerkt.</li></ul>"
                + "<p>Danach: Auszahlung " + Money.de(r.run.netPayout) + " EUR an " + Ui.escape(ch.employee().iban) + "; Meldungen und Exporte im Assistenten <b>Monatsabschluss</b>.</p></body></html>";
    }

    static int defaultYear() {
        return LocalDate.now().minusMonths(LocalDate.now().getDayOfMonth() < 15 ? 1 : 0).getYear();
    }

    static int defaultMonth() {
        return LocalDate.now().minusMonths(LocalDate.now().getDayOfMonth() < 15 ? 1 : 0).getMonthValue();
    }
}
