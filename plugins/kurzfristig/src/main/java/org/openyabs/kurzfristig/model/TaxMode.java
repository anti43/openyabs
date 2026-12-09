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

/**
 * Wage tax procedure.
 */
public enum TaxMode {
    /**
     * 25 % flat wage tax according to § 40a Abs. 1 EStG
     */
    FLAT_25_PERCENT("Pauschalsteuer 25 % (§ 40a Abs. 1 EStG)"),
    /**
     * individual taxation according to the ELStAM of the employee
     */
    INDIVIDUAL_ELSTAM("Individuelle Besteuerung (ELStAM)");

    private final String label;

    TaxMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static TaxMode parse(String s) {
        return "INDIVIDUAL_ELSTAM".equalsIgnoreCase(s == null ? "" : s.trim()) ? INDIVIDUAL_ELSTAM : FLAT_25_PERCENT;
    }

    @Override
    public String toString() {
        return label;
    }
}
