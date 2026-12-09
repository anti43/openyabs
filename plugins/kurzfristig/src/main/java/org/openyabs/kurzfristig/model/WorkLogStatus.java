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
 * Status of a daily time record (§ 17 MiLoG). {@link #LOCKED} records belong to
 * a locked payroll run and can not be changed any more (GoBD).
 */
public enum WorkLogStatus {
    DRAFT("Entwurf"),
    APPROVED("Freigegeben"),
    LOCKED("Festgeschrieben");

    private final String label;

    WorkLogStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static WorkLogStatus parse(String s) {
        for (WorkLogStatus g : values()) {
            if (g.name().equalsIgnoreCase(s == null ? "" : s.trim())) {
                return g;
            }
        }
        return DRAFT;
    }

    @Override
    public String toString() {
        return label;
    }
}
