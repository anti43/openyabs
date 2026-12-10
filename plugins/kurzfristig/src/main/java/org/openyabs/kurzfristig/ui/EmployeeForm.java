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
import java.time.LocalDate;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTextField;
import mpv5.ui.modern.ModernTheme;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.HealthInsuranceType;
import org.openyabs.kurzfristig.model.StatusGroup;

/**
 * Input fields of an employee, split into the master data and the status part
 * (two wizard steps, or one edit dialog).
 */
final class EmployeeForm {

    final JTextField personnelNumber = Ui.field("", 10);
    final JTextField firstName = Ui.field("", 20);
    final JTextField lastName = Ui.field("", 20);
    final JTextField birthName = Ui.field("", 20);
    final JTextField birthDate = Ui.field("", 10);
    final JTextField birthPlace = Ui.field("", 20);
    final JTextField nationality = Ui.field("deutsch", 15);
    final JComboBox<String> gender = new JComboBox<>(new String[]{"", "weiblich", "männlich", "divers", "unbestimmt"});
    final JTextField street = Ui.field("", 25);
    final JTextField zip = Ui.field("", 6);
    final JTextField city = Ui.field("", 20);
    final JTextField taxId = Ui.field("", 13);
    final JTextField svNumber = Ui.field("", 14);
    final JTextField iban = Ui.field("", 26);
    final JTextField bic = Ui.field("", 12);
    final JTextField accountHolder = Ui.field("", 25);

    final JComboBox<StatusGroup> status = new JComboBox<>(StatusGroup.values());
    final JCheckBox berufsmaessig = new JCheckBox("Die Beschäftigung wird berufsmäßig ausgeübt");
    final JCheckBox under18 = new JCheckBox("Unter 18 Jahre ohne abgeschlossene Berufsausbildung");
    final JCheckBox churchLiable = new JCheckBox("Kirchensteuerpflichtig");
    final JComboBox<String> denomination = new JComboBox<>(new String[]{"", "ev", "rk", "ak", "lt", "rf", "fr", "is", "jd"});
    final JComboBox<String> churchRate = new JComboBox<>(new String[]{"9 %", "8 %"});
    final JComboBox<HealthInsuranceType> healthType = new JComboBox<>(HealthInsuranceType.values());
    final JTextField healthInsurer = Ui.field("", 25);
    final JTextField priorYear = Ui.field(String.valueOf(LocalDate.now().getYear()), 6);
    final JTextField priorDays = Ui.field("0", 5);
    final JTextField priorMonths = Ui.field("0", 5);
    final JLabel statusHint = new JLabel();

    EmployeeForm() {
        statusHint.setForeground(ModernTheme.muted());
        status.addActionListener(e -> statusHint.setText("<html>" + hint((StatusGroup) status.getSelectedItem()) + "</html>"));
        status.setSelectedItem(StatusGroup.STUDENT);
    }

    static String hint(StatusGroup g) {
        if (g == null) {
            return "";
        }
        return switch (g) {
            case PUPIL -> "Schüler/innen: nicht berufsmäßig. Bei unter 18-Jährigen ohne Berufsabschluss gilt der Mindestlohn nicht. Schulbescheinigung archivieren.";
            case STUDENT -> "Studierende: Immatrikulationsbescheinigung archivieren. In der Regel nicht berufsmäßig.";
            case PENSIONER -> "Altersrentner/innen: in der Regel nicht berufsmäßig. Rentenbescheid archivieren.";
            case MAIN_JOB_EMPLOYED -> "Neben einer Hauptbeschäftigung: in der Regel nicht berufsmäßig.";
            case UNEMPLOYED -> "Arbeitslos oder arbeitsuchend gemeldet: in der Regel berufsmäßig – bei Entgelt über der Geringfügigkeitsgrenze keine kurzfristige Beschäftigung.";
            case GAP_PERIOD -> "Zwischen Schule und Studium nicht berufsmäßig; zwischen Schule und Ausbildung/Freiwilligendienst berufsmäßig.";
            default -> "Bitte die Berufsmäßigkeit sorgfältig prüfen und den Nachweis archivieren.";
        };
    }

    Ui.Form masterData() {
        Ui.Form f = new Ui.Form();
        f.section("Person");
        f.row("Vorname *", firstName, "Familienname *", lastName)
                .row("Geburtsname", birthName, "Personalnummer", personnelNumber)
                .row("Geburtsdatum *", Ui.placeholder(birthDate, "TT.MM.JJJJ"), "Geburtsort", birthPlace)
                .row("Staatsangehörigkeit", nationality, "Geschlecht", gender);
        f.section("Anschrift");
        f.row("Straße, Hausnummer *", street).row("PLZ *", zip, 1, "Ort *", city, 3);
        f.section("Steuer, Sozialversicherung, Bank");
        f.row("Steuer-ID", Ui.placeholder(taxId, "11 Ziffern"), "Versicherungsnummer", Ui.placeholder(svNumber, "z. B. 65 180475 M 007"))
                .row("IBAN", iban, 2, "BIC", bic, 1).row("Kontoinhaber/in", Ui.placeholder(accountHolder, "leer: wie der Name"));
        return f.end();
    }

