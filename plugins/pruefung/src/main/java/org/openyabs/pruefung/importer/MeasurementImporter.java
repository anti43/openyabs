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
package org.openyabs.pruefung.importer;

import java.util.List;

/**
 * SPI for importing electrical measurement values from vendor test-instrument
 * CSV exports (M4: e.g. Benning, Gossen Metrawatt, Fluke).
 */
public interface MeasurementImporter {

    String vendorName();

    boolean supportsHeader(String headerLine);

    List<ImportedMeasurement> parseCsv(String csvContent);

    final class ImportedMeasurement {

        public String circuitNumber;
        public String circuitLabel;
        public String instrumentSerial;
        public Double rLoOhm;
        public String rLoQualifier = "=";
        public Double rIsoMOhm;
        public String rIsoQualifier = "=";
        public Double isoTestVoltageV;
        public Double zSOhm;
        public String zSQualifier = "=";
        public Double zIOhm;
        public Double iKA;
        public Double rcdTaMs;
        public String rcdTaQualifier = "=";
        public Double rcdIaMa;
        public Double rcdUbV;
        public int sourceLineNumber;
    }

    /**
     * Parses a German/English numeric measurement token with optional
     * {@code >} / {@code <} qualifier and optional unit suffix.
     */
    record ParsedValue(Double value, String qualifier, String unitSuffix) {
    }

    static ParsedValue parseMeasurementToken(String raw) {
        if (raw == null) {
            return new ParsedValue(null, "=", "");
        }
        String s = raw.trim();
        if (s.isEmpty() || "-".equals(s) || "n/a".equalsIgnoreCase(s) || "n.p.".equalsIgnoreCase(s)) {
            return new ParsedValue(null, "=", "");
        }
        String qual = "=";
        if (s.startsWith(">=") || s.startsWith(">")) {
            qual = ">";
            s = s.substring(s.startsWith(">=") ? 2 : 1).trim();
        } else if (s.startsWith("<=") || s.startsWith("<")) {
            qual = "<";
            s = s.substring(s.startsWith("<=") ? 2 : 1).trim();
        }
        StringBuilder num = new StringBuilder();
        StringBuilder unit = new StringBuilder();
        boolean inUnit = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!inUnit && (Character.isDigit(c) || c == ',' || c == '.' || c == '-' || c == '+')) {
                num.append(c == ',' ? '.' : c);
            } else if (!Character.isWhitespace(c)) {
                inUnit = true;
                unit.append(c);
            }
        }
        if (num.length() == 0) {
            return new ParsedValue(null, qual, unit.toString());
        }
        try {
            return new ParsedValue(Double.parseDouble(num.toString()), qual, unit.toString());
        } catch (NumberFormatException e) {
            return new ParsedValue(null, qual, unit.toString());
        }
    }
}
