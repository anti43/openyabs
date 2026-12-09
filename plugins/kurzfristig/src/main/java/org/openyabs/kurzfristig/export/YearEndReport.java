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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.TaxMode;

/**
 * Year-end values for manual entry: the annual accident insurance report per
 * employee (UV-Jahresmeldung) and the wage totals for the digital wage
 * statement to the Berufsgenossenschaft (Lohnnachweis), both entered in the
 * SV-Meldeportal; the values of the electronic wage tax certificate for
 * employees taxed individually (Mein ELSTER); a cross-check of the twelve
 * monthly wage tax returns and contribution statements; the working days per
 * employee against the 70-day limit. Only locked runs are counted.
 */
public final class YearEndReport {

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * An employee with the contracts, the runs of the year and the days
     * worked for this employer.
     */
    public record EmployeeYear(Employee employee, List<Contract> contracts, List<PayrollRun> runs, int workingDays) {

    }

    /**
     * One annual UV report (Abgabegrund 92) per employee and hazard tariff
     * position.
     */
    public record UvLine(Employee employee, LocalDate from, LocalDate to, String hazardClass, BigDecimal pay, BigDecimal hours) {

    }

    /**
     * Totals per hazard tariff position for the digital wage statement.
     */
    public record WageStatementLine(String hazardClass, BigDecimal pay, BigDecimal hours, int persons) {

    }

    /**
     * Values of the electronic wage tax certificate (only for wages taxed
     * individually; wages taxed at the flat rate are not certified).
     */
    public record TaxCertificate(Employee employee, LocalDate from, LocalDate to, BigDecimal gross, BigDecimal lohnsteuer,
            BigDecimal soli, BigDecimal churchTax) {

    }

    /**
     * Sums of one month from the locked runs.
     */
    public record MonthLine(int month, BigDecimal gross, BigDecimal kz42, BigDecimal kz41, BigDecimal kz49, BigDecimal churchTax,
            BigDecimal u1, BigDecimal u2, BigDecimal u3, int lockedRuns, int openRuns) {

        public BigDecimal taxTotal() {
            return kz42.add(kz41).add(kz49).add(churchTax);
        }
    }

    /**
     * Working days against the limit.
     */
    public record DayLine(Employee employee, int ownDays, int priorDays, int limit) {

        public int total() {
            return ownDays + priorDays;
        }
    }

    public final int year;
    public final EmployerSettings employer;
    public final List<UvLine> uv = new ArrayList<>();
    public final List<WageStatementLine> wageStatement = new ArrayList<>();
    public final List<TaxCertificate> taxCertificates = new ArrayList<>();
    public final List<MonthLine> months = new ArrayList<>();
    public final List<DayLine> days = new ArrayList<>();
    public final List<String> notes = new ArrayList<>();

    private YearEndReport(int year, EmployerSettings employer) {
        this.year = year;
        this.employer = employer;
    }

    /**
     * @return the deadline of the UV-Jahresmeldung and of the digital wage
     * statement (16 February of the following year)
     */
    public LocalDate uvDeadline() {
        return LocalDate.of(year + 1, 2, 16);
    }

    /**
     * @return the deadline of the electronic wage tax certificate (last day of
     * February of the following year)
     */
    public LocalDate certificateDeadline() {
        LocalDate f = LocalDate.of(year + 1, 2, 1);
        return f.withDayOfMonth(f.lengthOfMonth());
    }

