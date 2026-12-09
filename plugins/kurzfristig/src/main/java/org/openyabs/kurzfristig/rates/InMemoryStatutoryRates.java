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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * {@link StatutoryRates} over a list of {@link RateEntry} rows (loaded from the
 * database, or the defaults of {@link #defaults()} – the same values as the
 * seed migration).
 */
public final class InMemoryStatutoryRates implements StatutoryRates {

    private final List<RateEntry> entries;

    public InMemoryStatutoryRates(List<RateEntry> entries) {
        List<RateEntry> copy = new ArrayList<>(entries == null ? List.of() : entries);
        copy.sort(Comparator.comparing(RateEntry::key).thenComparing(RateEntry::validFrom));
        this.entries = Collections.unmodifiableList(copy);
    }

    public List<RateEntry> entries() {
        return entries;
    }

    @Override
    public BigDecimal value(String key, LocalDate on) {
        RateEntry best = null;
        for (RateEntry e : entries) {
            if (e.key().equals(key) && !e.validFrom().isAfter(on)
                    && (best == null || e.validFrom().isAfter(best.validFrom()))) {
                best = e;
            }
        }
        if (best == null) {
            throw new MissingRateException(key, on);
        }
        return best.value();
    }

    /**
     * @return the statutory values 2026 and 2027 (as in
     * {@code V2__seed_statutory_rates.sql})
     */
    public static InMemoryStatutoryRates defaults() {
        return new InMemoryStatutoryRates(defaultEntries());
    }

    public static List<RateEntry> defaultEntries() {
        List<RateEntry> l = new ArrayList<>();
        for (int year : new int[]{2026, 2027}) {
            LocalDate from = LocalDate.of(year, 1, 1);
            boolean y26 = year == 2026;
            l.add(e(RateKeys.MIN_WAGE_HOURLY, from, y26 ? "13.90" : "14.60", "EUR", "§ 1 Abs. 2 MiLoG, MiLoV5",
                    "Gesetzlicher Mindestlohn je Zeitstunde"));
            l.add(e(RateKeys.GERINGFUEGIGKEITSGRENZE_MONTHLY, from, y26 ? "603.00" : "633.00", "EUR", "§ 8 Abs. 1a SGB IV",
                    "Geringfügigkeitsgrenze (Mindestlohn x 130 / 3)"));
            l.add(e(RateKeys.FLAT_TAX_RATE, from, "0.25", "RATE", "§ 40a Abs. 1 EStG", "Pauschale Lohnsteuer kurzfristig Beschäftigte"));
            l.add(e(RateKeys.SOLI_RATE, from, "0.055", "RATE", "§ 4 SolZG", "Solidaritätszuschlag auf die (pauschale) Lohnsteuer"));
            l.add(e(RateKeys.FLAT_TAX_MAX_CONSECUTIVE_DAYS, from, "18", "DAYS", "§ 40a Abs. 1 Satz 2 Nr. 1 EStG",
                    "Höchstens zusammenhängende Arbeitstage für die Pauschalierung"));
            l.add(e(RateKeys.FLAT_TAX_MAX_DAILY_WAGE, from, "150.00", "EUR", "§ 40a Abs. 1 Satz 2 Nr. 1 EStG",
                    "Höchster durchschnittlicher Arbeitslohn je Arbeitstag"));
            l.add(e(RateKeys.FLAT_TAX_MAX_HOURLY_WAGE, from, "19.00", "EUR", "§ 40a Abs. 4 Nr. 1 EStG",
                    "Höchster durchschnittlicher Stundenlohn für die Pauschalierung"));
            l.add(e(RateKeys.UMLAGE_U1_RATE, from, "0.0080", "RATE", "§ 7 AAG", "Umlage U1 (Minijob-Zentrale)"));
            l.add(e(RateKeys.UMLAGE_U2_RATE, from, "0.0022", "RATE", "§ 7 AAG", "Umlage U2 (Minijob-Zentrale)"));
            l.add(e(RateKeys.INSOLVENZGELDUMLAGE_RATE, from, "0.0015", "RATE", "§ 360 SGB III", "Insolvenzgeldumlage U3"));
            l.add(e(RateKeys.SHORT_TERM_MAX_WORKING_DAYS, from, "70", "DAYS", "§ 8 Abs. 1 Nr. 2 SGB IV",
                    "Zeitgrenze kurzfristige Beschäftigung (weniger als 5 Tage je Woche)"));
            l.add(e(RateKeys.SHORT_TERM_MAX_CALENDAR_DAYS, from, "90", "DAYS", "§ 8 Abs. 1 Nr. 2 SGB IV",
                    "Zeitgrenze 3 Monate (90 Kalendertage) bei mind. 5 Tagen je Woche"));
            l.add(e(RateKeys.SHORT_TERM_WARN_WORKING_DAYS, from, "60", "DAYS", "Plugin",
                    "Frühwarnung Arbeitstage"));
            l.add(e(RateKeys.SHORT_TERM_WARN_CALENDAR_DAYS, from, "75", "DAYS", "Plugin",
                    "Frühwarnung Kalendertage (2,5 Monate)"));
            l.add(e(RateKeys.FRAMEWORK_MIN_GAP_MONTHS, from, "2", "MONTHS", "Geringfügigkeits-Richtlinien",
                    "Mindestpause zwischen zwei Rahmenvereinbarungen"));
            l.add(e(RateKeys.U1_MAX_EMPLOYEES, from, "30", "COUNT", "§ 1 Abs. 1 AAG",
                    "Höchstzahl Beschäftigte für das U1-Verfahren"));
        }
        return l;
    }

    private static RateEntry e(String key, LocalDate from, String value, String unit, String legal, String desc) {
        return new RateEntry(0, key, from, new BigDecimal(value), unit, legal, desc);
    }
}
