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
package org.openyabs.kurzfristig.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * A monthly payroll run of one contract (table
 * {@code short_term_payroll_run}).
 */
public final class PayrollRun {

    public long id;
    public long employeeId;
    public long contractId;
    public int periodYear;
    public int periodMonth;
    public LocalDate periodStart;
    public LocalDate periodEnd;
    public int totalDaysWorked;
    public BigDecimal totalHours = BigDecimal.ZERO;
    public BigDecimal grossWage = BigDecimal.ZERO;
    public TaxMode taxModeUsed = TaxMode.FLAT_25_PERCENT;
    public BigDecimal lohnsteuerAmount = BigDecimal.ZERO;
    public BigDecimal soliAmount = BigDecimal.ZERO;
    public BigDecimal kirchensteuerAmount = BigDecimal.ZERO;
    public boolean taxBorneByEmployer = true;
    public BigDecimal kvAmount = BigDecimal.ZERO;
    public BigDecimal rvAmount = BigDecimal.ZERO;
    public BigDecimal avAmount = BigDecimal.ZERO;
    public BigDecimal pvAmount = BigDecimal.ZERO;
    public BigDecimal u1Amount = BigDecimal.ZERO;
    public BigDecimal u2Amount = BigDecimal.ZERO;
    public BigDecimal u3Amount = BigDecimal.ZERO;
    public BigDecimal bgEstimateAmount = BigDecimal.ZERO;
    public BigDecimal netPayout = BigDecimal.ZERO;
    public BigDecimal totalEmployerCost = BigDecimal.ZERO;
    /**
     * the statutory values the run was calculated with (key=value lines)
     */
    public String ratesSnapshot = "";
    /**
     * findings of the calculation (one per line)
     */
    public String findings = "";
    public String status = "DRAFT";
    public LocalDateTime lockedAt;
    public String lockedBy = "";
    /**
     * SHA-256 over the locked values (GoBD: unchangeable after locking)
     */
    public String contentHash = "";
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;

    public boolean isLocked() {
        return lockedAt != null || "LOCKED".equals(status);
    }

    public BigDecimal totalTax() {
        return lohnsteuerAmount.add(soliAmount).add(kirchensteuerAmount);
    }

    public BigDecimal totalUmlagen() {
        return u1Amount.add(u2Amount).add(u3Amount);
    }

    public String periodLabel() {
        return String.format("%02d/%04d", periodMonth, periodYear);
    }
}