    /**
     * Builds the report.
     *
     * @param year the year
     * @param employees the employees with their runs of the year
     * @param s the employer
     * @param maxWorkingDays the limit of working days (70)
     * @return the report
     */
    public static YearEndReport build(int year, List<EmployeeYear> employees, EmployerSettings s, int maxWorkingDays) {
        YearEndReport rep = new YearEndReport(year, s);
        LocalDate ys = LocalDate.of(year, 1, 1);
        LocalDate ye = LocalDate.of(year, 12, 31);
        BigDecimal[][] m = new BigDecimal[13][8];
        int[][] counts = new int[13][2];
        for (BigDecimal[] row : m) {
            java.util.Arrays.fill(row, BigDecimal.ZERO);
        }
        Map<String, BigDecimal[]> perClass = new TreeMap<>();
        Map<String, java.util.Set<Long>> personsPerClass = new TreeMap<>();
        boolean missingClass = false;
        for (EmployeeYear ey : employees) {
            Employee e = ey.employee();
            Map<String, LocalDate[]> range = new TreeMap<>();
            Map<String, BigDecimal[]> sums = new TreeMap<>();
            BigDecimal certGross = BigDecimal.ZERO;
            BigDecimal certLst = BigDecimal.ZERO;
            BigDecimal certSoli = BigDecimal.ZERO;
            BigDecimal certChurch = BigDecimal.ZERO;
            LocalDate certFrom = null;
            LocalDate certTo = null;
            for (PayrollRun r : ey.runs()) {
                if (r.periodYear != year) {
                    continue;
                }
                if (!r.isLocked()) {
                    counts[r.periodMonth][1]++;
                    rep.notes.add("Die Abrechnung " + r.periodLabel() + " von " + e.fullName() + " ist nicht festgeschrieben und fehlt in den Jahreswerten.");
                    continue;
                }
                counts[r.periodMonth][0]++;
                BigDecimal[] mm = m[r.periodMonth];
                mm[0] = mm[0].add(r.grossWage);
                if (r.taxModeUsed == TaxMode.FLAT_25_PERCENT) {
                    mm[2] = mm[2].add(r.lohnsteuerAmount);
                } else {
                    mm[1] = mm[1].add(r.lohnsteuerAmount);
                }
                mm[3] = mm[3].add(r.soliAmount);
                mm[4] = mm[4].add(r.kirchensteuerAmount);
                mm[5] = mm[5].add(r.u1Amount);
                mm[6] = mm[6].add(r.u2Amount);
                mm[7] = mm[7].add(r.u3Amount);

                Contract c = contract(ey.contracts(), r.contractId);
                String cls = c == null || c.bgHazardClass == null ? "" : c.bgHazardClass.trim();
                if (cls.isEmpty()) {
                    missingClass = true;
                }
                LocalDate from = max(ys, max(r.periodStart, c == null ? null : c.startDate));
                LocalDate to = min(ye, min(r.periodEnd, c == null ? null : c.endDate));
                range.merge(cls, new LocalDate[]{from, to}, (a, b) -> new LocalDate[]{min(a[0], b[0]), max(a[1], b[1])});
                sums.merge(cls, new BigDecimal[]{r.grossWage, Money.nz(r.totalHours)}, (a, b) -> new BigDecimal[]{a[0].add(b[0]), a[1].add(b[1])});

                if (r.taxModeUsed == TaxMode.INDIVIDUAL_ELSTAM) {
                    certGross = certGross.add(r.grossWage);
                    certLst = certLst.add(r.lohnsteuerAmount);
                    certSoli = certSoli.add(r.soliAmount);
                    certChurch = certChurch.add(r.kirchensteuerAmount);
                    certFrom = min(certFrom, from);
                    certTo = max(certTo, to);
                }
            }
            for (Map.Entry<String, BigDecimal[]> x : sums.entrySet()) {
                LocalDate[] rg = range.get(x.getKey());
                rep.uv.add(new UvLine(e, rg[0], rg[1], x.getKey(), x.getValue()[0], x.getValue()[1]));
                perClass.merge(x.getKey(), x.getValue().clone(), (a, b) -> new BigDecimal[]{a[0].add(b[0]), a[1].add(b[1])});
                personsPerClass.computeIfAbsent(x.getKey(), k -> new java.util.HashSet<>()).add(e.id);
            }
            if (certFrom != null) {
                rep.taxCertificates.add(new TaxCertificate(e, certFrom, certTo, certGross, certLst, certSoli, certChurch));
            }
            if (!sums.isEmpty() || ey.workingDays() > 0) {
                rep.days.add(new DayLine(e, ey.workingDays(), e.priorDaysFor(year), maxWorkingDays));
            }
        }
        for (Map.Entry<String, BigDecimal[]> x : perClass.entrySet()) {
            rep.wageStatement.add(new WageStatementLine(x.getKey(), x.getValue()[0], x.getValue()[1], personsPerClass.get(x.getKey()).size()));
        }
        for (int i = 1; i <= 12; i++) {
            BigDecimal[] mm = m[i];
            rep.months.add(new MonthLine(i, mm[0], mm[1], mm[2], mm[3], mm[4], mm[5], mm[6], mm[7], counts[i][0], counts[i][1]));
        }
        if (missingClass) {
            rep.notes.add("Bei mindestens einem Vertrag fehlt die Gefahrtarifstelle der Berufsgenossenschaft (Vertrag bearbeiten).");
        }
        if (blank(s.uvCarrierBetriebsnummer) || blank(s.uvMembershipNumber)) {
            rep.notes.add("Betriebsnummer der Berufsgenossenschaft und Mitglieds-/Unternehmernummer fehlen (Einstellungen).");
        }
        if (blank(s.betriebsnummer)) {
            rep.notes.add("Die Betriebsnummer des Arbeitgebers fehlt (Einstellungen).");
        }
        for (DayLine d : rep.days) {
            if (d.total() > d.limit()) {
                rep.notes.add(d.employee().fullName() + ": " + d.total() + " Arbeitstage im Jahr – mehr als " + d.limit() + ". Bitte die Beurteilung als kurzfristige Beschäftigung prüfen.");
            }
        }
        return rep;
    }

