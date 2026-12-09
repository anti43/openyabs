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
import java.util.ArrayList;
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
import org.openyabs.kurzfristig.export.YearEndReport;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Assistant "Jahresabschluss": status of the year, annual accident insurance
 * reports and the wage statement to the Berufsgenossenschaft (SV-Meldeportal),
 * wage tax cross-check and certificates (Mein ELSTER), payroll accounts and
 * export.
 */
final class YearEndWizard {

    private YearEndWizard() {
    }

    static int defaultYear() {
        java.time.LocalDate now = java.time.LocalDate.now();
        return now.getMonthValue() <= 3 ? now.getYear() - 1 : now.getYear();
    }

    static boolean open(Component parent, ExtensionContext ctx, ShortTermService svc, int year) {
        JSpinner yearSp = new JSpinner(new SpinnerNumberModel(year, 2020, 2100, 1));
        yearSp.setEditor(new JSpinner.NumberEditor(yearSp, "#"));
        JEditorPane status = Ui.htmlPane();
        final YearEndReport[] rep = {null};
        Runnable load = () -> {
            try {
                rep[0] = svc.yearEnd((int) yearSp.getValue());
                status.setText(statusHtml(rep[0]));
            } catch (Exception e) {
                rep[0] = null;
                status.setText("<html><body style='color:#b91c1c'>" + Ui.escape(e.getMessage()) + "</body></html>");
            }
            status.setCaretPosition(0);
        };
        yearSp.addChangeListener(e -> load.run());
        load.run();
        JPanel p1 = new JPanel(new BorderLayout(0, 6));
        JPanel period = new JPanel(new FlowLayout(FlowLayout.LEFT));
        period.add(new JLabel("Jahr"));
        period.add(yearSp);
        p1.add(period, BorderLayout.NORTH);
        p1.add(Ui.scroll(status, 640, 420), BorderLayout.CENTER);

        JEditorPane uv = Ui.htmlPane();
        JCheckBox uvDone = new JCheckBox("UV-Jahresmeldungen und Lohnnachweis im SV-Meldeportal übermittelt");
        JPanel p2 = new JPanel(new BorderLayout(0, 6));
        p2.add(Ui.scroll(uv, 640, 420), BorderLayout.CENTER);
        p2.add(uvDone, BorderLayout.SOUTH);

        JEditorPane tax = Ui.htmlPane();
        JCheckBox taxDone = new JCheckBox("Lohnsteuer-Anmeldungen abgeglichen und ggf. Lohnsteuerbescheinigungen in Mein ELSTER übermittelt");
        JPanel p3 = new JPanel(new BorderLayout(0, 6));
        p3.add(Ui.scroll(tax, 640, 420), BorderLayout.CENTER);
        p3.add(taxDone, BorderLayout.SOUTH);

        JCheckBox accounts = new JCheckBox("Lohnkonten aller Beschäftigten erzeugen und als Entgeltunterlagen archivieren", true);
        JCheckBox again = new JCheckBox("Bereits archivierte Lohnkonten des Jahres neu archivieren (neue Fassung, die alte bleibt erhalten)");
        JCheckBox csv = new JCheckBox("Jahresübersicht als CSV speichern", true);
        JTextField folder = Ui.field(new File(ctx.dataFolder(), "export").getAbsolutePath(), 40);
        JButton choose = new JButton("Ordner …");
        choose.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(folder.getText());
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showSaveDialog(folder) == JFileChooser.APPROVE_OPTION) {
                folder.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        JCheckBox openFolder = new JCheckBox("Ordner danach öffnen", true);
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT));
        row.add(folder);
        row.add(choose);
        Ui.Form p4 = new Ui.Form().section("Lohnkonten").full(accounts).full(again)
                .full(new JLabel("<html>Das Lohnkonto fasst je Beschäftigte(r) alle festgeschriebenen Abrechnungen des Jahres zusammen "
                        + "(Arbeitstage, Stunden, Brutto, Steuern, Umlagen, Auszahlung) und wird wie die Entgeltabrechnungen archiviert.</html>"))
                .section("Export").full(csv).row("Zielordner", row).full(openFolder).end();

        WizardDialog w = new WizardDialog(parent, "Jahresabschluss kurzfristig Beschäftigte");
        w.step(new WizardDialog.Step("Jahr & Status", "Festgeschriebene Abrechnungen, Arbeitstage und offene Punkte des Jahres.", p1) {
            @Override
            String leave() {
                if (rep[0] == null) {
                    return "Das Jahr konnte nicht geladen werden.";
                }
                if (rep[0].months.stream().allMatch(m -> m.lockedRuns() == 0)) {
                    return "Im Jahr gibt es keine festgeschriebenen Abrechnungen.";
                }
                boolean open = rep[0].months.stream().anyMatch(m -> m.openRuns() > 0);
                if (open && !Ui.confirm(p1, "Es gibt nicht festgeschriebene Abrechnungen; sie fehlen in den Jahreswerten. Trotzdem fortfahren?")) {
                    return "Bitte zuerst alle Abrechnungen festschreiben.";
                }
                return null;
            }
        });
        w.step(new WizardDialog.Step("Unfallversicherung", "UV-Jahresmeldung je Beschäftigte(r) und digitaler Lohnnachweis an die Berufsgenossenschaft.", p2) {
            @Override
            void enter() {
                uv.setText(uvHtml(rep[0]));
                uv.setCaretPosition(0);
            }

            @Override
            String leave() {
                return uvDone.isSelected() || Ui.confirm(p2, "Die Meldungen sind noch nicht als übermittelt bestätigt. Trotzdem weiter?") ? null : "";
            }
        });
        w.step(new WizardDialog.Step("Lohnsteuer", "Abgleich der zwölf Monate und Werte der Lohnsteuerbescheinigungen.", p3) {
            @Override
            void enter() {
                tax.setText(taxHtml(rep[0]));
                tax.setCaretPosition(0);
            }

            @Override
            String leave() {
                return taxDone.isSelected() || Ui.confirm(p3, "Noch nicht als erledigt bestätigt. Trotzdem weiter?") ? null : "";
            }
        });
        w.step(new WizardDialog.Step("Lohnkonten & Export", "Lohnkonten archivieren und die Jahresübersicht speichern.", p4));
        w.onFinish(() -> {
            try {
                int y = (int) yearSp.getValue();
                List<String> done = new ArrayList<>();
                if (accounts.isSelected()) {
                    List<ArchivedDocument> docs = svc.archivePayrollAccounts(y, again.isSelected());
                    done.add(docs.size() + " Lohnkonten archiviert");
                }
                File dir = new File(folder.getText().trim());
                if (csv.isSelected()) {
                    svc.exportYear(y, dir);
                    done.add("Jahresübersicht gespeichert");
                    if (openFolder.isSelected()) {
                        ctx.openFile(dir);
                    }
                }
                ctx.notify("Jahresabschluss " + y + ": " + String.join(", ", done) + ".");
                return null;
            } catch (Exception e) {
                return e.getMessage();
            }
        });
        return w.open(1050, 720);
    }

    private static String head() {
        return "<html><body style='font-family:sans-serif;font-size:11pt'>";
    }

    private static String d(java.time.LocalDate x) {
        return x == null ? "" : Ui.date(x);
    }

    static String statusHtml(YearEndReport r) {
        StringBuilder sb = new StringBuilder(head());
        sb.append("<h3>Abrechnungen ").append(r.year).append("</h3><table cellpadding='3'><tr><th align='left'>Monat</th><th align='right'>Brutto</th>"
                + "<th align='right'>festgeschrieben</th><th align='right'>offen</th></tr>");
        for (YearEndReport.MonthLine m : r.months) {
            sb.append("<tr><td>").append(String.format("%02d/%d", m.month(), r.year)).append("</td><td align='right'>").append(Money.de(m.gross()))
                    .append("</td><td align='right'>").append(m.lockedRuns()).append("</td><td align='right'>")
                    .append(m.openRuns() > 0 ? "<span style='color:#b45309'>" + m.openRuns() + "</span>" : "0").append("</td></tr>");
        }
        sb.append("<tr><td><b>Jahr</b></td><td align='right'><b>").append(Money.de(r.totalGross())).append("</b></td><td></td><td></td></tr></table>");
        sb.append("<h3>Arbeitstage</h3><table cellpadding='3'><tr><th align='left'>Beschäftigte(r)</th><th align='right'>bei uns</th>"
                + "<th align='right'>Vorbeschäftigungen</th><th align='right'>gesamt</th></tr>");
        for (YearEndReport.DayLine x : r.days) {
            String tot = x.total() > x.limit() ? "<span style='color:#b91c1c'><b>" + x.total() + "</b></span>" : String.valueOf(x.total());
            sb.append("<tr><td>").append(Ui.escape(x.employee().fullName())).append("</td><td align='right'>").append(x.ownDays())
                    .append("</td><td align='right'>").append(x.priorDays()).append("</td><td align='right'>").append(tot).append(" / ").append(x.limit())
                    .append("</td></tr>");
        }
        sb.append("</table>");
        notes(sb, r);
        return sb.append("</body></html>").toString();
    }

    private static void notes(StringBuilder sb, YearEndReport r) {
        for (String n : r.notes) {
            sb.append("<p style='color:#b45309'>").append(Ui.escape(n)).append("</p>");
        }
    }

    static String uvHtml(YearEndReport r) {
        StringBuilder sb = new StringBuilder(head());
        sb.append("<p>Berufsgenossenschaft: Betriebsnummer <b>").append(Ui.escape(r.employer.uvCarrierBetriebsnummer))
                .append("</b>, Mitglieds-/Unternehmernummer <b>").append(Ui.escape(r.employer.uvMembershipNumber))
                .append("</b>. Frist für beide Meldungen: <b>").append(Ui.date(r.uvDeadline())).append("</b>.</p>");
        sb.append("<h3>UV-Jahresmeldung (Abgabegrund 92)</h3><p>Je Beschäftigte(r), der/die im Jahr beschäftigt war, auch bei kurzfristiger Beschäftigung.</p>");
        sb.append("<table cellpadding='3'><tr><th align='left'>Beschäftigte(r)</th><th align='left'>Versicherungsnummer</th><th>von</th><th>bis</th>"
                + "<th align='left'>Gefahrtarifstelle</th><th align='right'>UV-Entgelt</th><th align='right'>Stunden</th></tr>");
        for (YearEndReport.UvLine u : r.uv) {
            sb.append("<tr><td>").append(Ui.escape(u.employee().fullName())).append("</td><td>").append(Ui.escape(u.employee().svNumber))
                    .append("</td><td>").append(d(u.from())).append("</td><td>").append(d(u.to())).append("</td><td>")
                    .append(u.hazardClass().isEmpty() ? "<span style='color:#b91c1c'>fehlt</span>" : Ui.escape(u.hazardClass()))
                    .append("</td><td align='right'>").append(Money.de(u.pay())).append("</td><td align='right'>").append(Money.de(u.hours())).append("</td></tr>");
        }
        sb.append("</table><h3>Digitaler Lohnnachweis</h3><table cellpadding='3'><tr><th align='left'>Gefahrtarifstelle</th>"
                + "<th align='right'>Arbeitsentgelt</th><th align='right'>Arbeitsstunden</th><th align='right'>Beschäftigte</th></tr>");
        for (YearEndReport.WageStatementLine x : r.wageStatement) {
            sb.append("<tr><td>").append(Ui.escape(x.hazardClass())).append("</td><td align='right'>").append(Money.de(x.pay()))
                    .append("</td><td align='right'>").append(Money.de(x.hours())).append("</td><td align='right'>").append(x.persons()).append("</td></tr>");
        }
        sb.append("</table><p><i>Nur die Aushilfen aus diesem Plugin. Beschäftigt der Betrieb weitere Arbeitnehmer, gehören deren Entgelte "
                + "ebenfalls in den Lohnnachweis. Die Stammdaten (Gefahrtarifstellen) werden im SV-Meldeportal zuerst bei der BG abgerufen.</i></p>");
        notes(sb, r);
        return sb.append("</body></html>").toString();
    }

    static String taxHtml(YearEndReport r) {
        StringBuilder sb = new StringBuilder(head());
        sb.append("<h3>Abgleich der Lohnsteuer-Anmeldungen</h3><table cellpadding='3'><tr><th align='left'>Monat</th><th align='right'>Kz. 42</th>"
                + "<th align='right'>Kz. 41</th><th align='right'>Kz. 49</th><th align='right'>Kirchensteuer</th><th align='right'>gesamt</th>"
                + "<th align='right'>U1+U2+U3</th></tr>");
        for (YearEndReport.MonthLine m : r.months) {
            sb.append("<tr><td>").append(String.format("%02d/%d", m.month(), r.year)).append("</td><td align='right'>").append(Money.de(m.kz42()))
                    .append("</td><td align='right'>").append(Money.de(m.kz41())).append("</td><td align='right'>").append(Money.de(m.kz49()))
                    .append("</td><td align='right'>").append(Money.de(m.churchTax())).append("</td><td align='right'>").append(Money.de(m.taxTotal()))
                    .append("</td><td align='right'>").append(Money.de(m.u1().add(m.u2()).add(m.u3()))).append("</td></tr>");
        }
        sb.append("</table><p>Bitte mit den übermittelten Lohnsteuer-Anmeldungen und Beitragsnachweisen vergleichen; Abweichungen mit einer "
                + "berichtigten Anmeldung korrigieren.</p>");
        sb.append("<h3>Lohnsteuerbescheinigungen (bis ").append(Ui.date(r.certificateDeadline())).append(")</h3>");
        if (r.taxCertificates.isEmpty()) {
            sb.append("<p>Keine nötig: pauschal besteuerter Arbeitslohn wird nicht bescheinigt.</p>");
        } else {
            sb.append("<p>Für individuell (ELStAM) besteuerte Löhne; in Mein ELSTER als elektronische Lohnsteuerbescheinigung übermitteln.</p>"
                    + "<table cellpadding='3'><tr><th align='left'>Beschäftigte(r)</th><th align='left'>Steuer-ID</th><th>von</th><th>bis</th>"
                    + "<th align='right'>Brutto</th><th align='right'>LSt</th><th align='right'>SolZ</th><th align='right'>KiSt</th></tr>");
            for (YearEndReport.TaxCertificate t : r.taxCertificates) {
                sb.append("<tr><td>").append(Ui.escape(t.employee().fullName())).append("</td><td>").append(Ui.escape(t.employee().taxId))
                        .append("</td><td>").append(d(t.from())).append("</td><td>").append(d(t.to())).append("</td><td align='right'>")
                        .append(Money.de(t.gross())).append("</td><td align='right'>").append(Money.de(t.lohnsteuer())).append("</td><td align='right'>")
                        .append(Money.de(t.soli())).append("</td><td align='right'>").append(Money.de(t.churchTax())).append("</td></tr>");
            }
            sb.append("</table>");
        }
        return sb.append("</body></html>").toString();
    }
}
