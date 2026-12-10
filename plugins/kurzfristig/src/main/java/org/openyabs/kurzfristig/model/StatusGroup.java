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
 * Status group of a short-term employee (Personalfragebogen, relevant for the
 * assessment of Berufsmäßigkeit).
 */
public enum StatusGroup {
    PUPIL("Schüler/in"),
    STUDENT("Student/in"),
    PENSIONER("Rentner/in"),
    MAIN_JOB_EMPLOYED("Arbeitnehmer/in mit Hauptbeschäftigung"),
    UNEMPLOYED("Arbeitslos / arbeitsuchend gemeldet"),
    GAP_PERIOD("Zwischen Schule und Studium/Ausbildung"),
    OTHER("Sonstige");

    private final String label;

    StatusGroup(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static StatusGroup parse(String s) {
        for (StatusGroup g : values()) {
            if (g.name().equalsIgnoreCase(s == null ? "" : s.trim())) {
                return g;
            }
        }
        return OTHER;
    }

    @Override
    public String toString() {
        return label;
    }
}