    private static Contract contract(List<Contract> l, long id) {
        for (Contract c : l) {
            if (c.id == id) {
                return c;
            }
        }
        return null;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a == null ? b : b == null ? a : a.isBefore(b) ? a : b;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a == null ? b : b == null ? a : a.isAfter(b) ? a : b;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    public BigDecimal totalGross() {
        return months.stream().map(MonthLine::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * @return the report as CSV (semicolon, sections; UTF-8 with BOM)
     */
    public String toCsv() {
        StringBuilder sb = new StringBuilder();
        line(sb, "Jahresabschluss kurzfristig Beschäftigte", String.valueOf(year));
        line(sb, "Arbeitgeber", employer.employerName, "Betriebsnummer", employer.betriebsnummer, "Steuernummer", employer.taxNumber);
        line(sb, "Berufsgenossenschaft", "Betriebsnummer", employer.uvCarrierBetriebsnummer, "Mitglieds-/Unternehmernummer", employer.uvMembershipNumber);
        sb.append("\r\n");
        line(sb, "Abschnitt", "SV-Meldeportal: UV-Jahresmeldung (Abgabegrund 92) je Beschäftigte(r), bis " + D.format(uvDeadline()));
        line(sb, "Personalnummer", "Familienname", "Vorname", "Versicherungsnummer", "Personengruppe", "Beschäftigung von", "bis",
                "Gefahrtarifstelle", "UV-Entgelt", "Arbeitsstunden");
        for (UvLine u : uv) {
            Employee e = u.employee();
            line(sb, e.personnelNumber, e.lastName, e.firstName, e.svNumber, "110", d(u.from()), d(u.to()), u.hazardClass(),
                    Money.csv(u.pay()), Money.csv(u.hours()));
        }
        sb.append("\r\n");
        line(sb, "Abschnitt", "SV-Meldeportal: Digitaler Lohnnachweis an die Berufsgenossenschaft, bis " + D.format(uvDeadline()));
        line(sb, "Gefahrtarifstelle", "Arbeitsentgelt", "Arbeitsstunden", "Anzahl Beschäftigte");
        for (WageStatementLine w : wageStatement) {
            line(sb, w.hazardClass(), Money.csv(w.pay()), Money.csv(w.hours()), String.valueOf(w.persons()));
        }
        sb.append("\r\n");
        line(sb, "Abschnitt", "Mein ELSTER: Lohnsteuerbescheinigung (nur individuell besteuerte Löhne), bis " + D.format(certificateDeadline()));
        if (taxCertificates.isEmpty()) {
            line(sb, "Keine – pauschal besteuerte Löhne werden nicht bescheinigt.");
        } else {
            line(sb, "Personalnummer", "Familienname", "Vorname", "Steuer-ID", "Zeitraum von", "bis", "Bruttoarbeitslohn", "Lohnsteuer",
                    "Solidaritätszuschlag", "Kirchensteuer", "Konfession");
            for (TaxCertificate t : taxCertificates) {
                Employee e = t.employee();
                line(sb, e.personnelNumber, e.lastName, e.firstName, e.taxId, d(t.from()), d(t.to()), Money.csv(t.gross()),
                        Money.csv(t.lohnsteuer()), Money.csv(t.soli()), Money.csv(t.churchTax()), e.churchDenomination);
            }
        }
        sb.append("\r\n");
        line(sb, "Abschnitt", "Abgleich der Monate (Lohnsteuer-Anmeldungen und Beitragsnachweise)");
        line(sb, "Monat", "Brutto", "Lohnsteuer individuell (Kz. 42)", "Pauschale Lohnsteuer (Kz. 41)", "Solidaritätszuschlag (Kz. 49)",
                "Kirchensteuer", "Steuern gesamt", "U1", "U2", "U3", "festgeschrieben", "offen");
        for (MonthLine x : months) {
            line(sb, String.format("%02d/%d", x.month(), year), Money.csv(x.gross()), Money.csv(x.kz42()), Money.csv(x.kz41()), Money.csv(x.kz49()),
                    Money.csv(x.churchTax()), Money.csv(x.taxTotal()), Money.csv(x.u1()), Money.csv(x.u2()), Money.csv(x.u3()),
                    String.valueOf(x.lockedRuns()), String.valueOf(x.openRuns()));
        }
        sb.append("\r\n");
        line(sb, "Abschnitt", "Arbeitstage im Kalenderjahr");
        line(sb, "Personalnummer", "Name", "bei uns", "Vorbeschäftigungen", "gesamt", "Grenze");
        for (DayLine x : days) {
            line(sb, x.employee().personnelNumber, x.employee().fullName(), String.valueOf(x.ownDays()), String.valueOf(x.priorDays()),
                    String.valueOf(x.total()), String.valueOf(x.limit()));
        }
        if (!notes.isEmpty()) {
            sb.append("\r\n");
            line(sb, "Hinweise");
            for (String n : notes) {
                line(sb, n);
            }
        }
        sb.append("\r\n");
        line(sb, "Hinweis", "Die Werte werden manuell im SV-Meldeportal und in Mein ELSTER erfasst; Feldnamen bitte mit den aktuellen Formularen abgleichen.");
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
        return String.format(Locale.ROOT, "Jahresabschluss_Aushilfen_%d.csv", year);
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
