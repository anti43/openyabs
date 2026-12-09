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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.WorkLog;

/**
 * Everything the {@link ShortTermPayrollCalculator} needs for one monthly
 * payroll run of one contract. No database access: the caller collects it.
 */
public final class PayrollInput {

    public Employee employee;
    public Contract contract;
    /**
     * all contracts of the employee (framework gaps, months in the year)
     */
    public List<Contract> allContracts = new ArrayList<>();
    /**
     * the time records of the contract in the period
     */
    public List<WorkLog> periodLogs = new ArrayList<>();
    /**
     * the days worked in the calendar year with this employer, over all
     * contracts (including the period)
     */
    public Set<LocalDate> workDatesInYear = new TreeSet<>();
    /**
     * all days worked on this contract (consecutive days for the flat tax); if
     * empty, those of the period
     */
    public Set<LocalDate> contractWorkDates = new TreeSet<>();
    public EmployerSettings employer = new EmployerSettings();
    public int year;
    public int month;
    /**
     * wage tax according to ELStAM (individual taxation), from the
     * employer's wage tax calculation; null: not determined yet
     */
    public BigDecimal elstamLohnsteuer;
    /**
     * solidarity surcharge according to ELStAM (usually 0 because of the
     * exemption limit)
     */
    public BigDecimal elstamSoli;

    public LocalDate periodStart() {
        return LocalDate.of(year, month, 1);
    }

    public LocalDate periodEnd() {
        return periodStart().withDayOfMonth(periodStart().lengthOfMonth());
    }

    public PayrollInput workDates(Collection<LocalDate> dates) {
        workDatesInYear.addAll(dates);
        return this;
    }
}
