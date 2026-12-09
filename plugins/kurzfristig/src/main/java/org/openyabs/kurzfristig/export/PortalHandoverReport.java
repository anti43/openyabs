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
package org.openyabs.kurzfristig.export;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.HealthInsuranceType;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.TaxMode;

/**
 * Hand-over report for the manual entry in the SV-Meldeportal (DEÜV
 * registrations and contribution statement for the Minijob-Zentrale) and in
 * Mein ELSTER (Lohnsteuer-Anmeldung). YaBS transmits nothing itself, so it
 * needs no system examination: the report lists the
 * exact values to be entered.
 */
public final class PortalHandoverReport {

    /**
     * Betriebsnummer of the Minijob-Zentrale (Knappschaft-Bahn-See), receiver
     * of registrations and contribution statements of short-term employees
     */
    public static final String MINIJOB_ZENTRALE = "98000006";
    public static final String PERSON_GROUP = "110";
    public static final String CONTRIBUTION_GROUP = "0000";

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * An employee with a contract and (if calculated) the run of the month.
     */
    public record Item(Employee employee, Contract contract, PayrollRun run) {

    }

    /**
     * A DEÜV registration to be made.
     *
     * @param employee who
     * @param contract the contract
     * @param reasonCode Abgabegrund (20, 10, 30, 40)
     * @param reasonText German description
     * @param from employment from
     * @param to employment to (empty for 10, 20)
     * @param deadline the date by which it must be made
     */
    public record Registration(Employee employee, Contract contract, String reasonCode, String reasonText,
            LocalDate from, LocalDate to, String deadline) {

    }

    /**
     * Contribution statement (Beitragsnachweis) for the Minijob-Zentrale.
     */
    public record ContributionStatement(BigDecimal u1, BigDecimal u2, BigDecimal u3, LocalDate submitBy, LocalDate dueDate) {

        public BigDecimal total() {
            return u1.add(u2).add(u3);
        }
    }

    /**
     * Values of the Lohnsteuer-Anmeldung (Kennzahlen of the form).
     */
    public record WageTaxStatement(int kz86Employees, BigDecimal kz42WithheldTax, BigDecimal kz41FlatTax, BigDecimal kz49Soli,
            BigDecimal kz47FlatChurchTax, BigDecimal kz61Protestant, BigDecimal kz62Catholic, BigDecimal otherChurchTax, LocalDate dueDate) {

        public BigDecimal total() {
            return kz42WithheldTax.add(kz41FlatTax).add(kz49Soli).add(kz47FlatChurchTax).add(kz61Protestant).add(kz62Catholic).add(otherChurchTax);
        }
    }

    public final int year;
    public final int month;
    public final EmployerSettings employer;
    public final List<Registration> registrations = new ArrayList<>();
    public final List<Item> items;
    public final List<String> notes = new ArrayList<>();
    public final ContributionStatement contributions;
    public final WageTaxStatement wageTax;

    private PortalHandoverReport(int year, int month, EmployerSettings employer, List<Item> items,
            ContributionStatement contributions, WageTaxStatement wageTax) {
        this.year = year;
        this.month = month;
        this.employer = employer;
        this.items = items;
        this.contributions = contributions;
        this.wageTax = wageTax;
    }

