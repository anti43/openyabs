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

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One row of {@code payroll_statutory_rates}.
 *
 * @param id database id (0 if new)
 * @param key the key, see {@link RateKeys}
 * @param validFrom first day of validity
 * @param value the value
 * @param unit EUR, RATE, DAYS, MONTHS, COUNT
 * @param legalBasis optional source note (not shown, empty by default)
 * @param description German description
 */
public record RateEntry(long id, String key, LocalDate validFrom, BigDecimal value, String unit,
        String legalBasis, String description) {

}
