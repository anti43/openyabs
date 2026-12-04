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
package org.openyabs.pruefung.engine;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Versioned variable catalog ({@code variablenkatalog-1.0.json}) shared by
 * plugin, reference validator, and tablet app.
 */
public final class VariableCatalog {

    public static final String BUNDLED_RESOURCE = "org/openyabs/pruefung/variablenkatalog-1.0.json";
    public static final Set<String> VALID_DATATYPES = Set.of("zahl", "bool", "code", "code_liste", "text");
    public static final Set<String> VALID_ROLES = Set.of("stammdatum", "messwert", "abgeleitet");
    public static final Map<String, Integer> LEVEL_RANK = Map.of(
            "objekt", 0,
            "bereich", 1,
            "verteiler", 2,
            "rcd", 2,
            "stromkreis", 3);

    public static final class VariableDef {

        public final String id;
        public final String ebene;
        public final String datentyp;
        public final String einheit;
        public final String rolle;
        public final String auswahllisteRef;
        public final boolean qualifikatorErlaubt;

        public VariableDef(String id, String ebene, String datentyp, String einheit,
                String rolle, String auswahllisteRef, boolean qualifikatorErlaubt) {
            this.id = id;
            this.ebene = ebene;
            this.datentyp = datentyp;
            this.einheit = einheit;
            this.rolle = rolle;
            this.auswahllisteRef = auswahllisteRef;
            this.qualifikatorErlaubt = qualifikatorErlaubt;
        }
    }

    private final String version;
    private final Map<String, VariableDef> variables;

    private VariableCatalog(String version, Map<String, VariableDef> variables) {
        this.version = version;
        this.variables = Collections.unmodifiableMap(variables);
    }

    public String version() {
        return version;
    }

    public Map<String, VariableDef> variables() {
        return variables;
    }

    public VariableDef get(String id) {
        return variables.get(id);
    }

    public static VariableCatalog loadBundled() {
        try (InputStream in = VariableCatalog.class.getClassLoader().getResourceAsStream(BUNDLED_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Bundled variable catalog missing: " + BUNDLED_RESOURCE);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load bundled variable catalog: " + e.getMessage(), e);
        }
    }

    public static VariableCatalog parse(String jsonText) {
        List<String> errors = new ArrayList<String>();
        JsonNode root;
        try {
            root = JcsCanonicalizer.parseStrictIJson(jsonText);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Variablenkatalog ungültig: " + e.getMessage(), e);
        }
        if (!root.isObject() || !root.path("version").isTextual() || !root.path("variablen").isArray()) {
            throw new IllegalArgumentException("Variablenkatalog: erwartet {\"version\": \"…\", \"variablen\": [...]}");
        }
        String version = root.get("version").textValue();
        Map<String, VariableDef> map = new LinkedHashMap<String, VariableDef>();
        JsonNode arr = root.get("variablen");
        for (int i = 0; i < arr.size(); i++) {
            JsonNode v = arr.get(i);
            if (!v.isObject() || !v.path("id").isTextual()) {
                errors.add("Variablenkatalog /variablen/" + i + ": id fehlt");
                continue;
            }
            String id = v.get("id").textValue();
            if (map.containsKey(id)) {
                errors.add("Variablenkatalog: ID doppelt: " + id);
            }
            String datentyp = v.path("datentyp").isTextual() ? v.get("datentyp").textValue() : null;
            if (datentyp == null || !VALID_DATATYPES.contains(datentyp)) {
                errors.add("Variablenkatalog " + id + ": datentyp muss zahl/bool/code/code_liste/text sein");
            }
            String einheit = v.path("einheit").isTextual() ? v.get("einheit").textValue() : null;
            if ("zahl".equals(datentyp) && !UnitSystem.isKnownUnit(einheit)) {
                errors.add("Variablenkatalog " + id + ": Zahl ohne gültige Einheit");
            }
            String ebene = v.path("ebene").isTextual() ? v.get("ebene").textValue() : null;
            if (ebene != null && !LEVEL_RANK.containsKey(ebene)) {
                errors.add("Variablenkatalog " + id + ": unbekannte Ebene " + ebene);
            }
            String rolle = v.path("rolle").isTextual() ? v.get("rolle").textValue() : "stammdatum";
            if (!VALID_ROLES.contains(rolle)) {
                errors.add("Variablenkatalog " + id + ": unbekannte Rolle " + rolle);
            }
            String liste = v.path("auswahllisteRef").isTextual() ? v.get("auswahllisteRef").textValue() : null;
            boolean qual = false;
            if (v.has("qualifikatorErlaubt") && !v.get("qualifikatorErlaubt").isNull()) {
                if (!v.get("qualifikatorErlaubt").isBoolean()) {
                    errors.add("Variablenkatalog " + id + ": qualifikatorErlaubt muss true/false sein");
                } else {
                    qual = v.get("qualifikatorErlaubt").booleanValue();
                    if (qual && (!"zahl".equals(datentyp) || !"messwert".equals(rolle))) {
                        errors.add("Variablenkatalog " + id + ": qualifikatorErlaubt nur bei datentyp 'zahl' und rolle 'messwert'");
                    }
                }
            }
            map.put(id, new VariableDef(id, ebene, datentyp, einheit, rolle, liste, qual));
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
        return new VariableCatalog(version, map);
    }
}