    /**
     * Builds the report of a month.
     *
     * @param year the year
     * @param month the month
     * @param items contracts active in the month with their runs
     * @param s the employer
     * @return the report
     */
    public static PortalHandoverReport build(int year, int month, List<Item> items, EmployerSettings s) {
        LocalDate ps = LocalDate.of(year, month, 1);
        LocalDate pe = ps.withDayOfMonth(ps.lengthOfMonth());
        BigDecimal u1 = BigDecimal.ZERO;
        BigDecimal u2 = BigDecimal.ZERO;
        BigDecimal u3 = BigDecimal.ZERO;
        BigDecimal kz42 = BigDecimal.ZERO;
        BigDecimal kz41 = BigDecimal.ZERO;
        BigDecimal kz49 = BigDecimal.ZERO;
        BigDecimal kz47 = BigDecimal.ZERO;
        BigDecimal kz61 = BigDecimal.ZERO;
        BigDecimal kz62 = BigDecimal.ZERO;
        BigDecimal other = BigDecimal.ZERO;
        Set<Long> employees = new HashSet<>();
        List<String> notes = new ArrayList<>();
        for (Item it : items) {
            PayrollRun r = it.run();
            if (r == null) {
                notes.add("Für " + it.employee().fullName() + " (" + it.contract() + ") gibt es noch keine Abrechnung " + String.format("%02d/%d", month, year) + ".");
                continue;
            }
            if (!r.isLocked()) {
                notes.add("Die Abrechnung von " + it.employee().fullName() + " " + r.periodLabel() + " ist noch nicht festgeschrieben – Werte vorläufig.");
            }
            employees.add(r.employeeId);
            u1 = u1.add(r.u1Amount);
            u2 = u2.add(r.u2Amount);
            u3 = u3.add(r.u3Amount);
            kz49 = kz49.add(r.soliAmount);
            if (r.taxModeUsed == TaxMode.FLAT_25_PERCENT) {
                kz41 = kz41.add(r.lohnsteuerAmount);
                if (s.simplifiedChurchTax()) {
                    kz47 = kz47.add(r.kirchensteuerAmount);
                    continue;
                }
            } else {
                kz42 = kz42.add(r.lohnsteuerAmount);
            }
            String den = it.employee().churchDenomination == null ? "" : it.employee().churchDenomination.trim().toLowerCase(Locale.ROOT);
            if (den.equals("ev") || den.equals("lt") || den.equals("rf") || den.equals("fr")) {
                kz61 = kz61.add(r.kirchensteuerAmount);
            } else if (den.equals("rk")) {
                kz62 = kz62.add(r.kirchensteuerAmount);
            } else {
                other = other.add(r.kirchensteuerAmount);
            }
        }
        if (other.signum() > 0) {
            notes.add("Kirchensteuer anderer Religionsgemeinschaften (" + Money.de(other) + " EUR): in der Lohnsteuer-Anmeldung der jeweiligen Kennzahl zuordnen.");
        }
        ContributionStatement cs = new ContributionStatement(u1, u2, u3,
                BankDays.nthLastBankDay(year, month, 5), BankDays.nthLastBankDay(year, month, 3));
        LocalDate lstDue = pe.plusDays(10);
        WageTaxStatement wt = new WageTaxStatement(employees.size(), kz42, kz41, kz49, kz47, kz61, kz62, other, lstDue);
        PortalHandoverReport rep = new PortalHandoverReport(year, month, s, items, cs, wt);
        rep.notes.addAll(notes);

        for (Item it : items) {
            Contract c = it.contract();
            if (c.startDate == null || "CANCELLED".equals(c.status)) {
                continue;
            }
            boolean starts = !c.startDate.isBefore(ps) && !c.startDate.isAfter(pe);
            boolean ends = c.endDate != null && !c.endDate.isBefore(ps) && !c.endDate.isAfter(pe);
            if (starts && c.sofortmeldungRequired) {
                rep.registrations.add(new Registration(it.employee(), c, "20", "Sofortmeldung", c.startDate, null,
                        "spätestens bei Beschäftigungsaufnahme am " + D.format(c.startDate)));
            }
            if (starts && ends) {
                rep.registrations.add(new Registration(it.employee(), c, "40", "Gleichzeitige An- und Abmeldung", c.startDate, c.endDate,
                        "mit der nächsten Entgeltabrechnung, spätestens " + D.format(c.endDate.plusWeeks(6))));
            } else if (starts) {
                rep.registrations.add(new Registration(it.employee(), c, "10", "Anmeldung wegen Beginn der Beschäftigung", c.startDate, null,
                        "mit der nächsten Entgeltabrechnung, spätestens " + D.format(c.startDate.plusWeeks(6))));
            } else if (ends) {
                rep.registrations.add(new Registration(it.employee(), c, "30", "Abmeldung wegen Ende der Beschäftigung", c.startDate, c.endDate,
                        "mit der nächsten Entgeltabrechnung, spätestens " + D.format(c.endDate.plusWeeks(6))));
            }
        }
        if (s.betriebsnummer == null || s.betriebsnummer.isBlank()) {
            rep.notes.add("Die Betriebsnummer des Arbeitgebers fehlt (Einstellungen).");
        }
        if (s.taxNumber == null || s.taxNumber.isBlank()) {
            rep.notes.add("Die Steuernummer der lohnsteuerlichen Betriebsstätte fehlt (Einstellungen).");
        }
        return rep;
    }

