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
import java.io.File;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JEditorPane;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import mpv5.plugin.api.ExtensionContext;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.export.PortalHandoverReport;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Assistant "Monatsabschluss": status of the runs, DEÜV registrations and
 * contribution statement (SV-Meldeportal), Lohnsteuer-Anmeldung (Mein ELSTER),
 * DATEV export. OpenYABS transmits nothing itself: the values are handed over
 * for manual entry, so no system examination is needed.
 */
final class MonthEndWizard {

    private MonthEndWizard() {
    }

    static boolean open(Component parent, ExtensionContext ctx, ShortTermService svc, int year, int month) {
        JSpinner yearSp = new JSpinner(new SpinnerNumberModel(year, 2020, 2100, 1));
        yearSp.setEditor(new JSpinner.NumberEditor(yearSp, "#"));
        JSpinner monthSp = new JSpinner(new SpinnerNumberModel(month, 1, 12, 1));
        JEditorPane status = Ui.htmlPane();
        final PortalHandoverReport[] rep = {null};
        final boolean[] allLocked = {false};
        Runnable load = () -> {
            int y = (int) yearSp.getValue();
            int m = (int) monthSp.getValue();
            try {
                rep[0] = svc.handover(y, m);
                status.setText(statusHtml(rep[0]));
                allLocked[0] = rep[0].items.stream().allMatch(i -> i.run() != null && i.run().isLocked());
            } catch (Exception e) {
                rep[0] = null;
                status.setText("<html><body style='color:#b91c1c'>" + Ui.escape(e.getMessage()) + "</body></html>");
            }
            status.setCaretPosition(0);
        };
        yearSp.addChangeListener(e -> load.run());
        monthSp.addChangeListener(e -> load.run());
        load.run();
        JPanel p1 = new JPanel(new BorderLayout(0, 6));
        JPanel period = new JPanel(new FlowLayout(FlowLayout.LEFT));
        period.add(new JLabel("Monat"));
        period.add(monthSp);
        period.add(new JLabel("Jahr"));
        period.add(yearSp);
        p1.add(period, BorderLayout.NORTH);
        p1.add(Ui.scroll(status, 600, 400), BorderLayout.CENTER);

        JEditorPane sv = Ui.htmlPane();
        JCheckBox svDone = new JCheckBox("Meldungen und Beitragsnachweis im SV-Meldeportal erfasst");
        JPanel p2 = new JPanel(new BorderLayout(0, 6));
        p2.add(Ui.scroll(sv, 600, 400), BorderLayout.CENTER);
        p2.add(svDone, BorderLayout.SOUTH);

        JEditorPane tax = Ui.htmlPane();
        JCheckBox taxDone = new JCheckBox("Lohnsteuer-Anmeldung in Mein ELSTER übermittelt");
        JPanel p3 = new JPanel(new BorderLayout(0, 6));
        p3.add(Ui.scroll(tax, 600, 400), BorderLayout.CENTER);
        p3.add(taxDone, BorderLayout.SOUTH);

        JTextField folder = Ui.field(new File(ctx.dataFolder(), "export").getAbsolutePath(), 40);
        JButton choose = new JButton("Ordner …");
        choose.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(folder.getText());
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showSaveDialog(folder) == JFileChooser.APPROVE_OPTION) {
                folder.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        JCheckBox openFolder = new JCheckBox("Ordner nach dem Export öffnen", true);
        JCheckBox sepa = new JCheckBox("SEPA-Überweisungsdatei für die Auszahlungen (zum Hochladen im Online-Banking)", true);
        JTextField execution = Ui.field(Ui.date(java.time.LocalDate.now().plusDays(1)), 10);
        JLabel sepaInfo = new JLabel(" ");
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT));
        row.add(folder);
        row.add(choose);
        Ui.Form p4 = new Ui.Form().section("Exportdateien")
                .full(new JLabel("<html>Es werden geschrieben:<ul><li><b>EXTF_Buchungsstapel_Lohn_….csv</b> – DATEV-Buchungsstapel (Aushilfslöhne, pauschale Steuern, Umlagen) für den Steuerberater,</li>"
                        + "<li><b>Uebergabe_SV-Meldeportal_ELSTER_….csv</b> – Übergabeprotokoll mit Meldungen, Beitragsnachweis und Lohnsteuer-Anmeldung.</li></ul>"
                        + "Nur festgeschriebene Abrechnungen werden gebucht.</html>"))
                .row("Zielordner", row).full(openFolder)
                .section("Auszahlung").full(sepa).row("Ausführungsdatum", execution).full(sepaInfo).end();

        WizardDialog w = new WizardDialog(parent, "Monatsabschluss kurzfristig Beschäftigte");
        w.step(new WizardDialog.Step("Monat & Status", "Stand der Abrechnungen im Monat.", p1) {
            @Override
            String leave() {
                if (rep[0] == null) {
                    return "Der Monat konnte nicht geladen werden.";
                }
                if (rep[0].items.isEmpty()) {
                    return "Im Monat gibt es keine Verträge.";
                }
                if (!allLocked[0] && !Ui.confirm(p1, "Nicht alle Abrechnungen sind festgeschrieben. Offene Abrechnungen fehlen in Beitragsnachweis, Lohnsteuer-Anmeldung und DATEV-Export. Trotzdem fortfahren?")) {
                    return "Bitte zuerst alle Abrechnungen festschreiben (Assistent Monatsabrechnung).";
                }
                return null;
            }
        });
        w.step(new WizardDialog.Step("SV-Meldeportal", "DEÜV-Meldungen (Personengruppe 110, Beitragsgruppe 0000) und Beitragsnachweis an die Minijob-Zentrale (Betriebsnummer 98000006).", p2) {
            @Override
            void enter() {
                sv.setText(svHtml(rep[0]));
                sv.setCaretPosition(0);
            }

            @Override
            String leave() {
                return svDone.isSelected() || Ui.confirm(p2, "Die Meldungen sind noch nicht als erfasst bestätigt. Trotzdem weiter?") ? null : "";
            }
        });
        w.step(new WizardDialog.Step("Mein ELSTER", "Werte für die Lohnsteuer-Anmeldung des Monats.", p3) {
            @Override
            void enter() {
                tax.setText(taxHtml(rep[0]));
                tax.setCaretPosition(0);
            }

            @Override
            String leave() {
                return taxDone.isSelected() || Ui.confirm(p3, "Die Lohnsteuer-Anmeldung ist noch nicht als übermittelt bestätigt. Trotzdem weiter?") ? null : "";
            }
        });
        w.step(new WizardDialog.Step("Export", "DATEV-Buchungsstapel, Übergabeprotokoll und Überweisungsdatei speichern.", p4) {
            @Override
            void enter() {
                try {
                    List<org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment> pay = svc.payouts((int) yearSp.getValue(), (int) monthSp.getValue());
                    List<String> problems = org.openyabs.kurzfristig.export.SepaCreditTransfer.check(svc.payoutAccount(), pay);
                    java.math.BigDecimal sum = pay.stream().map(org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment::amount)
                            .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                    sepa.setSelected(problems.isEmpty());
                    sepaInfo.setText("<html>" + pay.size() + " Auszahlungen, " + Money.de(sum) + " EUR"
                            + (problems.isEmpty() ? "" : "<br><span style='color:#b45309'>" + Ui.escape(String.join(" ", problems)) + "</span>") + "</html>");
                } catch (Exception e) {
                    sepa.setSelected(false);
                    sepaInfo.setText(e.getMessage());
                }
            }
        });
        w.onFinish(() -> {
            try {
                File dir = new File(folder.getText().trim());
                List<File> files = new java.util.ArrayList<>(svc.exportMonth((int) yearSp.getValue(), (int) monthSp.getValue(), dir));
                if (sepa.isSelected()) {
                    files.add(svc.exportSepa((int) yearSp.getValue(), (int) monthSp.getValue(), Ui.parseDate(execution.getText(), "Ausführungsdatum"), dir));
                }
                ctx.notify("Monatsabschluss exportiert: " + files.size() + " Dateien in " + dir.getAbsolutePath());
                if (openFolder.isSelected()) {
                    ctx.openFile(dir);
                }
                return null;
            } catch (Exception e) {
                return e.getMessage();
            }
        });
        return w.open(1000, 700);
    }

    private static String head() {
        return "<html><body style='font-family:sans-serif;font-size:11pt'>";
    }

    static String statusHtml(PortalHandoverReport r) {
        StringBuilder sb = new StringBuilder(head());
        sb.append("<p><b>").append(r.employer.employerName.isBlank() ? "Arbeitgeber nicht eingerichtet" : Ui.escape(r.employer.employerName))
                .append("</b>, Betriebsnummer ").append(Ui.escape(r.employer.betriebsnummer)).append("</p>");
        sb.append("<table cellpadding='3'><tr><th align='left'>Beschäftigte(r)</th><th align='left'>Vertrag</th><th align='left'>Abrechnung</th><th align='right'>Brutto</th></tr>");
        for (PortalHandoverReport.Item i : r.items) {
            PayrollRun run = i.run();
            String st = run == null ? "<span style='color:#b91c1c'>fehlt</span>"
                    : run.isLocked() ? "<span style='color:#15803d'>festgeschrieben</span>" : "<span style='color:#b45309'>Entwurf</span>";
            sb.append("<tr><td>").append(Ui.escape(i.employee().fullName())).append("</td><td>").append(Ui.escape(i.contract().contractNumber))
                    .append("</td><td>").append(st).append("</td><td align='right'>").append(run == null ? "" : Money.de(run.grossWage)).append("</td></tr>");
        }
        sb.append("</table>");
        for (String n : r.notes) {
            sb.append("<p style='color:#b45309'>").append(Ui.escape(n)).append("</p>");
        }
        return sb.append("</body></html>").toString();
    }

    static String svHtml(PortalHandoverReport r) {
        StringBuilder sb = new StringBuilder(head());
        sb.append("<h3>DEÜV-Meldungen</h3>");
        if (r.registrations.isEmpty()) {
            sb.append("<p>Im Monat sind keine Meldungen fällig.</p>");
        } else {
            sb.append("<table cellpadding='3'><tr><th align='left'>Grund</th><th align='left'>Beschäftigte(r)</th><th align='left'>SV-Nummer</th><th>von</th><th>bis</th><th align='left'>Frist</th></tr>");
            for (PortalHandoverReport.Registration g : r.registrations) {
                sb.append("<tr><td>").append(g.reasonCode()).append(" – ").append(Ui.escape(g.reasonText())).append("</td><td>")
                        .append(Ui.escape(g.employee().fullName())).append("</td><td>").append(Ui.escape(g.employee().svNumber)).append("</td><td>")
                        .append(Ui.date(g.from())).append("</td><td>").append(g.to() == null ? "" : Ui.date(g.to())).append("</td><td>")
                        .append(Ui.escape(g.deadline())).append("</td></tr>");
            }
            sb.append("</table><p>Personengruppenschlüssel <b>110</b>, Beitragsgruppenschlüssel <b>0000</b>, Angabe der Krankenversicherung (gesetzlich/privat).</p>");
        }
        PortalHandoverReport.ContributionStatement c = r.contributions;
        sb.append("<h3>Beitragsnachweis an die Minijob-Zentrale (98000006)</h3><table cellpadding='3'>")
                .append("<tr><td>Umlage U1 (Krankheit)</td><td align='right'>").append(Money.de(c.u1())).append(" EUR</td></tr>")
                .append("<tr><td>Umlage U2 (Mutterschaft)</td><td align='right'>").append(Money.de(c.u2())).append(" EUR</td></tr>")
                .append("<tr><td>Insolvenzgeldumlage U3</td><td align='right'>").append(Money.de(c.u3())).append(" EUR</td></tr>")
                .append("<tr><td><b>Summe</b></td><td align='right'><b>").append(Money.de(c.total())).append(" EUR</b></td></tr></table>")
                .append("<p>Übermitteln bis <b>").append(Ui.date(c.submitBy())).append("</b> (0 Uhr), fällig am <b>").append(Ui.date(c.dueDate()))
                .append("</b>. KV-, RV-, AV- und PV-Beiträge fallen nicht an.</p>");
        return sb.append("</body></html>").toString();
    }

    static String taxHtml(PortalHandoverReport r) {
        PortalHandoverReport.WageTaxStatement t = r.wageTax;
        StringBuilder sb = new StringBuilder(head());
        sb.append("<p>Steuernummer <b>").append(Ui.escape(r.employer.taxNumber)).append("</b>, Anmeldungszeitraum ")
                .append(String.format("%02d/%d", r.month, r.year)).append(", abzugeben und zu zahlen bis <b>").append(Ui.date(t.dueDate())).append("</b>.</p>");
        sb.append("<table cellpadding='3'>");
        row(sb, "86", "Zahl der Arbeitnehmer", String.valueOf(t.kz86Employees()));
        row(sb, "42", "Summe der einzubehaltenden Lohnsteuer", Money.de(t.kz42WithheldTax()));
        row(sb, "41", "Summe der pauschalen Lohnsteuer", Money.de(t.kz41FlatTax()));
        row(sb, "49", "Solidaritätszuschlag", Money.de(t.kz49Soli()));
        row(sb, "47", "Pauschale Kirchensteuer im vereinfachten Verfahren", Money.de(t.kz47FlatChurchTax()));
        row(sb, "61", "Evangelische Kirchensteuer", Money.de(t.kz61Protestant()));
        row(sb, "62", "Römisch-katholische Kirchensteuer", Money.de(t.kz62Catholic()));
        if (t.otherChurchTax().signum() != 0) {
            row(sb, "", "Übrige Kirchensteuer (nach Konfession aufteilen)", Money.de(t.otherChurchTax()));
        }
        row(sb, "", "<b>Gesamtbetrag</b>", "<b>" + Money.de(t.total()) + "</b>");
        return sb.append("</table><p><i>Die Werte werden manuell in Mein ELSTER (Formular Lohnsteuer-Anmeldung) übertragen.</i></p></body></html>").toString();
    }

    private static void row(StringBuilder sb, String kz, String text, String value) {
        sb.append("<tr><td>").append(kz.isEmpty() ? "" : "Kz. " + kz).append("</td><td>").append(text).append("</td><td align='right'>")
                .append(value).append("</td></tr>");
    }
}
