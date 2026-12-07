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
package org.openyabs.pruefung.engine;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Physical units, dimensions, and exact intra-dimension conversion factors for
 * rule package format 1.2 (matching {@code DIMENSIONEN} in {@code pruefe_regelpaket_v1.2.py}).
 */
public final class UnitSystem {

    private static final class UnitDef {

        final String dimension;
        final double toBaseFactor;

        UnitDef(String dimension, double toBaseFactor) {
            this.dimension = dimension;
            this.toBaseFactor = toBaseFactor;
        }
    }

    private static final Map<String, UnitDef> UNITS;

    static {
        Map<String, UnitDef> m = new LinkedHashMap<String, UnitDef>();
        m.put("1", new UnitDef("dimensionslos", 1.0));
        m.put("Prozent", new UnitDef("prozent", 1.0));

        // Resistance (base: Ohm)
        m.put("mOhm", new UnitDef("widerstand", 1e-3));
        m.put("Ohm", new UnitDef("widerstand", 1.0));
        m.put("kOhm", new UnitDef("widerstand", 1e3));
        m.put("MOhm", new UnitDef("widerstand", 1e6));
        m.put("GOhm", new UnitDef("widerstand", 1e9));

        // Voltage (base: V)
        m.put("mV", new UnitDef("spannung", 1e-3));
        m.put("V", new UnitDef("spannung", 1.0));

        // Current (base: A)
        m.put("mA", new UnitDef("strom", 1e-3));
        m.put("A", new UnitDef("strom", 1.0));
        m.put("kA", new UnitDef("strom", 1e3));

        // Time (base: s)
        m.put("ms", new UnitDef("zeit", 1e-3));
        m.put("s", new UnitDef("zeit", 1.0));

        // Frequency
        m.put("Hz", new UnitDef("frequenz", 1.0));

        // Temperatures (deliberately separate dimensions per spec 2.2)
        m.put("Grad_C", new UnitDef("temperatur", 1.0));
        m.put("K", new UnitDef("temperaturdifferenz", 1.0));

        // Geometry
        m.put("mm2", new UnitDef("querschnitt", 1.0));
        m.put("m", new UnitDef("laenge", 1.0));

        // Duration (base: Monate)
        m.put("Monate", new UnitDef("dauer", 1.0));
        m.put("Jahre", new UnitDef("dauer", 12.0));

        UNITS = Collections.unmodifiableMap(m);
    }

    private UnitSystem() {
    }

    public static boolean isKnownUnit(String unit) {
        return unit != null && UNITS.containsKey(unit);
    }

    public static Set<String> knownUnits() {
        return UNITS.keySet();
    }

    public static String dimensionOf(String unit) {
        UnitDef d = unit == null ? null : UNITS.get(unit);
        return d == null ? null : d.dimension;
    }

    public static boolean sameDimension(String u1, String u2) {
        if (u1 == null && u2 == null) {
            return true;
        }
        if (u1 == null || u2 == null) {
            return false;
        }
        UnitDef d1 = UNITS.get(u1);
        UnitDef d2 = UNITS.get(u2);
        return d1 != null && d2 != null && d1.dimension.equals(d2.dimension);
    }

    /**
     * Converts {@code value} from {@code fromUnit} to {@code toUnit} within the
     * same physical dimension.
     *
     * @throws IllegalArgumentException if either unit is unknown or dimensions differ
     */
    public static double convert(double value, String fromUnit, String toUnit) {
        if (fromUnit == null && toUnit == null) {
            return value;
        }
        if (fromUnit != null && fromUnit.equals(toUnit)) {
            return value;
        }
        UnitDef from = fromUnit == null ? null : UNITS.get(fromUnit);
        UnitDef to = toUnit == null ? null : UNITS.get(toUnit);
        if (from == null || to == null) {
            throw new IllegalArgumentException("Unknown unit in conversion: " + fromUnit + " -> " + toUnit);
        }
        if (!from.dimension.equals(to.dimension)) {
            throw new IllegalArgumentException(
                    "Incompatible unit dimensions: " + fromUnit + " (" + from.dimension
                    + ") -> " + toUnit + " (" + to.dimension + ")");
        }
        return value * (from.toBaseFactor / to.toBaseFactor);
    }
}
