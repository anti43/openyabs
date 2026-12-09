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
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Rounding and formatting of amounts.
 */
public final class Money {

    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private Money() {
    }

    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /**
     * commercial rounding to cents
     */
    public static BigDecimal cents(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * cents, fractions of a cent dropped (§ 4 Satz 3 SolZG, church tax laws)
     */
    public static BigDecimal centsDown(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.DOWN);
    }

    /**
     * German format, e.g. 1.234,50
     */
    public static String de(BigDecimal v) {
        DecimalFormat f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.GERMANY));
        return f.format(cents(v));
    }

    /**
     * German format without thousands separator (CSV), e.g. 1234,50
     */
    public static String csv(BigDecimal v) {
        return cents(v).toPlainString().replace('.', ',');
    }

    /**
     * German format of a rate in percent, e.g. 0.0022 -> 0,22
     */
    public static String percent(BigDecimal rate) {
        BigDecimal p = nz(rate).multiply(BigDecimal.valueOf(100)).stripTrailingZeros();
        if (p.scale() < 2) {
            p = p.setScale(2, RoundingMode.HALF_UP);
        }
        return p.toPlainString().replace('.', ',');
    }

    public static BigDecimal parse(String s) {
        if (s == null || s.trim().isEmpty()) {
            return BigDecimal.ZERO;
        }
        String t = s.trim().replace("€", "").replace(" ", "");
        if (t.contains(",")) {
            t = t.replace(".", "").replace(',', '.');
        }
        return new BigDecimal(t);
    }
}
