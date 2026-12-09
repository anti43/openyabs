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
package org.openyabs.kurzfristig.docs;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLog;

/**
 * Builds the values of the template placeholders (English keys, German
 * formatted values) for the three document templates and for the YaBS
 * template export of contacts.
 */
public final class TemplateFields {

    public static final String TEMPLATE_PAYSLIP = "payslip_short_term";
    public static final String TEMPLATE_TIMESHEET = "timesheet_milog";
    public static final String TEMPLATE_QUESTIONNAIRE = "onboarding_questionnaire";
    public static final String TEMPLATE_PAYROLL_ACCOUNT = "payroll_account";
    public static final List<String> TEMPLATES = List.of(TEMPLATE_PAYSLIP, TEMPLATE_TIMESHEET, TEMPLATE_QUESTIONNAIRE, TEMPLATE_PAYROLL_ACCOUNT);

    /**
     * Personengruppenschlüssel of short-term employees
     */
    public static final String PERSON_GROUP_SHORT_TERM = "110";
    /**
     * Beitragsgruppenschlüssel KV/RV/AV/PV: all free
     */
    public static final String CONTRIBUTION_GROUP_FREE = "0000";

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter T = DateTimeFormatter.ofPattern("HH:mm");

    private TemplateFields() {
    }

    public static String date(LocalDate d) {
        return d == null ? "" : D.format(d);
    }

    public static String yesNo(boolean b) {
        return b ? "Ja" : "Nein";
    }

    public static Map<String, Object> employer(EmployerSettings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employer.name", s.employerName);
        m.put("employer.street", s.employerStreet);
        m.put("employer.zip", s.employerZip);
        m.put("employer.city", s.employerCity);
        m.put("employer.betriebsnummer", s.betriebsnummer);
        m.put("employer.taxNumber", s.taxNumber);
        return m;
    }

    public static Map<String, Object> employee(Employee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employee.personnelNumber", e.personnelNumber);
        m.put("employee.firstName", e.firstName);
        m.put("employee.lastName", e.lastName);
        m.put("employee.fullName", (e.lastName + ", " + e.firstName).replaceAll("^, |, $", ""));
        m.put("employee.birthName", e.birthName);
        m.put("employee.birthDate", date(e.birthDate));
        m.put("employee.birthPlace", e.birthPlace);
        m.put("employee.nationality", e.nationality);
        m.put("employee.gender", e.gender);
        m.put("employee.street", e.street);
        m.put("employee.zip", e.zip);
        m.put("employee.city", e.city);
        m.put("employee.taxId", e.taxId);
        m.put("employee.svNumber", e.svNumber);
        m.put("employee.iban", formatIban(e.iban));
        m.put("employee.bic", e.bic);
        m.put("employee.accountHolder", e.accountHolder == null || e.accountHolder.isBlank() ? e.fullName() : e.accountHolder);
        m.put("employee.statusGroup", e.statusGroup.label());
        m.put("employee.berufsmaessig", yesNo(e.berufsmaessig));
        m.put("employee.churchTaxLiable", yesNo(e.churchTaxLiable));
        m.put("employee.churchDenomination", e.churchDenomination == null || e.churchDenomination.isBlank() ? "–" : e.churchDenomination);
        m.put("employee.under18NoTraining", yesNo(e.under18NoTraining));
        m.put("employee.healthInsuranceType", e.healthInsuranceType.label());
        m.put("employee.healthInsurer", e.healthInsurer);
        m.put("employee.priorEmploymentYear", String.valueOf(e.priorEmploymentYear));
        m.put("employee.priorDaysOtherEmployers", String.valueOf(e.priorDaysOtherEmployers));
        m.put("employee.priorMonthsOtherEmployers", Money.nz(e.priorMonthsOtherEmployers).stripTrailingZeros().toPlainString().replace('.', ','));
        return m;
    }

    public static Map<String, Object> contract(Contract c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("contract.number", c.contractNumber);
        m.put("contract.type", c.contractType.label());
        m.put("contract.startDate", date(c.startDate));
        m.put("contract.endDate", c.endDate == null ? "offen" : date(c.endDate));
        m.put("contract.hourlyWage", Money.de(c.agreedHourlyWage) + " EUR");
        m.put("contract.jobDescription", c.jobDescription);
        m.put("contract.daysPerWeek", String.valueOf(c.daysPerWeek));
        return m;
    }

