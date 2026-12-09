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
package org.openyabs.kurzfristig.rates;

import java.util.List;

/**
 * Keys of the statutory values in {@code payroll_statutory_rates}.
 */
public final class RateKeys {

    public static final String MIN_WAGE_HOURLY = "min_wage_hourly";
    public static final String GERINGFUEGIGKEITSGRENZE_MONTHLY = "geringfuegigkeitsgrenze_monthly";
    public static final String FLAT_TAX_RATE = "flat_tax_rate";
    public static final String SOLI_RATE = "soli_rate";
    public static final String FLAT_TAX_MAX_CONSECUTIVE_DAYS = "flat_tax_max_consecutive_days";
    public static final String FLAT_TAX_MAX_DAILY_WAGE = "flat_tax_max_daily_wage";
    public static final String FLAT_TAX_MAX_HOURLY_WAGE = "flat_tax_max_hourly_wage";
    public static final String UMLAGE_U1_RATE = "umlage_u1_rate";
    public static final String UMLAGE_U2_RATE = "umlage_u2_rate";
    public static final String INSOLVENZGELDUMLAGE_RATE = "insolvenzgeldumlage_rate";
    public static final String SHORT_TERM_MAX_WORKING_DAYS = "short_term_max_working_days";
    public static final String SHORT_TERM_MAX_CALENDAR_DAYS = "short_term_max_calendar_days";
    public static final String SHORT_TERM_WARN_WORKING_DAYS = "short_term_warn_working_days";
    public static final String SHORT_TERM_WARN_CALENDAR_DAYS = "short_term_warn_calendar_days";
    public static final String FRAMEWORK_MIN_GAP_MONTHS = "framework_min_gap_months";
    public static final String U1_MAX_EMPLOYEES = "u1_max_employees";

    public static final List<String> ALL = List.of(
            MIN_WAGE_HOURLY, GERINGFUEGIGKEITSGRENZE_MONTHLY, FLAT_TAX_RATE, SOLI_RATE,
            FLAT_TAX_MAX_CONSECUTIVE_DAYS, FLAT_TAX_MAX_DAILY_WAGE, FLAT_TAX_MAX_HOURLY_WAGE,
            UMLAGE_U1_RATE, UMLAGE_U2_RATE, INSOLVENZGELDUMLAGE_RATE,
            SHORT_TERM_MAX_WORKING_DAYS, SHORT_TERM_MAX_CALENDAR_DAYS,
            SHORT_TERM_WARN_WORKING_DAYS, SHORT_TERM_WARN_CALENDAR_DAYS,
            FRAMEWORK_MIN_GAP_MONTHS, U1_MAX_EMPLOYEES);

    private RateKeys() {
    }
}
