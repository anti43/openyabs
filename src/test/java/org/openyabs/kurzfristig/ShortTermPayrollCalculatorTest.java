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
package org.openyabs.kurzfristig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.openyabs.kurzfristig.calc.CheckResult;
import org.openyabs.kurzfristig.calc.FlatTaxAssessment;
import org.openyabs.kurzfristig.calc.MasterDataValidator;
import org.openyabs.kurzfristig.calc.PayrollInput;
import org.openyabs.kurzfristig.calc.PayrollResult;
import org.openyabs.kurzfristig.calc.ShortTermPayrollCalculator;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.ContractType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.StatusGroup;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.model.WorkLogStatus;
import org.openyabs.kurzfristig.rates.InMemoryStatutoryRates;

/**
 * Limits and amounts of the {@link ShortTermPayrollCalculator}: 19.00 EUR per
 * hour, 150 EUR per day, 18 connected days, 70 days / 3 months, the
 * four-weeks rule of U1, minimum wage, Berufsmäßigkeit, framework gaps.
 */
class ShortTermPayrollCalculatorTest {

    private final ShortTermPayrollCalculator calc = new ShortTermPayrollCalculator(InMemoryStatutoryRates.defaults());

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static Employee student() {
        Employee e = new Employee();
        e.id = 1;
        e.firstName = "Lena";
        e.lastName = "Muster";
        e.birthDate = LocalDate.of(2003, 5, 4);
        e.statusGroup = StatusGroup.STUDENT;
        e.priorEmploymentYear = 2026;
        return e;
    }

    private static Contract contract(LocalDate from, LocalDate to, String wage) {
        Contract c = new Contract();
        c.id = 7;
        c.employeeId = 1;
        c.startDate = from;
        c.endDate = to;
        c.agreedHourlyWage = bd(wage);
        c.taxMode = TaxMode.FLAT_25_PERCENT;
        c.daysPerWeek = 5;
        c.exceeds4Weeks = c.spansMoreThan4Weeks();
        return c;
    }

