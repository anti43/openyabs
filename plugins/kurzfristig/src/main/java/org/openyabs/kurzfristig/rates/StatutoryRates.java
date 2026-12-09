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
 * Versioned statutory values (minimum wage, limits, tax and levy rates): the
 * value valid on a day is the one with the latest {@code valid_from} on or
 * before it. Changes of the law are new rows, not new code.
 */
public interface StatutoryRates {

    /**
     * @param key one of {@link RateKeys}
     * @param on the day the value is needed for
     * @return the value
     * @throws MissingRateException if no value is valid on that day
     */
    BigDecimal value(String key, LocalDate on);

    default int intValue(String key, LocalDate on) {
        return value(key, on).intValue();
    }

    /**
     * Thrown if a statutory value is missing for a day.
     */
    final class MissingRateException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public MissingRateException(String key, LocalDate on) {
            super("Keine gesetzliche Rechengröße '" + key + "' gültig am " + on
                    + " – bitte in der Tabelle payroll_statutory_rates (Einstellungen › Rechengrößen) pflegen.");
        }
    }
}
