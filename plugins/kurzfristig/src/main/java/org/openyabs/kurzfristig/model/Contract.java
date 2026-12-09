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
import java.time.format.DateTimeFormatter;

/**
 * A short-term contract (table {@code short_term_contract}).
 */
public final class Contract {

    public long id;
    public long employeeId;
    public String contractNumber = "";
    public LocalDate startDate;
    public LocalDate endDate;
    public ContractType contractType = ContractType.FIXED_TERM;
    public BigDecimal agreedHourlyWage = BigDecimal.ZERO;
    public TaxMode taxMode = TaxMode.FLAT_25_PERCENT;
    /**
     * flat tax borne by the employer (the rule) instead of the employee
     */
    public boolean taxBorneByEmployer = true;
    /**
     * hired at an unforeseeable moment because it was immediately necessary
     * (§ 40a Abs. 1 Satz 2 Nr. 2 EStG): the daily wage limit does not apply
     */
    public boolean emergencyHire;
    /**
     * Sofortmeldung (§ 28a Abs. 4 SGB IV) required in the employer's sector
     */
    public boolean sofortmeldungRequired;
    /**
     * Gefahrtarifstelle of the Berufsgenossenschaft
     */
    public String bgHazardClass = "";
    /**
     * Gefahrklasse (factor) of the Gefahrtarifstelle
     */
    public BigDecimal bgHazardFactor = BigDecimal.ZERO;
    /**
     * the employment is planned for more than four weeks (U1, continued pay
     * in case of illness § 3 Abs. 3 EFZG)
     */
    public boolean exceeds4Weeks;
    /**
     * working days per week: from 5 days the three-months limit applies,
     * below it the 70-working-days limit
     */
    public int daysPerWeek = 5;
    /**
     * expected monthly wage (Berufsmäßigkeit), null: the wage of the period
     */
    public BigDecimal expectedMonthlyWage;
    public String jobDescription = "";
    public String status = "ACTIVE";
    public LocalDate deuevRegisteredOn;
    public LocalDate deuevDeregisteredOn;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;

    /**
     * @return true if the end date was more than four weeks after the start
     */
    public boolean spansMoreThan4Weeks() {
        return startDate != null && endDate != null && endDate.isAfter(startDate.plusWeeks(4).minusDays(1));
    }

    public boolean covers(LocalDate d) {
        return d != null && startDate != null && !d.isBefore(startDate) && (endDate == null || !d.isAfter(endDate));
    }

    @Override
    public String toString() {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("dd.MM.yyyy");
        String nr = contractNumber == null || contractNumber.isBlank() ? "#" + id : contractNumber;
        return nr + " (" + (startDate == null ? "?" : f.format(startDate)) + " – "
                + (endDate == null ? "offen" : f.format(endDate)) + ", " + contractType.label() + ")";
    }
}