    /**
     * Approved records Monday to Friday from a day on.
     */
    private static List<WorkLog> weekdays(LocalDate from, int days, LocalTime start, LocalTime end, int pause, String rate) {
        List<WorkLog> out = new ArrayList<>();
        LocalDate d = from;
        while (out.size() < days) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                WorkLog w = new WorkLog(d, start, end, pause, bd(rate));
                w.status = WorkLogStatus.APPROVED;
                out.add(w);
            }
            d = d.plusDays(1);
        }
        return out;
    }

    private PayrollInput input(Employee e, Contract c, List<WorkLog> logs, int year, int month) {
        PayrollInput in = new PayrollInput();
        in.employee = e;
        in.contract = c;
        in.allContracts = List.of(c);
        in.periodLogs = logs;
        in.year = year;
        in.month = month;
        EmployerSettings s = new EmployerSettings();
        s.employeeCount = 5;
        s.flatChurchTaxRate = bd("0.05");
        in.employer = s;
        return in;
    }

    // ------------------------------------------------------------------ amounts

    @Test
    void flatTaxPayrollAmounts() {
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 19), "15.00");
        //10 days 08:00-16:30 with 30 minutes break = 8 h x 15 EUR = 120 EUR a day
        PayrollResult r = calc.calculate(input(student(), c, weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00"), 2026, 6));
        assertTrue(r.canLock(), r.checks.asText());
        assertEquals(TaxMode.FLAT_25_PERCENT, r.run.taxModeUsed);
        assertEquals(10, r.run.totalDaysWorked);
        assertEquals(0, bd("80.00").compareTo(r.run.totalHours));
        assertEquals(0, bd("1200.00").compareTo(r.run.grossWage));
        assertEquals(0, bd("300.00").compareTo(r.run.lohnsteuerAmount), "25 %");
        assertEquals(0, bd("16.50").compareTo(r.run.soliAmount), "5.5 % of the wage tax");
        assertEquals(0, bd("15.00").compareTo(r.run.kirchensteuerAmount), "5 % simplified procedure");
        assertEquals(0, BigDecimal.ZERO.compareTo(r.run.kvAmount));
        assertEquals(0, BigDecimal.ZERO.compareTo(r.run.rvAmount));
        assertEquals(0, BigDecimal.ZERO.compareTo(r.run.avAmount));
        assertEquals(0, BigDecimal.ZERO.compareTo(r.run.pvAmount));
        assertEquals(0, BigDecimal.ZERO.compareTo(r.run.u1Amount), "not longer than four weeks: no U1");
        assertEquals(0, bd("2.64").compareTo(r.run.u2Amount));
        assertEquals(0, bd("1.80").compareTo(r.run.u3Amount));
        assertEquals(0, bd("1200.00").compareTo(r.run.netPayout), "borne by the employer");
        assertEquals(0, bd("1535.94").compareTo(r.run.totalEmployerCost), "1200 + 331.50 + 2.64 + 1.80");
        assertTrue(r.run.ratesSnapshot.contains("min_wage_hourly=13.90"));
    }

    @Test
    void flatTaxShiftedToEmployeeReducesPayout() {
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 19), "15.00");
        c.taxBorneByEmployer = false;
        PayrollResult r = calc.calculate(input(student(), c, weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00"), 2026, 6));
        assertEquals(0, bd("868.50").compareTo(r.run.netPayout));
        assertEquals(0, bd("1204.44").compareTo(r.run.totalEmployerCost));
    }

    @Test
    void individualTaxationNeedsElstamWageTax() {
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 19), "15.00");
        c.taxMode = TaxMode.INDIVIDUAL_ELSTAM;
        Employee e = student();
        e.taxId = "86095742719";
        e.churchTaxLiable = true;
        e.churchTaxRate = bd("0.09");
        List<WorkLog> logs = weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00");
        PayrollResult missing = calc.calculate(input(e, c, logs, 2026, 6));
        assertFalse(missing.canLock());
        assertTrue(missing.checks.has("ELSTAM_MISSING"));

        PayrollInput in = input(e, c, logs, 2026, 6);
        in.elstamLohnsteuer = bd("50.00");
        PayrollResult r = calc.calculate(in);
        assertTrue(r.canLock(), r.checks.asText());
        assertEquals(0, bd("4.50").compareTo(r.run.kirchensteuerAmount));
        assertEquals(0, bd("1145.50").compareTo(r.run.netPayout));
        assertFalse(r.run.taxBorneByEmployer);
    }

    // ------------------------------------------------------------------ flat tax

    @Test
    void hourlyWageLimitOf19Euro() {
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 12), "19.00");
        PayrollResult ok = calc.calculate(input(student(), c, weekdays(LocalDate.of(2026, 6, 1), 5, LocalTime.of(8, 0), LocalTime.of(14, 0), 0, "19.00"), 2026, 6));
        assertEquals(TaxMode.FLAT_25_PERCENT, ok.run.taxModeUsed, "19.00 EUR is still allowed");
        assertEquals(0, bd("19.00").compareTo(ok.flatTax.averageHourlyWage()));

        c.agreedHourlyWage = bd("19.01");
        PayrollResult over = calc.calculate(input(student(), c, weekdays(LocalDate.of(2026, 6, 1), 5, LocalTime.of(8, 0), LocalTime.of(14, 0), 0, "19.01"), 2026, 6));
        assertEquals(TaxMode.INDIVIDUAL_ELSTAM, over.run.taxModeUsed, "19.01 EUR: individual taxation");
        assertTrue(over.checks.has("FLAT_HOURLY"));
        assertTrue(over.checks.has("FLAT_SWITCH"));
    }

    @Test
    void emergencyHireLiftsDailyLimitButNotHourlyLimit() {
        //8 hours x 19 EUR = 152 EUR a day: above 150
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 12), "19.00");
        List<WorkLog> logs = weekdays(LocalDate.of(2026, 6, 1), 3, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "19.00");
        PayrollResult normal = calc.calculate(input(student(), c, logs, 2026, 6));
        assertTrue(normal.checks.has("FLAT_DAILY"));
        assertEquals(TaxMode.INDIVIDUAL_ELSTAM, normal.run.taxModeUsed);

        c.emergencyHire = true;
        PayrollResult emergency = calc.calculate(input(student(), c, weekdays(LocalDate.of(2026, 6, 1), 3, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "19.00"), 2026, 6));
        assertTrue(emergency.checks.has("FLAT_DAILY_EMERGENCY"));
        assertEquals(TaxMode.FLAT_25_PERCENT, emergency.run.taxModeUsed);

        c.agreedHourlyWage = bd("20.00");
        PayrollResult hourly = calc.calculate(input(student(), c, weekdays(LocalDate.of(2026, 6, 1), 3, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "20.00"), 2026, 6));
        assertTrue(hourly.checks.has("FLAT_HOURLY"), "the hourly limit stays binding");
        assertEquals(TaxMode.INDIVIDUAL_ELSTAM, hourly.run.taxModeUsed);
    }

    @Test
    void dailyLimitBoundary() {
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 12), "18.75");
        //8 h x 18.75 = 150.00 exactly
        FlatTaxAssessment ok = calc.assessFlatTax(c, Set.of(LocalDate.of(2026, 6, 1)), bd("150.00"), bd("8"), 1, LocalDate.of(2026, 6, 1));
        assertTrue(ok.allowed());
        FlatTaxAssessment over = calc.assessFlatTax(c, Set.of(LocalDate.of(2026, 6, 1)), bd("150.01"), bd("8"), 1, LocalDate.of(2026, 6, 1));
        assertFalse(over.allowed());
    }

    @Test
    void eighteenConnectedWorkingDays() {
        Set<LocalDate> d18 = new TreeSet<>();
        weekdays(LocalDate.of(2026, 6, 1), 18, LocalTime.of(8, 0), LocalTime.of(12, 0), 0, "15").forEach(w -> d18.add(w.workDate));
        assertEquals(18, ShortTermPayrollCalculator.maxConsecutiveWorkingDays(d18), "weekends do not interrupt");
        Contract c = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), "15.00");
        assertTrue(calc.assessFlatTax(c, d18, bd("1080"), bd("72"), 18, LocalDate.of(2026, 6, 1)).allowed());

        Set<LocalDate> d19 = new TreeSet<>(d18);
        d19.add(LocalDate.of(2026, 6, 25));
        assertEquals(19, ShortTermPayrollCalculator.maxConsecutiveWorkingDays(d19));
        FlatTaxAssessment a = calc.assessFlatTax(c, d19, bd("1140"), bd("76"), 19, LocalDate.of(2026, 6, 1));
        assertFalse(a.allowed());
        assertTrue(a.findings().stream().anyMatch(f -> f.code().equals("FLAT_DAYS")));

        //a free Wednesday interrupts
        Set<LocalDate> split = new TreeSet<>(Set.of(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2), LocalDate.of(2026, 6, 4)));
        assertEquals(2, ShortTermPayrollCalculator.maxConsecutiveWorkingDays(split));
    }

    // ------------------------------------------------------------------ 70 days / 3 months

    private static Set<LocalDate> days(int n) {
        Set<LocalDate> s = new TreeSet<>();
        LocalDate d = LocalDate.of(2026, 1, 5);
        while (s.size() < n) {
            s.add(d);
            d = d.plusDays(2);
        }
        return s;
    }

    @Test
    void seventyWorkingDaysLimit() {
        Employee e = student();
        e.priorDaysOtherEmployers = 50;
        Contract c = contract(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "15.00");
        c.contractType = ContractType.FRAMEWORK_AGREEMENT;
        c.daysPerWeek = 2;

        CheckResult r59 = calc.checkTimeLimits(e, c, List.of(c), days(9), 2026);
        assertFalse(r59.hasWarnings());
        CheckResult r60 = calc.checkTimeLimits(e, c, List.of(c), days(10), 2026);
        assertTrue(r60.has("LIMIT_DAYS_WARN"), "warning from 60 days");
        CheckResult r70 = calc.checkTimeLimits(e, c, List.of(c), days(20), 2026);
        assertFalse(r70.hasErrors(), "70 days are allowed");
        CheckResult r71 = calc.checkTimeLimits(e, c, List.of(c), days(21), 2026);
        assertTrue(r71.has("LIMIT_DAYS_EXCEEDED"), "71 days: blocked");
        assertTrue(r71.hasErrors());

        //prior days of another year do not count
        e.priorEmploymentYear = 2025;
        assertFalse(calc.checkTimeLimits(e, c, List.of(c), days(21), 2026).hasErrors());
    }

    @Test
    void threeMonthsLimitForFiveDaysAWeek() {
        Employee e = student();
        Contract c90 = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 8, 29), "15.00");
        assertEquals(90, ShortTermPayrollCalculator.calendarDaysInYear(e, List.of(c90), Set.of(), 2026));
        assertFalse(calc.checkContractPlan(e, c90, List.of(), Set.of()).hasErrors());
        assertTrue(calc.checkContractPlan(e, c90, List.of(), Set.of()).has("LIMIT_CALENDAR_WARN"));

        Contract c91 = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 8, 30), "15.00");
        CheckResult r = calc.checkContractPlan(e, c91, List.of(), Set.of());
        assertTrue(r.has("LIMIT_CALENDAR_EXCEEDED"), r.asText());

        //prior months with other employers count: 1 month + 61 days = 91
        e.priorMonthsOtherEmployers = bd("1");
        Contract c61 = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 31), "15.00");
        assertTrue(calc.checkContractPlan(e, c61, List.of(), Set.of()).has("LIMIT_CALENDAR_EXCEEDED"));

        //a fixed-term contract without end is not short-term
        Contract open = contract(LocalDate.of(2026, 6, 1), null, "15.00");
        assertTrue(calc.checkContractPlan(e, open, List.of(), Set.of()).has("PLAN_NO_END"));
    }

    @Test
    void frameworkAgreementsNeedTwoMonthsGap() {
        Contract a = contract(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31), "15.00");
        a.contractType = ContractType.FRAMEWORK_AGREEMENT;
        Contract b = contract(LocalDate.of(2026, 5, 31), LocalDate.of(2026, 9, 30), "15.00");
        b.contractType = ContractType.FRAMEWORK_AGREEMENT;
        b.id = 8;
        assertTrue(calc.checkFrameworkAgreements(List.of(a, b)).has("FW_GAP"));
        b.startDate = LocalDate.of(2026, 6, 1);
        assertFalse(calc.checkFrameworkAgreements(List.of(a, b)).has("FW_GAP"));

        Contract longer = contract(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1), "15.00");
        longer.contractType = ContractType.FRAMEWORK_AGREEMENT;
        assertTrue(calc.checkFrameworkAgreements(List.of(longer)).has("FW_TOO_LONG"));
    }

    // ------------------------------------------------------------------ U1

    @Test
    void u1OnlyForSmallEmployersAndMoreThanFourWeeks() {
        //exactly four weeks (28 days): no U1
        Contract four = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 28), "15.00");
        assertFalse(four.spansMoreThan4Weeks());
        assertFalse(four.exceeds4Weeks);
        //29 days: more than four weeks
        Contract longer = contract(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 29), "15.00");
        assertTrue(longer.spansMoreThan4Weeks());

        List<WorkLog> logs = weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00");
        PayrollResult r4 = calc.calculate(input(student(), four, logs, 2026, 6));
        assertEquals(0, BigDecimal.ZERO.compareTo(r4.run.u1Amount));

        PayrollResult r5 = calc.calculate(input(student(), longer, weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00"), 2026, 6));
        assertEquals(0, bd("9.60").compareTo(r5.run.u1Amount), "0.80 % of 1200");

        PayrollInput big = input(student(), longer, weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00"), 2026, 6);
        big.employer.employeeCount = 31;
        assertEquals(0, BigDecimal.ZERO.compareTo(calc.calculate(big).run.u1Amount), "more than 30 employees");
        PayrollInput thirty = input(student(), longer, weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00"), 2026, 6);
        thirty.employer.employeeCount = 30;
        assertEquals(0, bd("9.60").compareTo(calc.calculate(thirty).run.u1Amount), "30 employees");

        //inconsistent flag
        four.exceeds4Weeks = true;
        assertTrue(calc.calculate(input(student(), four, weekdays(LocalDate.of(2026, 6, 1), 10, LocalTime.of(8, 0), LocalTime.of(16, 30), 30, "15.00"), 2026, 6)).checks.has("U1_FLAG"));
    }

    // ------------------------------------------------------------------ minimum wage, Berufsmäßigkeit

    @Test
    void minimumWage() {
        Employee e = student();
        assertTrue(calc.checkMinimumWage(e, bd("13.89"), LocalDate.of(2026, 3, 1)).has("MINWAGE"));
        assertFalse(calc.checkMinimumWage(e, bd("13.90"), LocalDate.of(2026, 3, 1)).hasErrors());
        assertTrue(calc.checkMinimumWage(e, bd("14.59"), LocalDate.of(2027, 1, 1)).has("MINWAGE"), "2027: 14.60");
        assertFalse(calc.checkMinimumWage(e, bd("14.60"), LocalDate.of(2027, 1, 1)).hasErrors());

        Employee pupil = student();
        pupil.birthDate = LocalDate.of(2010, 2, 1);
        pupil.under18NoTraining = true;
        assertFalse(calc.checkMinimumWage(pupil, bd("10.00"), LocalDate.of(2026, 3, 1)).hasErrors());
        assertTrue(calc.checkMinimumWage(pupil, bd("10.00"), LocalDate.of(2026, 3, 1)).has("MINWAGE_EXEMPT"));
        //turned 18: the exception ends
        assertTrue(calc.checkMinimumWage(pupil, bd("10.00"), LocalDate.of(2028, 2, 1)).has("MINWAGE"));
    }

    @Test
    void berufsmaessigkeitAboveGeringfuegigkeitsgrenze() {
        Employee e = student();
        e.berufsmaessig = true;
        assertFalse(calc.checkBerufsmaessigkeit(e, bd("603.00"), LocalDate.of(2026, 7, 1)).hasErrors());
        assertTrue(calc.checkBerufsmaessigkeit(e, bd("603.01"), LocalDate.of(2026, 7, 1)).has("BERUFSMAESSIG"));
        assertFalse(calc.checkBerufsmaessigkeit(e, bd("633.00"), LocalDate.of(2027, 7, 1)).hasErrors(), "2027: 633 EUR");

        Employee unemployed = student();
        unemployed.statusGroup = StatusGroup.UNEMPLOYED;
        assertTrue(calc.checkBerufsmaessigkeit(unemployed, bd("900"), LocalDate.of(2026, 7, 1)).has("BERUFSMAESSIG_UNEMPLOYED"));
    }

    // ------------------------------------------------------------------ time records, master data

    @Test
    void workTimeAndBreaks() {
        WorkLog w = new WorkLog(LocalDate.of(2026, 6, 1), LocalTime.of(8, 0), LocalTime.of(17, 0), 30, bd("15.00"));
        CheckResult r = calc.applyWorkTime(w, student());
        assertEquals(0, bd("8.50").compareTo(w.netHours));
        assertEquals(0, bd("127.50").compareTo(w.grossDayWage));
        assertFalse(r.hasWarnings());

        WorkLog noBreak = new WorkLog(LocalDate.of(2026, 6, 1), LocalTime.of(8, 0), LocalTime.of(15, 0), 0, bd("15.00"));
        assertTrue(calc.applyWorkTime(noBreak, student()).has("WT_BREAK"));

        WorkLog night = new WorkLog(LocalDate.of(2026, 6, 1), LocalTime.of(22, 0), LocalTime.of(6, 0), 30, bd("14.00"));
        calc.applyWorkTime(night, student());
        assertEquals(0, bd("7.50").compareTo(night.netHours));
        assertEquals(0, bd("105.00").compareTo(night.grossDayWage));

        WorkLog odd = new WorkLog(LocalDate.of(2026, 6, 1), LocalTime.of(8, 0), LocalTime.of(8, 20), 0, bd("13.90"));
        calc.applyWorkTime(odd, student());
        assertEquals(0, bd("4.63").compareTo(odd.grossDayWage), "20 min x 13.90 / 60 = 4.633");
    }

    @Test
    void identificationNumbers() {
        assertTrue(MasterDataValidator.isValidTaxId("86095742719"));
        assertFalse(MasterDataValidator.isValidTaxId("86095742718"));
        assertTrue(MasterDataValidator.isValidSvNumber("15070649C103"));
        assertTrue(MasterDataValidator.isValidSvNumber("65 170839 J 003"));
        assertFalse(MasterDataValidator.isValidSvNumber("15070649C104"));
        assertTrue(MasterDataValidator.isValidIban("DE89 3704 0044 0532 0130 00"));
        assertFalse(MasterDataValidator.isValidIban("DE89370400440532013001"));
        assertTrue(MasterDataValidator.isValidBic("COBADEFFXXX"));
        assertTrue(MasterDataValidator.isValidBic("BYLADEM1001"));
        assertTrue(MasterDataValidator.isValidBic("DEUTDEFF"));
        assertFalse(MasterDataValidator.isValidBic("NOT-A-BIC"));

        Employee e = student();
        e.street = "Hauptstr. 1";
        e.zip = "10115";
        e.city = "Berlin";
        e.svNumber = "15070649C103";
        e.bic = "BADBIC";
        CheckResult r = MasterDataValidator.check(e, LocalDate.of(2026, 1, 1));
        assertTrue(r.has("MD_SVNR_BIRTHDATE"), "birth date 04.05.2003 differs from 07.06.49");
        assertTrue(r.has("MD_BIC_INVALID"));
    }
}
