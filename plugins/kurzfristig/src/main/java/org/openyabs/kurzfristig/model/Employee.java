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
import java.time.Period;

/**
 * Master data of a short-term employee (table {@code short_term_employee}).
 */
public final class Employee {

    public long id;
    /**
     * optional link to a YaBS contact (template fields, search)
     */
    public Integer contactId;
    public String personnelNumber = "";
    public String firstName = "";
    public String lastName = "";
    public String birthName = "";
    public LocalDate birthDate;
    public String birthPlace = "";
    public String nationality = "deutsch";
    public String gender = "";
    public String street = "";
    public String zip = "";
    public String city = "";
    public String country = "DE";
    /**
     * steuerliche Identifikationsnummer (11 digits)
     */
    public String taxId = "";
    /**
     * Sozialversicherungs-/Rentenversicherungsnummer (12 characters)
     */
    public String svNumber = "";
    public String iban = "";
    public String bic = "";
    public String accountHolder = "";
    public StatusGroup statusGroup = StatusGroup.OTHER;
    public boolean berufsmaessig;
    public boolean churchTaxLiable;
    /**
     * church tax rate for individual taxation (0.08 or 0.09)
     */
    public BigDecimal churchTaxRate = BigDecimal.ZERO;
    /**
     * religion for church tax (ev, rk, ak, ...), empty if none
     */
    public String churchDenomination = "";
    public boolean under18NoTraining;
    /**
     * working days with other employers in the current calendar year
     * (Personalfragebogen)
     */
    public int priorDaysOtherEmployers;
    /**
     * months with other employers in the current calendar year
     */
    public BigDecimal priorMonthsOtherEmployers = BigDecimal.ZERO;
    /**
     * calendar year the two prior-employment values refer to
     */
    public int priorEmploymentYear = LocalDate.now().getYear();
    public HealthInsuranceType healthInsuranceType = HealthInsuranceType.STATUTORY;
    public String healthInsurer = "";
    public boolean active = true;
    public String notes = "";
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;

    public String fullName() {
        return (safe(firstName) + " " + safe(lastName)).trim();
    }

    /**
     * @param on
     * @return the age on the date, or -1 if the birth date is unknown
     */
    public int ageOn(LocalDate on) {
        if (birthDate == null || on == null) {
            return -1;
        }
        return Period.between(birthDate, on).getYears();
    }

    /**
     * @param year
     * @return prior working days with other employers for that calendar year
     * (0 if the declaration refers to another year)
     */
    public int priorDaysFor(int year) {
        return priorEmploymentYear == year ? Math.max(0, priorDaysOtherEmployers) : 0;
    }

    /**
     * @param year
     * @return prior months with other employers for that calendar year
     */
    public BigDecimal priorMonthsFor(int year) {
        return priorEmploymentYear == year && priorMonthsOtherEmployers != null ? priorMonthsOtherEmployers : BigDecimal.ZERO;
    }

    static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    @Override
    public String toString() {
        String n = fullName();
        return personnelNumber == null || personnelNumber.isBlank() ? n : personnelNumber + " – " + n;
    }
}