    /**
     * Fields of the payslip (Entgeltabrechnung).
     */
    public static Map<String, Object> payslip(EmployerSettings s, Employee e, Contract c, PayrollRun r, LocalDate issued) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.putAll(employer(s));
        m.putAll(employee(e));
        m.putAll(contract(c));
        m.put("payroll.periodStart", date(r.periodStart));
        m.put("payroll.periodEnd", date(r.periodEnd));
        m.put("payroll.periodLabel", r.periodLabel());
        m.put("payroll.daysWorked", String.valueOf(r.totalDaysWorked));
        m.put("payroll.totalHours", Money.de(r.totalHours));
        m.put("payroll.hourlyRate", Money.de(c.agreedHourlyWage) + " EUR");
        m.put("payroll.grossAmount", Money.de(r.grossWage));
        m.put("payroll.taxMode", r.taxModeUsed.label());
        m.put("payroll.lohnsteuer", Money.de(r.lohnsteuerAmount));
        m.put("payroll.soli", Money.de(r.soliAmount));
        m.put("payroll.kirchensteuer", Money.de(r.kirchensteuerAmount));
        m.put("payroll.totalTax", Money.de(r.totalTax()));
        boolean employer = r.taxModeUsed == TaxMode.FLAT_25_PERCENT && r.taxBorneByEmployer;
        m.put("payroll.taxBorneBy", employer ? "Arbeitgeber (keine Abzüge beim Arbeitnehmer)" : "Arbeitnehmer (Abzug vom Bruttoentgelt)");
        m.put("payroll.employeeDeductions", Money.de(employer ? BigDecimal.ZERO : r.totalTax()));
        m.put("payroll.kvAmount", Money.de(r.kvAmount));
        m.put("payroll.rvAmount", Money.de(r.rvAmount));
        m.put("payroll.avAmount", Money.de(r.avAmount));
        m.put("payroll.pvAmount", Money.de(r.pvAmount));
        m.put("payroll.personGroupKey", PERSON_GROUP_SHORT_TERM);
        m.put("payroll.contributionGroupKey", CONTRIBUTION_GROUP_FREE);
        m.put("payroll.u1Amount", Money.de(r.u1Amount));
        m.put("payroll.u2Amount", Money.de(r.u2Amount));
        m.put("payroll.u3Amount", Money.de(r.u3Amount));
        m.put("payroll.leviesNote", "Kurzfristige Beschäftigung: kranken-, pflege-, renten- und arbeitslosenversicherungsfrei. "
                + "Die Umlagen U1/U2 und die Insolvenzgeldumlage trägt allein der Arbeitgeber (" + Money.de(r.totalUmlagen()) + " EUR); sie mindern den Auszahlungsbetrag nicht.");
        m.put("payroll.netPayout", Money.de(r.netPayout));
        m.put("payroll.paymentIban", formatIban(e.iban));
        m.put("payroll.issueDate", date(issued));
        m.put("payroll.documentId", "KB-" + r.periodYear + String.format("%02d", r.periodMonth) + "-" + r.employeeId + "-" + r.contractId
                + (r.contentHash == null || r.contentHash.isBlank() ? " (Entwurf)" : " / " + r.contentHash.substring(0, 12)));
        return m;
    }

    /**
     * Fields of the time sheet.
     */
    public static Map<String, Object> timesheet(EmployerSettings s, Employee e, Contract c, PayrollRun r,
            List<WorkLog> logs, BigDecimal minWage, LocalDate issued) {
        Map<String, Object> m = payslip(s, e, c, r, issued);
        BigDecimal h = BigDecimal.ZERO;
        BigDecimal g = BigDecimal.ZERO;
        for (WorkLog w : logs) {
            h = h.add(Money.nz(w.netHours));
            g = g.add(Money.nz(w.grossDayWage));
        }
        m.put("timesheet.totalHours", Money.de(h));
        m.put("timesheet.totalGross", Money.de(g));
        m.put("timesheet.minWage", Money.de(minWage) + " EUR");
        return m;
    }

    public static List<Map<String, ?>> workLogRows(List<WorkLog> logs) {
        List<Map<String, ?>> rows = new ArrayList<>();
        for (WorkLog w : logs) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("date", date(w.workDate));
            r.put("weekday", w.workDate == null ? "" : w.workDate.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.GERMANY));
            r.put("start", w.startTime == null ? "" : T.format(w.startTime));
            r.put("end", w.endTime == null ? "" : T.format(w.endTime));
            r.put("breakMinutes", String.valueOf(w.breakMinutes));
            r.put("netHours", Money.de(w.netHours));
            r.put("rate", Money.de(w.hourlyRateApplied));
            r.put("gross", Money.de(w.grossDayWage));
            rows.add(r);
        }
        return rows;
    }

    /**
     * Fields of the Personalfragebogen.
     */
    public static Map<String, Object> questionnaire(EmployerSettings s, Employee e, Contract c, LocalDate issued) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.putAll(employer(s));
        m.putAll(employee(e));
        if (c != null) {
            m.putAll(contract(c));
        } else {
            for (String k : List.of("contract.number", "contract.type", "contract.startDate", "contract.endDate", "contract.hourlyWage",
                    "contract.jobDescription", "contract.daysPerWeek")) {
                m.put(k, "");
            }
        }
        m.put("payroll.issueDate", date(issued));
        m.put("questionnaire.year", String.valueOf(e.priorEmploymentYear));
        return m;
    }

    /**
     * Fields of the annual payroll account (Lohnkonto) of an employee: the
     * locked runs of the year, one row per run.
     *
     * @param runs the locked runs of the year, in order
     * @param contracts the contracts of the employee (for the numbers)
     * @param workingDaysInYear days worked in the year incl. prior employment
     */
    public static Map<String, Object> payrollAccount(EmployerSettings s, Employee e, int year, List<PayrollRun> runs,
            int workingDaysInYear, LocalDate issued) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.putAll(employer(s));
        m.putAll(employee(e));
        m.put("payroll.personGroupKey", PERSON_GROUP_SHORT_TERM);
        m.put("payroll.contributionGroupKey", CONTRIBUTION_GROUP_FREE);
        m.put("payroll.issueDate", date(issued));
        int days = 0;
        BigDecimal hours = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal lst = BigDecimal.ZERO;
        BigDecimal soli = BigDecimal.ZERO;
        BigDecimal kist = BigDecimal.ZERO;
        BigDecimal levies = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        StringBuilder hashes = new StringBuilder();
        for (PayrollRun r : runs) {
            days += r.totalDaysWorked;
            hours = hours.add(Money.nz(r.totalHours));
            gross = gross.add(r.grossWage);
            lst = lst.add(r.lohnsteuerAmount);
            soli = soli.add(r.soliAmount);
            kist = kist.add(r.kirchensteuerAmount);
            levies = levies.add(r.totalUmlagen());
            net = net.add(r.netPayout);
            hashes.append(r.contentHash == null ? "" : r.contentHash);
        }
        m.put("account.year", String.valueOf(year));
        m.put("account.workingDaysInYear", String.valueOf(workingDaysInYear));
        m.put("account.totalDays", String.valueOf(days));
        m.put("account.totalHours", Money.de(hours));
        m.put("account.totalGross", Money.de(gross));
        m.put("account.totalLohnsteuer", Money.de(lst));
        m.put("account.totalSoli", Money.de(soli));
        m.put("account.totalKirchensteuer", Money.de(kist));
        m.put("account.totalLevies", Money.de(levies));
        m.put("account.totalNetPayout", Money.de(net));
        m.put("account.documentId", "LK-" + year + "-" + e.id + " / " + sha256(hashes.toString()).substring(0, 12));
        return m;
    }

    public static List<Map<String, ?>> accountRows(List<PayrollRun> runs, List<Contract> contracts) {
        List<Map<String, ?>> rows = new ArrayList<>();
        for (PayrollRun r : runs) {
            String number = "";
            for (Contract c : contracts) {
                if (c.id == r.contractId) {
                    number = c.contractNumber;
                }
            }
            boolean employer = r.taxModeUsed == TaxMode.FLAT_25_PERCENT && r.taxBorneByEmployer;
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("month", r.periodLabel());
            x.put("contract", number);
            x.put("days", String.valueOf(r.totalDaysWorked));
            x.put("hours", Money.de(r.totalHours));
            x.put("gross", Money.de(r.grossWage));
            x.put("taxMode", r.taxModeUsed == TaxMode.FLAT_25_PERCENT ? "pauschal" : "ELStAM");
            x.put("lohnsteuer", Money.de(r.lohnsteuerAmount));
            x.put("soli", Money.de(r.soliAmount));
            x.put("kirchensteuer", Money.de(r.kirchensteuerAmount));
            x.put("taxBorneBy", employer ? "Arbeitgeber" : "Arbeitnehmer");
            x.put("levies", Money.de(r.totalUmlagen()));
            x.put("netPayout", Money.de(r.netPayout));
            rows.add(x);
        }
        return rows;
    }

    private static String sha256(String s) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String formatIban(String iban) {
        String s = iban == null ? "" : iban.replace(" ", "").toUpperCase(Locale.ROOT);
        return s.replaceAll("(.{4})(?!$)", "$1 ");
    }

    public static String now() {
        return DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").format(LocalDateTime.now());
    }
}
