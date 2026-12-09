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
 * Kind of short-term contract.
 */
public enum ContractType {
    FIXED_TERM("Befristeter Vertrag"),
    FRAMEWORK_AGREEMENT("Rahmenvereinbarung (Abruf)");

    private final String label;

    ContractType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static ContractType parse(String s) {
        return "FRAMEWORK_AGREEMENT".equalsIgnoreCase(s == null ? "" : s.trim()) ? FRAMEWORK_AGREEMENT : FIXED_TERM;
    }

    @Override
    public String toString() {
        return label;
    }
}
