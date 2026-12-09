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
package org.openyabs.kurzfristig.calc;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.ContractType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.StatusGroup;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.model.WorkLogStatus;
import org.openyabs.kurzfristig.rates.RateKeys;
import org.openyabs.kurzfristig.rates.StatutoryRates;

/**
 * Deterministic checks and payroll calculation for short-term employees
 * (kurzfristige Beschäftigung, § 8 Abs. 1 Nr. 2 SGB IV):
 * <ul>
 * <li>time limits of 70 working days / three months in the calendar year,
 * the two-month gap between framework agreements</li>
 * <li>Berufsmäßigkeit above the Geringfügigkeitsgrenze</li>
 * <li>minimum wage (§ 1 MiLoG, exception § 22 Abs. 2 MiLoG)</li>
 * <li>the 25 % flat wage tax (§ 40a Abs. 1 EStG): 18 connected working days,
 * 150 EUR per day (not for emergency hires), 19 EUR per hour</li>
 * <li>no KV/PV/RV/AV contributions, levies U1 (≤ 30 employees and more than
 * four weeks), U2, U3, the estimate of the Berufsgenossenschaft, the payout
 * and the employer's cost</li>
 * </ul>
 * All statutory values come from {@link StatutoryRates}: nothing is hard-coded
 * here. The class has no state besides the rates and does no I/O.
 */
public final class ShortTermPayrollCalculator {

    private static final DateTimeFormatter DE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final BigDecimal DAYS_PER_MONTH = BigDecimal.valueOf(30);

    private final StatutoryRates rates;

    public ShortTermPayrollCalculator(StatutoryRates rates) {
        this.rates = Objects.requireNonNull(rates, "rates");
    }

    public StatutoryRates rates() {
        return rates;
    }

    // ------------------------------------------------------------------ time records

    /**
     * Calculates the net working time and the day's wage of a time record and
     * checks the breaks and the maximum working time (ArbZG, JArbSchG).
     *
     * @param log the record (netHours and grossDayWage are set)
     * @param employee for the rules for minors, may be null
     * @return the findings
     */
    public CheckResult applyWorkTime(WorkLog log, Employee employee) {
        CheckResult r = new CheckResult();
        String day = log.workDate == null ? "?" : DE.format(log.workDate);
        if (log.workDate == null || log.startTime == null || log.endTime == null) {
            r.add(Finding.error("WT_INCOMPLETE", "Arbeitszeit am " + day + ": Datum, Beginn und Ende sind Pflichtangaben (§ 17 Abs. 1 MiLoG)."));
            log.netHours = BigDecimal.ZERO;
            log.grossDayWage = BigDecimal.ZERO;
            return r;
        }
        long minutes = Duration.between(log.startTime, log.endTime).toMinutes();
        if (minutes <= 0) {
            minutes += 24 * 60; //a night shift ends on the next day
        }
        int pause = Math.max(0, log.breakMinutes);
        long net = minutes - pause;
        if (net <= 0) {
            r.add(Finding.error("WT_NEGATIVE", "Arbeitszeit am " + day + ": die Pause ist länger als die Anwesenheit."));
            net = 0;
        }
        log.netHours = BigDecimal.valueOf(net).divide(SIXTY, 2, RoundingMode.HALF_UP);
        log.grossDayWage = Money.cents(BigDecimal.valueOf(net).multiply(Money.nz(log.hourlyRateApplied)).divide(SIXTY, 10, RoundingMode.HALF_UP));

        boolean minor = employee != null && employee.ageOn(log.workDate) >= 0 && employee.ageOn(log.workDate) < 18;
        if (minor) {
            if (net > 8 * 60) {
                r.add(Finding.warning("WT_MINOR_MAX", "Arbeitszeit am " + day + ": Jugendliche dürfen höchstens 8 Stunden täglich arbeiten (§ 8 JArbSchG)."));
            }
            if (net > 6 * 60 && pause < 60) {
                r.add(Finding.warning("WT_MINOR_BREAK", "Arbeitszeit am " + day + ": bei mehr als 6 Stunden stehen Jugendlichen 60 Minuten Pause zu (§ 11 JArbSchG)."));
            } else if (net > 270 && pause < 30) {
                r.add(Finding.warning("WT_MINOR_BREAK", "Arbeitszeit am " + day + ": bei mehr als 4,5 Stunden stehen Jugendlichen 30 Minuten Pause zu (§ 11 JArbSchG)."));
            }
        } else {
            if (net > 10 * 60) {
                r.add(Finding.warning("WT_MAX", "Arbeitszeit am " + day + ": mehr als 10 Stunden (§ 3 ArbZG)."));
            }
            if (net > 9 * 60 && pause < 45) {
                r.add(Finding.warning("WT_BREAK", "Arbeitszeit am " + day + ": bei mehr als 9 Stunden sind 45 Minuten Pause vorgeschrieben (§ 4 ArbZG)."));
            } else if (net > 6 * 60 && pause < 30) {
                r.add(Finding.warning("WT_BREAK", "Arbeitszeit am " + day + ": bei mehr als 6 Stunden sind 30 Minuten Pause vorgeschrieben (§ 4 ArbZG)."));
            }
        }
        return r;
    }