    Ui.Form statusData() {
        Ui.Form f = new Ui.Form();
        f.section("Status während der Beschäftigung");
        f.row("Status", status).full(statusHint).full(berufsmaessig).full(under18);
        f.section("Krankenversicherung (Pflichtangabe in der Anmeldung)");
        f.row("Art", healthType, 1, "Krankenkasse / Versicherer", healthInsurer, 2);
        f.section("Kirchensteuer");
        f.full(churchLiable).row("Konfession", denomination, "Kirchensteuersatz (ELStAM)", churchRate);
        f.section("Vorbeschäftigungen bei anderen Arbeitgebern (Personalfragebogen)");
        f.row("Kalenderjahr", priorYear, "Arbeitstage", priorDays, "Monate", Ui.placeholder(priorMonths, "z. B. 1,5"))
                .note("Zählen mit zur Grenze von 70 Arbeitstagen bzw. drei Monaten im Kalenderjahr.");
        return f.end();
    }

    void load(Employee e) {
        personnelNumber.setText(e.personnelNumber);
        firstName.setText(e.firstName);
        lastName.setText(e.lastName);
        birthName.setText(e.birthName);
        birthDate.setText(Ui.date(e.birthDate));
        birthPlace.setText(e.birthPlace);
        nationality.setText(e.nationality);
        gender.setSelectedItem(e.gender);
        street.setText(e.street);
        zip.setText(e.zip);
        city.setText(e.city);
        taxId.setText(e.taxId);
        svNumber.setText(e.svNumber);
        iban.setText(e.iban);
        bic.setText(e.bic);
        accountHolder.setText(e.accountHolder);
        status.setSelectedItem(e.statusGroup);
        berufsmaessig.setSelected(e.berufsmaessig);
        under18.setSelected(e.under18NoTraining);
        churchLiable.setSelected(e.churchTaxLiable);
        denomination.setSelectedItem(e.churchDenomination);
        churchRate.setSelectedItem(new BigDecimal("0.08").compareTo(e.churchTaxRate) == 0 ? "8 %" : "9 %");
        healthType.setSelectedItem(e.healthInsuranceType);
        healthInsurer.setText(e.healthInsurer);
        priorYear.setText(String.valueOf(e.priorEmploymentYear));
        priorDays.setText(String.valueOf(e.priorDaysOtherEmployers));
        priorMonths.setText(Ui.num(e.priorMonthsOtherEmployers));
    }

    /**
     * Writes the fields into the employee.
     *
     * @throws IllegalArgumentException with a German message on wrong input
     */
    void save(Employee e) {
        e.personnelNumber = personnelNumber.getText().trim();
        e.firstName = firstName.getText().trim();
        e.lastName = lastName.getText().trim();
        e.birthName = birthName.getText().trim();
        e.birthDate = Ui.parseDate(birthDate.getText(), "Geburtsdatum");
        e.birthPlace = birthPlace.getText().trim();
        e.nationality = nationality.getText().trim();
        e.gender = String.valueOf(gender.getSelectedItem());
        e.street = street.getText().trim();
        e.zip = zip.getText().trim();
        e.city = city.getText().trim();
        e.taxId = taxId.getText().replace(" ", "");
        e.svNumber = svNumber.getText().replace(" ", "").toUpperCase(java.util.Locale.ROOT);
        e.iban = iban.getText().replace(" ", "").toUpperCase(java.util.Locale.ROOT);
        e.bic = bic.getText().replace(" ", "").toUpperCase(java.util.Locale.ROOT);
        e.accountHolder = accountHolder.getText().trim();
        e.statusGroup = (StatusGroup) status.getSelectedItem();
        e.berufsmaessig = berufsmaessig.isSelected();
        e.under18NoTraining = under18.isSelected();
        e.churchTaxLiable = churchLiable.isSelected();
        e.churchDenomination = churchLiable.isSelected() ? String.valueOf(denomination.getSelectedItem()) : "";
        e.churchTaxRate = churchLiable.isSelected() ? ("8 %".equals(churchRate.getSelectedItem()) ? new BigDecimal("0.08") : new BigDecimal("0.09")) : BigDecimal.ZERO;
        e.healthInsuranceType = (HealthInsuranceType) healthType.getSelectedItem();
        e.healthInsurer = healthInsurer.getText().trim();
        e.priorEmploymentYear = Ui.parseInt(priorYear.getText(), "Kalenderjahr");
        e.priorDaysOtherEmployers = Ui.parseInt(priorDays.getText(), "Arbeitstage");
        e.priorMonthsOtherEmployers = Ui.parseMoney(priorMonths.getText(), "Monate");
        if (e.priorDaysOtherEmployers < 0 || e.priorMonthsOtherEmployers.signum() < 0) {
            throw new IllegalArgumentException("Vorbeschäftigungen dürfen nicht negativ sein.");
        }
    }
}