    /**
     * @return the report as CSV (semicolon, sections; UTF-8 with BOM for
     * spreadsheet programs)
     */
    public String toCsv() {
        StringBuilder sb = new StringBuilder();
        String per = String.format("%02d/%d", month, year);
        line(sb, "Übergabebericht kurzfristig Beschäftigte", per);
        line(sb, "Arbeitgeber", employer.employerName, "Betriebsnummer", employer.betriebsnummer, "Steuernummer", employer.taxNumber);
        line(sb, "Hinweis", "YaBS ist kein Rechtsanwalt und kein Steuerberater. Werte ohne Gewähr – vor der Übermittlung prüfen.");
        sb.append("\r\n");
        line(sb, "Abschnitt", "SV-Meldeportal: DEÜV-Meldungen an die Minijob-Zentrale (Betriebsnummer " + MINIJOB_ZENTRALE + ")");
        line(sb, "Abgabegrund", "Bezeichnung", "Personalnummer", "Familienname", "Vorname", "Geburtsdatum", "Versicherungsnummer", "Steuer-ID",
                "Staatsangehörigkeit", "Anschrift", "Personengruppe", "Beitragsgruppe", "Beschäftigung von", "Beschäftigung bis",
                "Beitragspflichtiges Entgelt", "Krankenversicherung", "Krankenkasse", "Frist");
        for (Registration r : registrations) {
            Employee e = r.employee();
            line(sb, r.reasonCode(), r.reasonText(), e.personnelNumber, e.lastName, e.firstName, d(e.birthDate),
                    e.svNumber.isBlank() ? "(fehlt – Geburtsdaten melden)" : e.svNumber, e.taxId, e.nationality,
                    e.street + ", " + e.zip + " " + e.city, PERSON_GROUP, CONTRIBUTION_GROUP, d(r.from()), d(r.to()),
                    "0,00", e.healthInsuranceType == HealthInsuranceType.PRIVATE ? "2 = privat / nicht gesetzlich" : "1 = gesetzlich",
                    e.healthInsurer, r.deadline());
        }
        sb.append("\r\n");
        line(sb, "Abschnitt", "SV-Meldeportal: Beitragsnachweis Minijob-Zentrale " + MINIJOB_ZENTRALE + " (Rechtskreis West/Ost einheitlich)");
        line(sb, "Beitragsgruppe / Position", "Betrag EUR");
        line(sb, "Beiträge KV / RV / AV / PV (kurzfristig beitragsfrei, Beitragsgruppe 0000)", "0,00");
        line(sb, "Umlage U1 (Krankheit)", Money.csv(contributions.u1()));
        line(sb, "Umlage U2 (Mutterschaft)", Money.csv(contributions.u2()));
        line(sb, "Insolvenzgeldumlage U3", Money.csv(contributions.u3()));
        line(sb, "Summe", Money.csv(contributions.total()));
        line(sb, "Beitragsnachweis übermitteln bis (Beginn des Tages)", d(contributions.submitBy()));
        line(sb, "Fällig am (drittletzter Bankarbeitstag)", d(contributions.dueDate()));
        sb.append("\r\n");
        line(sb, "Abschnitt", "Mein ELSTER: Lohnsteuer-Anmeldung " + per);
        line(sb, "Kennzahl", "Bezeichnung", "Betrag EUR");
        line(sb, "86", "Zahl der Arbeitnehmer", String.valueOf(wageTax.kz86Employees()));
        line(sb, "42", "Summe der einzubehaltenden Lohnsteuer (ELStAM)", Money.csv(wageTax.kz42WithheldTax()));
        line(sb, "41", "Summe der pauschalen Lohnsteuer (Aushilfen)", Money.csv(wageTax.kz41FlatTax()));
        line(sb, "49", "Solidaritätszuschlag", Money.csv(wageTax.kz49Soli()));
        line(sb, "47", "Pauschale Kirchensteuer im vereinfachten Verfahren", Money.csv(wageTax.kz47FlatChurchTax()));
        line(sb, "61", "Evangelische Kirchensteuer", Money.csv(wageTax.kz61Protestant()));
        line(sb, "62", "Römisch-katholische Kirchensteuer", Money.csv(wageTax.kz62Catholic()));
        line(sb, "", "Kirchensteuer übrige Religionsgemeinschaften (Kennzahl gemäß Formular)", Money.csv(wageTax.otherChurchTax()));
        line(sb, "", "Summe", Money.csv(wageTax.total()));
        line(sb, "", "Abgabe und Zahlung bei monatlichem Anmeldungszeitraum bis", d(wageTax.dueDate()));
        if (!notes.isEmpty()) {
            sb.append("\r\n");
            line(sb, "Hinweise");
            for (String n : notes) {
                line(sb, n);
            }
        }
        sb.append("\r\n");
        line(sb, "Hinweis", "Die Werte werden manuell im SV-Meldeportal und in Mein ELSTER erfasst; die Kennzahlen bitte mit dem aktuellen Formular abgleichen.");
        return sb.toString();
    }

    public byte[] toCsvBytes() {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = toCsv().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return out;
    }

    public String fileName() {
        return String.format("Uebergabe_SV-Meldeportal_ELSTER_%d-%02d.csv", year, month);
    }

    private static String d(LocalDate x) {
        return x == null ? "" : D.format(x);
    }

    private static void line(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                sb.append(';');
            }
            String c = cells[i] == null ? "" : cells[i];
            if (c.contains(";") || c.contains("\"") || c.contains("\n")) {
                c = "\"" + c.replace("\"", "\"\"") + "\"";
            }
            sb.append(c);
        }
        sb.append("\r\n");
    }
}
