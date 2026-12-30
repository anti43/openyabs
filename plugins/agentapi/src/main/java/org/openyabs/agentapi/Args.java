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
package org.openyabs.agentapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.Iterator;
import java.util.Set;

/**
 * The arguments of a tool call, checked strictly: unknown names, wrong types
 * and values that do not fit are refused, never guessed or cut off
 */
final class Args {

    private final JsonNode node;
    private final String path;

    Args(JsonNode node, String path) throws ToolException {
        if (node == null || !node.isObject()) {
            throw ToolException.invalid((path.isEmpty() ? "The arguments" : path) + " must be a JSON object.");
        }
        this.node = node;
        this.path = path.isEmpty() ? "" : path + ".";
    }

    /**
     * Refuses arguments that are not in the schema (a misspelled field must
     * not be dropped silently)
     */
    void allowOnly(Set<String> names) throws ToolException {
        for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
            String n = it.next();
            if (!names.contains(n)) {
                throw ToolException.invalid("Unknown argument \"" + path + n + "\". Allowed: " + String.join(", ", names) + ".");
            }
        }
    }

    void allowOnly(ObjectNode schema) throws ToolException {
        Set<String> names = new java.util.LinkedHashSet<String>();
        schema.path("properties").fieldNames().forEachRemaining(names::add);
        allowOnly(names);
    }

    boolean has(String name) {
        return node.hasNonNull(name);
    }

    JsonNode raw(String name) {
        return node.path(name);
    }

    /**
     * @return the text without surrounding blanks, null if not given
     */
    String text(String name, int max) throws ToolException {
        if (!has(name)) {
            return null;
        }
        JsonNode v = node.get(name);
        if (!v.isTextual()) {
            throw ToolException.invalid(path + name + " must be a string.");
        }
        String s = v.textValue().trim();
        if (s.length() > max) {
            throw ToolException.invalid(path + name + " is too long (" + s.length() + " characters, at most " + max + ").");
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') {
                throw ToolException.invalid(path + name + " contains control characters.");
            }
        }
        return s;
    }

    Integer integer(String name, int min, int max) throws ToolException {
        if (!has(name)) {
            return null;
        }
        JsonNode v = node.get(name);
        if (!v.isIntegralNumber() || !v.canConvertToInt() || v.intValue() < min || v.intValue() > max) {
            throw ToolException.invalid(path + name + " must be a whole number from " + min + " to " + max + ".");
        }
        return v.intValue();
    }

    /**
     * @return the id of a record
     */
    int id(String name) throws ToolException {
        Integer i = integer(name, 1, Integer.MAX_VALUE);
        if (i == null) {
            throw ToolException.invalid(path + name + " is required.");
        }
        return i;
    }

    /**
     * @param decimals at most so many decimals (more are refused, not rounded)
     */
    BigDecimal number(String name, String min, String max, int decimals) throws ToolException {
        if (!has(name)) {
            return null;
        }
        JsonNode v = node.get(name);
        if (!v.isNumber()) {
            throw ToolException.invalid(path + name + " must be a number.");
        }
        BigDecimal d = v.decimalValue();
        if (d.compareTo(new BigDecimal(min)) < 0 || d.compareTo(new BigDecimal(max)) > 0) {
            throw ToolException.invalid(path + name + " must be from " + min + " to " + max + ".");
        }
        if (d.stripTrailingZeros().scale() > decimals) {
            throw ToolException.invalid(path + name + " may have at most " + decimals + " decimals.");
        }
        return d;
    }

    Boolean bool(String name) throws ToolException {
        if (!has(name)) {
            return null;
        }
        if (!node.get(name).isBoolean()) {
            throw ToolException.invalid(path + name + " must be true or false.");
        }
        return node.get(name).booleanValue();
    }

    LocalDate date(String name) throws ToolException {
        String s = text(name, 10);
        if (s == null) {
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(s);
            if (d.getYear() < 1990 || d.getYear() > 2100) {
                throw ToolException.invalid(path + name + " is not plausible: " + s);
            }
            return d;
        } catch (DateTimeParseException e) {
            throw ToolException.invalid(path + name + " must be a date as YYYY-MM-DD.");
        }
    }

    static Date toDate(LocalDate d) {
        return Date.from(d.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }
}
