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
 * How a short-term employee is insured for health: since 2022 a mandatory
 * statement in the DEÜV registration of short-term employees.
 */
public enum HealthInsuranceType {
    STATUTORY("Gesetzlich versichert"),
    PRIVATE("Privat versichert / nicht gesetzlich");

    private final String label;

    HealthInsuranceType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static HealthInsuranceType parse(String s) {
        return "PRIVATE".equalsIgnoreCase(s == null ? "" : s.trim()) ? PRIVATE : STATUTORY;
    }

    @Override
    public String toString() {
        return label;
    }
}