    // ------------------------------------------------------------------ 70 days / 3 months

    /**
     * Checks the time limits of the short-term employment in the calendar
     * year: from 5 working days per week three months (90 calendar days),
     * below that 70 working days (Geringfügigkeits-Richtlinien B 2.1). Warns
     * from 60 working days / 2.5 months and blocks above the limit.
     *
     * @param employee prior employment with other employers
     * @param contract the contract to assess
     * @param allContracts all contracts of the employee
     * @param workDatesInYear days worked in the year with this employer (all
     * contracts)
     * @param year the calendar year
     * @return the findings
     */
    public CheckResult checkTimeLimits(Employee employee, Contract contract, Collection<Contract> allContracts,
            Collection<LocalDate> workDatesInYear, int year) {
        CheckResult r = new CheckResult();
        LocalDate ref = LocalDate.of(year, 1, 1);
        int maxDays = rates.intValue(RateKeys.SHORT_TERM_MAX_WORKING_DAYS, ref);
        int warnDays = rates.intValue(RateKeys.SHORT_TERM_WARN_WORKING_DAYS, ref);
        int maxCal = rates.intValue(RateKeys.SHORT_TERM_MAX_CALENDAR_DAYS, ref);
        int warnCal = rates.intValue(RateKeys.SHORT_TERM_WARN_CALENDAR_DAYS, ref);

        int workingDays = workingDaysInYear(employee, workDatesInYear, year);
        int calendarDays = calendarDaysInYear(employee, allContracts, workDatesInYear, year);
        boolean monthsCriterion = usesMonthsCriterion(contract);

        if (monthsCriterion) {
            r.add(Finding.info("LIMIT_CALENDAR", "Zeitgrenze 3 Monate (" + maxCal + " Kalendertage), da an mindestens 5 Tagen je Woche gearbeitet wird: "
                    + calendarDays + " Kalendertage in " + year + " (inkl. Vorbeschäftigungen)."));
            if (calendarDays > maxCal) {
                r.add(Finding.error("LIMIT_CALENDAR_EXCEEDED", "Die Beschäftigung überschreitet in " + year + " drei Monate (" + calendarDays + " > " + maxCal
                        + " Kalendertage): keine kurzfristige Beschäftigung mehr – Sozialversicherungspflicht bzw. Minijob prüfen. Die kurzfristige Abrechnung ist gesperrt."));
            } else if (calendarDays >= warnCal) {
                r.add(Finding.warning("LIMIT_CALENDAR_WARN", "Achtung: " + calendarDays + " von " + maxCal
                        + " Kalendertagen in " + year + " verbraucht (ab 2,5 Monaten Warnung)."));
            }
        } else {
            r.add(Finding.info("LIMIT_DAYS", "Zeitgrenze " + maxDays + " Arbeitstage (weniger als 5 Tage je Woche): " + workingDays
                    + " Arbeitstage in " + year + " (inkl. " + employee.priorDaysFor(year) + " bei anderen Arbeitgebern)."));
            if (workingDays > maxDays) {
                r.add(Finding.error("LIMIT_DAYS_EXCEEDED", "Die Beschäftigung überschreitet in " + year + " " + maxDays + " Arbeitstage (" + workingDays
                        + "): keine kurzfristige Beschäftigung mehr – Sozialversicherungspflicht bzw. Minijob prüfen. Die kurzfristige Abrechnung ist gesperrt."));
            } else if (workingDays >= warnDays) {
                r.add(Finding.warning("LIMIT_DAYS_WARN", "Achtung: " + workingDays + " von " + maxDays + " Arbeitstagen in " + year + " verbraucht."));
            }
        }
        return r;
    }

