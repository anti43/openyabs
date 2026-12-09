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
import java.util.LinkedHashMap;
import java.util.Map;
import org.openyabs.kurzfristig.model.PayrollRun;

/**
 * Result of a payroll calculation: the filled run, the checks, and whether the
 * run may be locked.
 */
public final class PayrollResult {

    public final PayrollRun run;
    public final CheckResult checks;
    public final FlatTaxAssessment flatTax;
    /**
     * working days in the calendar year (other employers + this employer)
     */
    public final int workingDaysInYear;
    /**
     * calendar days of employment in the calendar year (other employers + this
     * employer)
     */
    public final int calendarDaysInYear;
    /**
     * the statutory values used
     */
    public final Map<String, BigDecimal> ratesUsed;

    public PayrollResult(PayrollRun run, CheckResult checks, FlatTaxAssessment flatTax,
            int workingDaysInYear, int calendarDaysInYear, Map<String, BigDecimal> ratesUsed) {
        this.run = run;
        this.checks = checks;
        this.flatTax = flatTax;
        this.workingDaysInYear = workingDaysInYear;
        this.calendarDaysInYear = calendarDaysInYear;
        this.ratesUsed = new LinkedHashMap<>(ratesUsed);
    }

    /**
     * @return true if there are no errors: the run can be locked
     */
    public boolean canLock() {
        return !checks.hasErrors();
    }
}
