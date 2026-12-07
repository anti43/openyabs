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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.importer.MeasurementImporter.ImportedMeasurement;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;

/**
 * Concrete {@link MeasurementImporter} implementations for Benning, Gossen
 * Metrawatt (PROFITEST / IZYTRONIQ), and Fluke (166x / DMS / TruTest) CSV
 * exports, plus {@link ImportService} for previewing and applying imports into
 * a local inspection order with full audit logging.
 */
public final class VendorCsvImporters {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private VendorCsvImporters() {
    }

    public static List<MeasurementImporter> all() {
        return List.of(
                new BenningCsvImporter(),
                new GossenMetrawattCsvImporter(),
                new FlukeCsvImporter());
    }

    public static MeasurementImporter detect(String csvContent) {
        if (csvContent == null) {
            return null;
        }
        String firstLine = csvContent.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
        for (MeasurementImporter imp : all()) {
            if (imp.supportsHeader(firstLine)) {
                return imp;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- Benning

    public static final class BenningCsvImporter implements MeasurementImporter {

        @Override
        public String vendorName() {
            return "Benning (IT/ST CSV)";
        }

        @Override
        public boolean supportsHeader(String headerLine) {
            String h = headerLine == null ? "" : headerLine.toLowerCase(Locale.ROOT);
            return h.contains("benning") || (h.contains("stromkreis") && (h.contains("r_iso") || h.contains("riso")) && h.contains("z_s"));
        }

        @Override
        public List<ImportedMeasurement> parseCsv(String csvContent) {
            return parseTabular(csvContent, Map.ofEntries(
                    Map.entry("nr", "circuitNumber"),
                    Map.entry("stromkreis", "circuitNumber"),
                    Map.entry("bezeichnung", "circuitLabel"),
                    Map.entry("geraet_sn", "instrumentSerial"),
                    Map.entry("r_lo", "rLo"),
                    Map.entry("rlo", "rLo"),
                    Map.entry("r_iso", "rIso"),
                    Map.entry("riso", "rIso"),
                    Map.entry("u_iso", "isoV"),
                    Map.entry("z_s", "zS"),
                    Map.entry("zs", "zS"),
                    Map.entry("z_i", "zI"),
                    Map.entry("i_k", "iK"),
                    Map.entry("t_a", "rcdTa"),
                    Map.entry("i_a", "rcdIa"),
                    Map.entry("u_b", "rcdUb")));
        }
    }

    // ---------------------------------------------------------------- Gossen Metrawatt

    public static final class GossenMetrawattCsvImporter implements MeasurementImporter {

        @Override
        public String vendorName() {
            return "Gossen Metrawatt (PROFITEST / IZYTRONIQ CSV)";
        }

        @Override
        public boolean supportsHeader(String headerLine) {
            String h = headerLine == null ? "" : headerLine.toLowerCase(Locale.ROOT);
            return h.contains("profitest") || h.contains("izytroniq")
                    || (h.contains("id-nr") && (h.contains("rlo") || h.contains("zl-pe")));
        }

        @Override
        public List<ImportedMeasurement> parseCsv(String csvContent) {
            return parseTabular(csvContent, Map.ofEntries(
                    Map.entry("id-nr", "circuitNumber"),
                    Map.entry("stromkreis-nr", "circuitNumber"),
                    Map.entry("bezeichnung", "circuitLabel"),
                    Map.entry("messgeraet", "instrumentSerial"),
                    Map.entry("rlo", "rLo"),
                    Map.entry("riso", "rIso"),
                    Map.entry("uiso", "isoV"),
                    Map.entry("zl-pe", "zS"),
                    Map.entry("zl-n", "zI"),
                    Map.entry("ik", "iK"),
                    Map.entry("ta", "rcdTa"),
                    Map.entry("ia", "rcdIa"),
                    Map.entry("ui", "rcdUb")));
        }
    }

    // ---------------------------------------------------------------- Fluke

    public static final class FlukeCsvImporter implements MeasurementImporter {

        @Override
        public String vendorName() {
            return "Fluke (166x / DMS / TruTest CSV)";
        }

        @Override
        public boolean supportsHeader(String headerLine) {
            String h = headerLine == null ? "" : headerLine.toLowerCase(Locale.ROOT);
            return h.contains("fluke") || (h.contains("circuit") && (h.contains("insulation") || h.contains("loop")));
        }

        @Override
        public List<ImportedMeasurement> parseCsv(String csvContent) {
            return parseTabular(csvContent, Map.ofEntries(
                    Map.entry("circuit", "circuitNumber"),
                    Map.entry("circuit id", "circuitNumber"),
                    Map.entry("description", "circuitLabel"),
                    Map.entry("serial", "instrumentSerial"),
                    Map.entry("continuity", "rLo"),
                    Map.entry("rlo", "rLo"),
                    Map.entry("insulation", "rIso"),
                    Map.entry("test voltage", "isoV"),
                    Map.entry("loop", "zS"),
                    Map.entry("loop zi", "zI"),
                    Map.entry("pfc", "iK"),
                    Map.entry("rcd time", "rcdTa"),
                    Map.entry("rcd trip", "rcdIa"),
                    Map.entry("touch voltage", "rcdUb")));
        }
    }

    // ---------------------------------------------------------------- Shared CSV Parser & Apply Service

    static List<ImportedMeasurement> parseTabular(String csvContent, Map<String, String> colAliases) {
        List<String> lines = csvContent.lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
        if (lines.size() < 2) {
            return List.of();
        }
        String headerLine = lines.get(0);
        char delim = headerLine.indexOf(';') >= 0 ? ';' : ',';
        String[] headers = splitCsvLine(headerLine, delim);
        Map<Integer, String> mappedCols = new LinkedHashMap<Integer, String>();
        for (int i = 0; i < headers.length; i++) {
            String clean = headers[i].trim().toLowerCase(Locale.ROOT)
                    .replaceAll("\\[.*?\\]", "").replaceAll("\\(.*?\\)", "").trim();
            String field = colAliases.get(clean);
            if (field != null) {
                mappedCols.put(i, field);
            }
        }

        List<ImportedMeasurement> out = new ArrayList<ImportedMeasurement>();
        for (int lineIdx = 1; lineIdx < lines.size(); lineIdx++) {
            String[] cells = splitCsvLine(lines.get(lineIdx), delim);
            ImportedMeasurement m = new ImportedMeasurement();
            m.sourceLineNumber = lineIdx + 1;
            for (Map.Entry<Integer, String> entry : mappedCols.entrySet()) {
                int colIdx = entry.getKey();
                if (colIdx >= cells.length) {
                    continue;
                }
                String raw = cells[colIdx].trim();
                switch (entry.getValue()) {
                    case "circuitNumber":
                        m.circuitNumber = raw;
                        break;
                    case "circuitLabel":
                        m.circuitLabel = raw;
                        break;
                    case "instrumentSerial":
                        m.instrumentSerial = raw;
                        break;
                    case "rLo": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.rLoOhm = scaleOhm(pv);
                        m.rLoQualifier = pv.qualifier();
                        break;
                    }
                    case "rIso": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.rIsoMOhm = scaleMOhm(pv);
                        m.rIsoQualifier = pv.qualifier();
                        break;
                    }
                    case "isoV": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.isoTestVoltageV = pv.value();
                        break;
                    }
                    case "zS": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.zSOhm = scaleOhm(pv);
                        m.zSQualifier = pv.qualifier();
                        break;
                    }
                    case "zI": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.zIOhm = scaleOhm(pv);
                        break;
                    }
                    case "iK": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.iKA = scaleAmpere(pv);
                        break;
                    }
                    case "rcdTa": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.rcdTaMs = scaleMs(pv);
                        m.rcdTaQualifier = pv.qualifier();
                        break;
                    }
                    case "rcdIa": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.rcdIaMa = pv.value();
                        break;
                    }
                    case "rcdUb": {
                        MeasurementImporter.ParsedValue pv = MeasurementImporter.parseMeasurementToken(raw);
                        m.rcdUbV = pv.value();
                        break;
                    }
                    default:
                        break;
                }
            }
            if ((m.circuitNumber != null && !m.circuitNumber.isEmpty()) || (m.circuitLabel != null && !m.circuitLabel.isEmpty())) {
                out.add(m);
            }
        }
        return out;
    }

    private static Double scaleOhm(MeasurementImporter.ParsedValue pv) {
        if (pv.value() == null) {
            return null;
        }
        String u = pv.unitSuffix().toLowerCase(Locale.ROOT);
        if (u.startsWith("mohm")) {
            return pv.value() * 1e-3;
        }
        if (u.startsWith("kohm")) {
            return pv.value() * 1e3;
        }
        return pv.value();
    }

    private static Double scaleMOhm(MeasurementImporter.ParsedValue pv) {
        if (pv.value() == null) {
            return null;
        }
        String u = pv.unitSuffix().toLowerCase(Locale.ROOT);
        if (u.startsWith("gohm")) {
            return pv.value() * 1e3;
        }
        if (u.startsWith("kohm")) {
            return pv.value() * 1e-3;
        }
        return pv.value();
    }

    private static Double scaleAmpere(MeasurementImporter.ParsedValue pv) {
        if (pv.value() == null) {
            return null;
        }
        String u = pv.unitSuffix().toLowerCase(Locale.ROOT);
        if (u.startsWith("ka")) {
            return pv.value() * 1e3;
        }
        return pv.value();
    }

    private static Double scaleMs(MeasurementImporter.ParsedValue pv) {
        if (pv.value() == null) {
            return null;
        }
        String u = pv.unitSuffix().toLowerCase(Locale.ROOT);
        if ("s".equals(u)) {
            return pv.value() * 1e3;
        }
        return pv.value();
    }

    private static String[] splitCsvLine(String line, char delim) {
        List<String> cells = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == delim && !inQuotes) {
                cells.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        cells.add(cur.toString());
        return cells.toArray(new String[0]);
    }

    /**
     * Applies imported CSV measurements onto matching circuit nodes (by circuit
     * number) in an inspection order, logging every update to the audit trail.
     */
    public static int applyToOrder(PruefungRepository repo, String orderId,
            List<MeasurementImporter.ImportedMeasurement> rows, String vendorName, String actor) throws SQLException {
        OrderAggregate agg = repo.loadAggregate(orderId);
        Map<String, PlantNodeRecord> byNum = new LinkedHashMap<String, PlantNodeRecord>();
        for (PlantNodeRecord n : agg.nodes) {
            if (n.nummer != null && !n.nummer.trim().isEmpty()) {
                byNum.put(n.nummer.trim().toUpperCase(Locale.ROOT), n);
            }
        }
        int updated = 0;
        for (MeasurementImporter.ImportedMeasurement m : rows) {
            if (m.circuitNumber == null || m.circuitNumber.trim().isEmpty()) {
                continue;
            }
            PlantNodeRecord target = byNum.get(m.circuitNumber.trim().toUpperCase(Locale.ROOT));
            if (target == null) {
                continue;
            }
            ObjectNode data;
            try {
                data = (target.datenJson != null && !target.datenJson.isEmpty())
                        ? (ObjectNode) MAPPER.readTree(target.datenJson)
                        : MAPPER.createObjectNode();
            } catch (Exception e) {
                data = MAPPER.createObjectNode();
            }
            putQualified(data, "stromkreis.schutzleiter_RLO", m.rLoOhm, m.rLoQualifier);
            putQualified(data, "stromkreis.isolationswiderstand_Riso", m.rIsoMOhm, m.rIsoQualifier);
            if (m.isoTestVoltageV != null) {
                data.put("stromkreis.iso_pruefspannung", m.isoTestVoltageV);
            }
            putQualified(data, "stromkreis.schleifenimpedanz_ZS", m.zSOhm, m.zSQualifier);
            putQualified(data, "stromkreis.netzinnenwiderstand_ZI", m.zIOhm, "=");
            putQualified(data, "stromkreis.kurzschlussstrom_IK", m.iKA, "=");
            putQualified(data, "rcd.ausloesezeit_tA", m.rcdTaMs, m.rcdTaQualifier);
            putQualified(data, "rcd.ausloesestrom_IA", m.rcdIaMa, "=");
            putQualified(data, "rcd.beruehrungsspannung_UB", m.rcdUbV, "=");

            String oldJson = target.datenJson;
            target.datenJson = data.toString();
            repo.saveNode(target);
            repo.appendAudit(orderId, "plugin", actor, Instant.now(), "knoten", target.nodeId,
                    "CSV_IMPORT", "daten_json", oldJson, target.datenJson,
                    "Messgeräte-CSV-Import (" + vendorName + ", Zeile " + m.sourceLineNumber + ")");
            updated++;
        }
        return updated;
    }

    private static void putQualified(ObjectNode data, String key, Double val, String qual) {
        if (val == null) {
            return;
        }
        ObjectNode obj = MAPPER.createObjectNode();
        obj.put("wert", val);
        obj.put("qualifikator", qual == null ? "=" : qual);
        data.set(key, obj);
    }
}
