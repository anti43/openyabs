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
 * Kinds of electronic payroll records (Entgeltunterlagen, § 8 BVV).
 */
public enum DocumentType {
    PERSONALFRAGEBOGEN("Personalfragebogen", 6),
    STATUS_PROOF("Statusnachweis (Schul-/Studienbescheinigung, Rentenbescheid ...)", 6),
    CONTRACT("Arbeitsvertrag / Rahmenvereinbarung", 6),
    TIME_SHEET("Arbeitszeitnachweis (§ 17 MiLoG)", 6),
    PAYSLIP("Entgeltabrechnung (§ 108 GewO)", 8),
    DEUEV_RECEIPT("DEÜV-Meldebestätigung / Sofortmeldung", 6);

    private final String label;
    private final int retentionYears;

    DocumentType(String label, int retentionYears) {
        this.label = label;
        this.retentionYears = retentionYears;
    }

    public String label() {
        return label;
    }

    /**
     * @return years after the end of the calendar year of the document for
     * which it is kept (§ 41 Abs. 1 EStG: 6 years for the Lohnkonto, § 147 AO:
     * 8 years for accounting vouchers); § 28f SGB IV and § 17 MiLoG require
     * less, the longest period wins
     */
    public int retentionYears() {
        return retentionYears;
    }

    public static DocumentType parse(String s) {
        for (DocumentType g : values()) {
            if (g.name().equalsIgnoreCase(s == null ? "" : s.trim())) {
                return g;
            }
        }
        throw new IllegalArgumentException("Unbekannter Dokumenttyp: " + s);
    }

    @Override
    public String toString() {
        return label;
    }
}
