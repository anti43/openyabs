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

import java.math.BigDecimal;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.ContractType;
import org.openyabs.kurzfristig.model.TaxMode;

/**
 * Input fields of a contract.
 */
final class ContractForm {

    final JComboBox<ContractType> type = new JComboBox<>(ContractType.values());
    final JTextField number = Ui.field("", 14);
    final JTextField start = Ui.field("", 10);
    final JTextField end = Ui.field("", 10);
    final JTextField daysPerWeek = Ui.field("5", 3);
    final JTextField wage = Ui.field("", 8);
    final JTextField expectedMonthly = Ui.field("", 8);
    final JTextField job = Ui.field("", 25);
    final JComboBox<TaxMode> taxMode = new JComboBox<>(TaxMode.values());
    final JCheckBox employerBearsTax = new JCheckBox("Arbeitgeber trägt die Pauschalsteuer (Regelfall)", true);
    final JCheckBox emergency = new JCheckBox("Unvorhersehbarer Sofortbedarf (Tageslohngrenze 150 EUR entfällt)");
    final JCheckBox sofortmeldung = new JCheckBox("Sofortmeldung erforderlich (Gastronomie, Bau, Gebäudereinigung, Messebau ...)");
    final JCheckBox exceeds4Weeks = new JCheckBox("Beschäftigung länger als 4 Wochen geplant (U1, Entgeltfortzahlung)");
    final JTextField bgClass = Ui.field("", 10);
    final JTextField bgFactor = Ui.field("0", 6);
    final JLabel durationHint = new JLabel(" ");

    ContractForm() {
        durationHint.setForeground(mpv5.ui.modern.ModernTheme.muted());
        DocumentListener l = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateDuration();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateDuration();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateDuration();
            }
        };
        start.getDocument().addDocumentListener(l);
        end.getDocument().addDocumentListener(l);
    }

    private void updateDuration() {
        try {
            Contract c = new Contract();
            c.startDate = Ui.parseDate(start.getText(), "Beginn");
            c.endDate = Ui.parseDate(end.getText(), "Ende");
            if (c.startDate != null && c.endDate != null && !c.endDate.isBefore(c.startDate)) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(c.startDate, c.endDate) + 1;
                exceeds4Weeks.setSelected(c.spansMoreThan4Weeks());
                durationHint.setText("<html>Dauer: " + days + " Kalendertage" + (c.spansMoreThan4Weeks() ? " – länger als 4 Wochen: U1 und Entgeltfortzahlung" : " – höchstens 4 Wochen: keine U1") + "</html>");
            } else {
                durationHint.setText(" ");
            }
        } catch (RuntimeException ignored) {
            durationHint.setText(" ");
        }
    }

    Ui.Form form() {
        Ui.Form f = new Ui.Form();
        f.section("Vertrag");
        f.row("Vertragsart", type, 2, "Vertragsnummer", Ui.placeholder(number, "automatisch"), 1)
                .row("Beginn *", Ui.placeholder(start, "TT.MM.JJJJ"), "Ende * (Befristung)", Ui.placeholder(end, "TT.MM.JJJJ"), "Arbeitstage je Woche", daysPerWeek)
                .full(durationHint).row("Tätigkeit", job);
        f.section("Entgelt und Steuer");
        f.row("Stundenlohn (EUR) *", wage, "Erwartetes Monatsentgelt (EUR)", Ui.placeholder(expectedMonthly, "optional"))
                .row("Besteuerung", taxMode).full(employerBearsTax).full(emergency);
        f.section("Meldungen, Umlagen, Unfallversicherung");
        f.full(sofortmeldung).full(exceeds4Weeks).row("BG-Gefahrtarifstelle", bgClass, "Gefahrklasse", bgFactor);
        return f.end();
    }

    void load(Contract c) {
        type.setSelectedItem(c.contractType);
        number.setText(c.contractNumber);
        start.setText(Ui.date(c.startDate));
        end.setText(Ui.date(c.endDate));
        daysPerWeek.setText(String.valueOf(c.daysPerWeek));
        wage.setText(Ui.num(c.agreedHourlyWage));
        expectedMonthly.setText(c.expectedMonthlyWage == null ? "" : Ui.num(c.expectedMonthlyWage));
        job.setText(c.jobDescription);
        taxMode.setSelectedItem(c.taxMode);
        employerBearsTax.setSelected(c.taxBorneByEmployer);
        emergency.setSelected(c.emergencyHire);
        sofortmeldung.setSelected(c.sofortmeldungRequired);
        exceeds4Weeks.setSelected(c.exceeds4Weeks);
        bgClass.setText(c.bgHazardClass);
        bgFactor.setText(Ui.num(c.bgHazardFactor));
    }

    void save(Contract c) {
        c.contractType = (ContractType) type.getSelectedItem();
        c.contractNumber = number.getText().trim();
        c.startDate = Ui.parseDate(start.getText(), "Beginn");
        c.endDate = Ui.parseDate(end.getText(), "Ende");
        if (c.startDate == null) {
            throw new IllegalArgumentException("Der Beschäftigungsbeginn fehlt.");
        }
        c.daysPerWeek = Ui.parseInt(daysPerWeek.getText(), "Arbeitstage je Woche");
        if (c.daysPerWeek < 1 || c.daysPerWeek > 7) {
            throw new IllegalArgumentException("Arbeitstage je Woche: 1 bis 7.");
        }
        c.agreedHourlyWage = Ui.parseMoney(wage.getText(), "Stundenlohn");
        if (c.agreedHourlyWage.signum() <= 0) {
            throw new IllegalArgumentException("Der Stundenlohn fehlt.");
        }
        c.expectedMonthlyWage = expectedMonthly.getText().isBlank() ? null : Ui.parseMoney(expectedMonthly.getText(), "Monatsentgelt");
        c.jobDescription = job.getText().trim();
        c.taxMode = (TaxMode) taxMode.getSelectedItem();
        c.taxBorneByEmployer = employerBearsTax.isSelected();
        c.emergencyHire = emergency.isSelected();
        c.sofortmeldungRequired = sofortmeldung.isSelected();
        c.exceeds4Weeks = exceeds4Weeks.isSelected();
        c.bgHazardClass = bgClass.getText().trim();
        c.bgHazardFactor = bgFactor.getText().isBlank() ? BigDecimal.ZERO : Ui.parseMoney(bgFactor.getText(), "Gefahrklasse");
    }
}