    /**
     * @return true if the three-months limit applies (5 or more working days per
     * week on a fixed-term contract), false for the 70-working-days limit
     */
    public static boolean usesMonthsCriterion(Contract c) {
        return c != null && c.contractType == ContractType.FIXED_TERM && c.daysPerWeek >= 5;
    }

    /**
     * @return working days in the year: declared prior days plus distinct days
     * worked with this employer
     */
    public static int workingDaysInYear(Employee e, Collection<LocalDate> workDates, int year) {
        long own = workDates == null ? 0 : workDates.stream().filter(d -> d.getYear() == year).distinct().count();
        return e.priorDaysFor(year) + (int) own;
    }

    /**
     * Calendar days in the year: prior months x 30, the planned periods of
     * fixed-term contracts with 5 or more days per week, and the days worked on
     * other contracts.
     */
    public static int calendarDaysInYear(Employee e, Collection<Contract> contracts, Collection<LocalDate> workDates, int year) {
        LocalDate ys = LocalDate.of(year, 1, 1);
        LocalDate ye = LocalDate.of(year, 12, 31);
        Set<LocalDate> days = new TreeSet<>();
        List<Contract> monthContracts = new ArrayList<>();
        if (contracts != null) {
            for (Contract c : contracts) {
                if (usesMonthsCriterion(c) && c.startDate != null && !"CANCELLED".equals(c.status)) {
                    monthContracts.add(c);
                    LocalDate from = c.startDate.isBefore(ys) ? ys : c.startDate;
                    LocalDate to = c.endDate == null || c.endDate.isAfter(ye) ? ye : c.endDate;
                    for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                        days.add(d);
                    }
                }
            }
        }
        if (workDates != null) {
            for (LocalDate d : workDates) {
                if (d.getYear() == year && monthContracts.stream().noneMatch(c -> c.covers(d))) {
                    days.add(d);
                }
            }
        }
        int prior = e.priorMonthsFor(year).multiply(DAYS_PER_MONTH).setScale(0, RoundingMode.CEILING).intValue();
        return prior + days.size();
    }

    /**
     * Forecast for a planned contract (the short-term employment must be
     * limited in advance): the planned days together with the days already
     * used in the year.
     *
     * @param employee the employee
     * @param planned the new contract
     * @param otherContracts the other contracts of the employee
     * @param workDatesInYear days already worked in the year of the start
     * @return the findings
     */
    public CheckResult checkContractPlan(Employee employee, Contract planned, Collection<Contract> otherContracts,
            Collection<LocalDate> workDatesInYear) {
        CheckResult r = new CheckResult();
        if (planned.startDate == null) {
            return r.add(Finding.error("PLAN_START", "Der Vertragsbeginn fehlt."));
        }
        if (planned.endDate != null && planned.endDate.isBefore(planned.startDate)) {
            return r.add(Finding.error("PLAN_DATES", "Das Vertragsende liegt vor dem Beginn."));
        }
        if (planned.contractType == ContractType.FIXED_TERM && planned.endDate == null) {
            r.add(Finding.error("PLAN_NO_END", "Eine kurzfristige Beschäftigung muss im Voraus befristet sein (Vertragsende fehlt)."));
            return r;
        }
        List<Contract> all = new ArrayList<>(otherContracts == null ? List.of() : otherContracts);
        all.add(planned);
        int year = planned.startDate.getYear();
        if (planned.contractType == ContractType.FIXED_TERM) {
            Set<LocalDate> dates = new TreeSet<>(workDatesInYear == null ? List.of() : workDatesInYear);
            dates.addAll(plannedWorkingDays(planned, year));
            r.addAll(checkTimeLimits(employee, planned, all, dates, year));
            if (planned.endDate.getYear() != year) {
                Set<LocalDate> next = new TreeSet<>(plannedWorkingDays(planned, planned.endDate.getYear()));
                r.addAll(checkTimeLimits(employee, planned, all, next, planned.endDate.getYear()));
            }
            boolean longer = planned.spansMoreThan4Weeks();
            if (longer != planned.exceeds4Weeks) {
                r.add(Finding.warning("PLAN_4_WEEKS", "Die Vertragsdauer " + (longer ? "übersteigt" : "übersteigt nicht")
                        + " vier Wochen, das Kennzeichen 'länger als 4 Wochen' (U1, Entgeltfortzahlung) ist aber "
                        + (planned.exceeds4Weeks ? "gesetzt." : "nicht gesetzt.")));
            }
        } else {
            r.addAll(checkTimeLimits(employee, planned, all, workDatesInYear, year));
        }
        r.addAll(checkFrameworkAgreements(all));
        return r;
    }

    /**
     * @return the expected working days of a fixed-term contract in the year
     * (Monday to Friday, or to Saturday for 6 days a week; for fewer days, the
     * proportional number of the first weekdays)
     */
    public static List<LocalDate> plannedWorkingDays(Contract c, int year) {
        List<LocalDate> out = new ArrayList<>();
        if (c.startDate == null || c.endDate == null) {
            return out;
        }
        int perWeek = Math.max(1, Math.min(7, c.daysPerWeek));
        for (LocalDate d = c.startDate; !d.isAfter(c.endDate); d = d.plusDays(1)) {
            if (d.getYear() == year && d.getDayOfWeek().getValue() <= perWeek) {
                out.add(d);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ framework agreements

    /**
     * Framework agreements: at most one year each and at least two months
     * between two of them (otherwise the employment is regular and not
     * short-term).
     *
     * @param contracts all contracts of an employee
     * @return the findings
     */
    public CheckResult checkFrameworkAgreements(Collection<Contract> contracts) {
        CheckResult r = new CheckResult();
        List<Contract> fw = contracts == null ? List.of() : contracts.stream()
                .filter(c -> c.contractType == ContractType.FRAMEWORK_AGREEMENT && c.startDate != null && !"CANCELLED".equals(c.status))
                .sorted(Comparator.comparing((Contract c) -> c.startDate))
                .collect(Collectors.toList());
        for (Contract c : fw) {
            if (c.endDate == null) {
                r.add(Finding.error("FW_NO_END", "Rahmenvereinbarung " + c + ": muss befristet sein (höchstens ein Jahr)."));
            } else if (c.endDate.isAfter(c.startDate.plusYears(1).minusDays(1))) {
                r.add(Finding.error("FW_TOO_LONG", "Rahmenvereinbarung " + c + ": länger als ein Jahr – das spricht für eine regelmäßige, nicht kurzfristige Beschäftigung."));
            }
        }
        for (int i = 1; i < fw.size(); i++) {
            Contract prev = fw.get(i - 1);
            Contract next = fw.get(i);
            if (prev.endDate == null) {
                continue;
            }
            int gap = rates.intValue(RateKeys.FRAMEWORK_MIN_GAP_MONTHS, next.startDate);
            LocalDate earliest = prev.endDate.plusMonths(gap).plusDays(1);
            if (next.startDate.isBefore(earliest)) {
                r.add(Finding.error("FW_GAP", "Zwischen den Rahmenvereinbarungen " + prev + " und " + next + " liegen weniger als "
                        + gap + " Monate (frühestens ab " + DE.format(earliest) + "): die Beschäftigung gilt als regelmäßig, die kurzfristige Abrechnung ist gesperrt."));
            }
        }
        return r;
    }

    // ------------------------------------------------------------------ Berufsmäßigkeit

    /**
     * Berufsmäßigkeit: only relevant if the wage exceeds the
     * Geringfügigkeitsgrenze; then a professional employment can not be
     * short-term.
     *
     * @param employee the employee
     * @param monthlyWage the expected monthly wage
     * @param on the day of the assessment
     * @return the findings
     */
    public CheckResult checkBerufsmaessigkeit(Employee employee, BigDecimal monthlyWage, LocalDate on) {
        CheckResult r = new CheckResult();
        BigDecimal limit = rates.value(RateKeys.GERINGFUEGIGKEITSGRENZE_MONTHLY, on);
        boolean above = Money.nz(monthlyWage).compareTo(limit) > 0;
        if (employee.berufsmaessig && above) {
            r.add(Finding.error("BERUFSMAESSIG", "Die Beschäftigung wird berufsmäßig ausgeübt und das Monatsentgelt von "
                    + Money.de(monthlyWage) + " EUR übersteigt die Geringfügigkeitsgrenze von " + Money.de(limit)
                    + " EUR: keine sozialversicherungsfreie kurzfristige Beschäftigung. Die Abrechnung ist gesperrt."));
        } else if (employee.berufsmaessig) {
            r.add(Finding.info("BERUFSMAESSIG_BELOW", "Berufsmäßig, aber Entgelt bis zur Geringfügigkeitsgrenze ("
                    + Money.de(limit) + " EUR): die Berufsmäßigkeit ist nicht zu prüfen."));
        }
        if (above && !employee.berufsmaessig) {
            if (employee.statusGroup == StatusGroup.UNEMPLOYED) {
                r.add(Finding.warning("BERUFSMAESSIG_UNEMPLOYED", "Arbeitslos oder arbeitsuchend gemeldete Personen sind in der Regel berufsmäßig beschäftigt – bitte die Angabe 'nicht berufsmäßig' prüfen."));
            } else if (employee.statusGroup == StatusGroup.GAP_PERIOD) {
                r.add(Finding.info("BERUFSMAESSIG_GAP", "Zwischen Schule und Studium nicht berufsmäßig; zwischen Schule und Ausbildung, Freiwilligendienst oder Wehrdienst dagegen berufsmäßig."));
            }
        }
        return r;
    }

    // ------------------------------------------------------------------ minimum wage

    /**
     * Minimum wage: the agreed hourly wage must not be lower than the minimum
     * wage on that day, unless the employee is under 18 without a completed
     * vocational training (§ 22 Abs. 2 MiLoG).
     *
     * @param employee the employee
     * @param hourlyWage the hourly wage
     * @param on the day
     * @return the findings
     */
    public CheckResult checkMinimumWage(Employee employee, BigDecimal hourlyWage, LocalDate on) {
        CheckResult r = new CheckResult();
        BigDecimal min = rates.value(RateKeys.MIN_WAGE_HOURLY, on);
        if (Money.nz(hourlyWage).compareTo(min) >= 0) {
            return r;
        }
        int age = employee.ageOn(on);
        if (employee.under18NoTraining && (age < 0 || age < 18)) {
            r.add(Finding.info("MINWAGE_EXEMPT", "Stundenlohn " + Money.de(hourlyWage) + " EUR unter dem Mindestlohn von "
                    + Money.de(min) + " EUR: zulässig, da unter 18 Jahren ohne abgeschlossene Berufsausbildung (§ 22 Abs. 2 MiLoG)."));
        } else {
            r.add(Finding.error("MINWAGE", "Der Stundenlohn von " + Money.de(hourlyWage) + " EUR unterschreitet den gesetzlichen Mindestlohn von "
                    + Money.de(min) + " EUR (gültig am " + DE.format(on) + ", § 1 Abs. 2 MiLoG)."));
        }
        return r;
    }

    // ------------------------------------------------------------------ § 40a EStG

    /**
     * Checks the 25 % flat wage tax for short-term employees (§ 40a Abs. 1 and
     * 4 EStG): at most 18 connected working days, an average daily wage up to
     * 150 EUR (does not apply to an emergency hire), an average hourly wage up
     * to 19 EUR (always). Days off on a weekend do not interrupt the connected
     * working days.
     *
     * @param contract the contract
     * @param workDates the days worked on the contract (connected days)
     * @param grossWage the gross wage of the period
     * @param hours the hours of the period
     * @param days the working days of the period
     * @param on the day of the assessment
     * @return the assessment
     */
    public FlatTaxAssessment assessFlatTax(Contract contract, Collection<LocalDate> workDates, BigDecimal grossWage,
            BigDecimal hours, int days, LocalDate on) {
        List<Finding> f = new ArrayList<>();
        int maxDays = rates.intValue(RateKeys.FLAT_TAX_MAX_CONSECUTIVE_DAYS, on);
        BigDecimal maxDaily = rates.value(RateKeys.FLAT_TAX_MAX_DAILY_WAGE, on);
        BigDecimal maxHourly = rates.value(RateKeys.FLAT_TAX_MAX_HOURLY_WAGE, on);

        int consecutive = maxConsecutiveWorkingDays(workDates);
        BigDecimal avgHourly = Money.nz(hours).signum() > 0
                ? Money.nz(grossWage).divide(hours, 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal avgDaily = days > 0
                ? Money.nz(grossWage).divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        boolean ok = true;

        if (consecutive > maxDays) {
            ok = false;
            f.add(Finding.warning("FLAT_DAYS", "Pauschalierung nicht zulässig: " + consecutive + " zusammenhängende Arbeitstage (höchstens "
                    + maxDays + ", § 40a Abs. 1 Satz 2 Nr. 1 EStG)."));
        }
        if (avgHourly.compareTo(maxHourly) > 0) {
            ok = false;
            f.add(Finding.warning("FLAT_HOURLY", "Pauschalierung nicht zulässig: durchschnittlicher Stundenlohn " + Money.de(avgHourly)
                    + " EUR über " + Money.de(maxHourly) + " EUR (§ 40a Abs. 4 Nr. 1 EStG) – gilt auch bei unvorhersehbarem Sofortbedarf."));
        }
        if (avgDaily.compareTo(maxDaily) > 0) {
            if (contract != null && contract.emergencyHire) {
                f.add(Finding.info("FLAT_DAILY_EMERGENCY", "Durchschnittlicher Tageslohn " + Money.de(avgDaily) + " EUR über " + Money.de(maxDaily)
                        + " EUR: zulässig, da die Beschäftigung zu einem unvorhersehbaren Zeitpunkt sofort erforderlich wurde (§ 40a Abs. 1 Satz 2 Nr. 2 EStG)."));
            } else {
                ok = false;
                f.add(Finding.warning("FLAT_DAILY", "Pauschalierung nicht zulässig: durchschnittlicher Tageslohn " + Money.de(avgDaily)
                        + " EUR über " + Money.de(maxDaily) + " EUR (§ 40a Abs. 1 Satz 2 Nr. 1 EStG)."));
            }
        }
        if (contract != null && contract.contractType == ContractType.FRAMEWORK_AGREEMENT) {
            f.add(Finding.info("FLAT_OCCASIONAL", "Pauschalierung nur für gelegentliche, nicht regelmäßig wiederkehrende Einsätze (§ 40a Abs. 1 Satz 2 EStG) – bei festen Abrufrhythmen prüfen."));
        }
        if (!ok) {
            f.add(Finding.warning("FLAT_SWITCH", "Die Voraussetzungen der Pauschalsteuer nach § 40a Abs. 1 EStG liegen nicht vor: Abrechnung mit individueller Besteuerung nach ELStAM (INDIVIDUAL_ELSTAM)."));
        }
        return new FlatTaxAssessment(ok, consecutive, avgHourly, avgDaily, f);
    }

    /**
     * @param workDates days worked
     * @return the longest run of working days in which only weekend days
     * (Saturday, Sunday) lie between two working days
     */
    public static int maxConsecutiveWorkingDays(Collection<LocalDate> workDates) {
        if (workDates == null || workDates.isEmpty()) {
            return 0;
        }
        List<LocalDate> sorted = new ArrayList<>(new TreeSet<>(workDates));
        int best = 1;
        int run = 1;
        for (int i = 1; i < sorted.size(); i++) {
            if (connected(sorted.get(i - 1), sorted.get(i))) {
                run++;
            } else {
                run = 1;
            }
            best = Math.max(best, run);
        }
        return best;
    }

    private static boolean connected(LocalDate a, LocalDate b) {
        for (LocalDate d = a.plusDays(1); d.isBefore(b); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                return false;
            }
        }
        return ChronoUnit.DAYS.between(a, b) >= 1;
    }

    // ------------------------------------------------------------------ payroll

    /**
     * Calculates a monthly payroll run.
     *
     * @param in the input
     * @return the result (the run is filled; it is not stored)
     */
    public PayrollResult calculate(PayrollInput in) {
        Objects.requireNonNull(in.employee, "employee");
        Objects.requireNonNull(in.contract, "contract");
        Employee e = in.employee;
        Contract c = in.contract;
        EmployerSettings er = in.employer == null ? new EmployerSettings() : in.employer;
        LocalDate ps = in.periodStart();
        LocalDate pe = in.periodEnd();
        LocalDate on = c.startDate != null && c.startDate.isAfter(ps) ? c.startDate : ps;
        CheckResult checks = new CheckResult();
        Map<String, BigDecimal> used = new LinkedHashMap<>();
        for (String k : RateKeys.ALL) {
            used.put(k, rates.value(k, on));
        }

        // time records of the period
        Set<LocalDate> periodDates = new TreeSet<>();
        BigDecimal hours = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (WorkLog log : in.periodLogs) {
            if (log.workDate == null || log.workDate.isBefore(ps) || log.workDate.isAfter(pe)) {
                checks.add(Finding.error("LOG_PERIOD", "Arbeitszeit am " + (log.workDate == null ? "?" : DE.format(log.workDate))
                        + " liegt außerhalb des Abrechnungszeitraums " + String.format("%02d/%d", in.month, in.year) + "."));
                continue;
            }
            if (!c.covers(log.workDate)) {
                checks.add(Finding.error("LOG_CONTRACT", "Arbeitszeit am " + DE.format(log.workDate) + " liegt außerhalb der Vertragslaufzeit " + c + "."));
            }
            if (log.status == WorkLogStatus.DRAFT) {
                checks.add(Finding.error("LOG_DRAFT", "Arbeitszeit am " + DE.format(log.workDate) + " ist noch nicht freigegeben."));
            }
            checks.addAll(applyWorkTime(log, e));
            checks.addAll(checkMinimumWage(e, log.hourlyRateApplied, log.workDate));
            periodDates.add(log.workDate);
            hours = hours.add(Money.nz(log.netHours));
            gross = gross.add(Money.nz(log.grossDayWage));
        }
        gross = Money.cents(gross);
        if (in.periodLogs.isEmpty()) {
            checks.add(Finding.warning("LOG_NONE", "Keine Arbeitszeiten im Abrechnungszeitraum erfasst."));
        }

        // social security: contract, wage, limits
        checks.addAll(checkMinimumWage(e, c.agreedHourlyWage, on));
        BigDecimal monthly = c.expectedMonthlyWage != null && c.expectedMonthlyWage.signum() > 0 ? c.expectedMonthlyWage : gross;
        checks.addAll(checkBerufsmaessigkeit(e, monthly, on));
        Set<LocalDate> yearDates = new TreeSet<>(in.workDatesInYear);
        yearDates.addAll(periodDates);
        checks.addAll(checkTimeLimits(e, c, in.allContracts.isEmpty() ? List.of(c) : in.allContracts, yearDates, in.year));
        checks.addAll(checkFrameworkAgreements(in.allContracts.isEmpty() ? List.of(c) : in.allContracts));
        if (c.spansMoreThan4Weeks() != c.exceeds4Weeks && c.contractType == ContractType.FIXED_TERM && c.endDate != null) {
            checks.add(Finding.warning("U1_FLAG", "Das Kennzeichen 'länger als 4 Wochen' passt nicht zur Vertragslaufzeit " + c + " (U1)."));
        }

        // wage tax
        TaxMode mode = c.taxMode;
        FlatTaxAssessment flat = null;
        if (mode == TaxMode.FLAT_25_PERCENT) {
            Set<LocalDate> contractDates = new TreeSet<>(in.contractWorkDates);
            contractDates.addAll(periodDates);
            flat = assessFlatTax(c, contractDates, gross, hours, periodDates.size(), on);
            checks.addAll(flat.findings());
            if (!flat.allowed()) {
                mode = TaxMode.INDIVIDUAL_ELSTAM;
            }
        }
        BigDecimal lst;
        BigDecimal soli;
        BigDecimal kist;
        boolean employerBears;
        if (mode == TaxMode.FLAT_25_PERCENT) {
            lst = Money.cents(gross.multiply(used.get(RateKeys.FLAT_TAX_RATE)));
            soli = Money.centsDown(lst.multiply(used.get(RateKeys.SOLI_RATE)));
            if (er.simplifiedChurchTax()) {
                kist = Money.centsDown(lst.multiply(Money.nz(er.flatChurchTaxRate)));
            } else {
                kist = e.churchTaxLiable ? Money.centsDown(lst.multiply(Money.nz(e.churchTaxRate))) : BigDecimal.ZERO;
            }
            employerBears = c.taxBorneByEmployer;
            if (!employerBears) {
                checks.add(Finding.info("FLAT_SHIFTED", "Die Pauschalsteuer wird arbeitsrechtlich auf den Arbeitnehmer abgewälzt und mindert den Auszahlungsbetrag (Bemessungsgrundlage bleibt unverändert, § 40 Abs. 3 EStG)."));
            }
        } else {
            employerBears = false;
            if (in.elstamLohnsteuer == null) {
                lst = BigDecimal.ZERO;
                checks.add(Finding.error("ELSTAM_MISSING", "Individuelle Besteuerung: die Lohnsteuer nach den ELStAM (Steuerklasse) fehlt – bitte im Lohnsteuerrechner ermitteln und eintragen."));
            } else {
                lst = Money.cents(in.elstamLohnsteuer);
            }
            soli = Money.cents(Money.nz(in.elstamSoli));
            kist = e.churchTaxLiable ? Money.centsDown(lst.multiply(Money.nz(e.churchTaxRate))) : BigDecimal.ZERO;
            if (e.taxId == null || e.taxId.isBlank()) {
                checks.add(Finding.error("ELSTAM_TAXID", "Individuelle Besteuerung: ohne Steuer-ID können keine ELStAM abgerufen werden."));
            }
            if (c.taxBorneByEmployer && c.taxMode == TaxMode.INDIVIDUAL_ELSTAM) {
                checks.add(Finding.info("ELSTAM_EMPLOYEE", "Bei individueller Besteuerung trägt der Arbeitnehmer die Lohnsteuer (keine Nettolohnvereinbarung unterstützt)."));
            }
        }

        // levies (no KV/PV/RV/AV contributions for short-term employees)
        int u1Max = used.get(RateKeys.U1_MAX_EMPLOYEES).intValue();
        boolean u1 = er.employeeCount <= u1Max && c.exceeds4Weeks;
        BigDecimal u1Amount = u1 ? Money.cents(gross.multiply(used.get(RateKeys.UMLAGE_U1_RATE))) : BigDecimal.ZERO;
        BigDecimal u2Amount = Money.cents(gross.multiply(used.get(RateKeys.UMLAGE_U2_RATE)));
        BigDecimal u3Amount = er.privateHousehold ? BigDecimal.ZERO : Money.cents(gross.multiply(used.get(RateKeys.INSOLVENZGELDUMLAGE_RATE)));
        if (!u1) {
            checks.add(Finding.info("U1_NONE", er.employeeCount > u1Max
                    ? "Keine Umlage U1: mehr als " + u1Max + " Beschäftigte (§ 1 AAG)."
                    : "Keine Umlage U1: Beschäftigung nicht länger als vier Wochen (kein Entgeltfortzahlungsanspruch, § 3 Abs. 3 EFZG)."));
        }
        BigDecimal bg = Money.cents(gross.multiply(Money.nz(c.bgHazardFactor)).multiply(Money.nz(er.bgBeitragsfuss))
                .divide(THOUSAND, 10, RoundingMode.HALF_UP));
        if (Money.nz(er.bgBeitragsfuss).signum() == 0 || Money.nz(c.bgHazardFactor).signum() == 0) {
            checks.add(Finding.info("BG_NONE", "Keine BG-Schätzung: Gefahrklasse oder Beitragsfuß nicht hinterlegt (Meldung im UV-Jahresmeldeverfahren trotzdem erforderlich)."));
        }

        BigDecimal taxes = lst.add(soli).add(kist);
        BigDecimal net = employerBears ? gross : gross.subtract(taxes);
        BigDecimal cost = gross.add(employerBears ? taxes : BigDecimal.ZERO).add(u1Amount).add(u2Amount).add(u3Amount).add(bg);

        PayrollRun run = new PayrollRun();
        run.employeeId = e.id;
        run.contractId = c.id;
        run.periodYear = in.year;
        run.periodMonth = in.month;
        run.periodStart = ps;
        run.periodEnd = pe;
        run.totalDaysWorked = periodDates.size();
        run.totalHours = hours.setScale(2, RoundingMode.HALF_UP);
        run.grossWage = gross;
        run.taxModeUsed = mode;
        run.lohnsteuerAmount = lst;
        run.soliAmount = soli;
        run.kirchensteuerAmount = kist;
        run.taxBorneByEmployer = employerBears;
        run.kvAmount = Money.ZERO;
        run.rvAmount = Money.ZERO;
        run.avAmount = Money.ZERO;
        run.pvAmount = Money.ZERO;
        run.u1Amount = u1Amount;
        run.u2Amount = u2Amount;
        run.u3Amount = u3Amount;
        run.bgEstimateAmount = bg;
        run.netPayout = Money.cents(net);
        run.totalEmployerCost = Money.cents(cost);
        run.ratesSnapshot = used.entrySet().stream().map(x -> x.getKey() + "=" + x.getValue().toPlainString())
                .collect(Collectors.joining("\n"));
        run.findings = checks.asText();

        int wd = workingDaysInYear(e, yearDates, in.year);
        int cd = calendarDaysInYear(e, in.allContracts.isEmpty() ? List.of(c) : in.allContracts, yearDates, in.year);
        return new PayrollResult(run, checks, flat, wd, cd, used);
    }
}
