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

/**
 * A result of a check: an information, a warning, or an error that blocks the
 * short-term (social-security-free) payroll.
 *
 * @param severity how serious it is
 * @param code stable code (tests, export)
 * @param message German message for the user
 */
public record Finding(Severity severity, String code, String message) {

    public enum Severity {
        INFO("Hinweis"),
        WARNING("Warnung"),
        ERROR("Fehler");

        private final String label;

        Severity(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public static Finding info(String code, String message) {
        return new Finding(Severity.INFO, code, message);
    }

    public static Finding warning(String code, String message) {
        return new Finding(Severity.WARNING, code, message);
    }

    public static Finding error(String code, String message) {
        return new Finding(Severity.ERROR, code, message);
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }

    @Override
    public String toString() {
        return severity.label() + " [" + code + "]: " + message;
    }
}
