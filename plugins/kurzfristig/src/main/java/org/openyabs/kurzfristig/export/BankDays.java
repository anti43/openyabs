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
package org.openyabs.kurzfristig.export;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

/**
 * Bank working days for the due dates of social security: Monday to Friday
 * without the nationwide public holidays and without 24 and 31 December.
 */
public final class BankDays {

    private BankDays() {
    }

    public static boolean isBankDay(LocalDate d) {
        if (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) {
            return false;
        }
        return !holidays(d.getYear()).contains(d);
    }

    /**
     * @param year
     * @param month
     * @param n 1 = last, 3 = third last ...
     * @return the n-th last bank working day of the month
     */
    public static LocalDate nthLastBankDay(int year, int month, int n) {
        LocalDate d = LocalDate.of(year, month, 1).withDayOfMonth(LocalDate.of(year, month, 1).lengthOfMonth());
        int found = 0;
        while (true) {
            if (isBankDay(d)) {
                found++;
                if (found == n) {
                    return d;
                }
            }
            d = d.minusDays(1);
        }
    }

    public static Set<LocalDate> holidays(int year) {
        Set<LocalDate> h = new HashSet<>();
        LocalDate easter = easterSunday(year);
        h.add(LocalDate.of(year, 1, 1));
        h.add(easter.minusDays(2));
        h.add(easter.plusDays(1));
        h.add(LocalDate.of(year, 5, 1));
        h.add(easter.plusDays(39));
        h.add(easter.plusDays(50));
        h.add(LocalDate.of(year, 10, 3));
        h.add(LocalDate.of(year, 12, 24));
        h.add(LocalDate.of(year, 12, 25));
        h.add(LocalDate.of(year, 12, 26));
        h.add(LocalDate.of(year, 12, 31));
        return h;
    }

    /**
     * Easter Sunday (Gregorian calendar, anonymous algorithm).
     */
    public static LocalDate easterSunday(int y) {
        int a = y % 19;
        int b = y / 100;
        int c = y % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31;
        int day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(y, month, day);
    }
}
