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
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.openyabs.pruefung.engine.FormulaAst.ValueType;

/**
 * Rule package (Format 1.2) validator and importer with exact behavioral parity
 * to {@code plugins/pruefung/specs/pruefe_regelpaket_v1.2.py}.
 */
public final class RulePackageValidator {

    public static final String FORMAT_VERSION = "1.2";

    // Word-boundary TODO detector (case-insensitive, matches TODO / TODOs / TODO:, NOT "Fotodokumentation")
    public static final Pattern TODO_PATTERN = Pattern.compile("(?<![\\p{L}])todos?(?![\\p{L}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern KATALOG_ID_PATTERN = Pattern.compile("[a-z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+");
    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_.-]{0,79}$");
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_+.-]{0,39}$");
    private static final Pattern RULES_VERSION_PATTERN = Pattern.compile("^\\d{4}\\.\\d+(\\.\\d+)?$");
    private static final Pattern CATALOG_VERSION_PATTERN = Pattern.compile("^\\d+\\.\\d+$");
    private static final Pattern DATE_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    private static final Set<String> TOP_LEVEL_REQUIRED = Set.of(
            "formatVersion", "paket", "quellen", "begriffe", "auswahllisten",
            "parameter", "tabellen", "formeln", "pruefregeln", "plausibilitaet",
            "mangelschemata", "rechtsrahmen", "checklisten", "textbausteine");
    private static final Set<String> TOP_LEVEL_ALLOWED;

    static {
        Set<String> s = new HashSet<String>(TOP_LEVEL_REQUIRED);
        s.add("$schema");
        TOP_LEVEL_ALLOWED = Collections.unmodifiableSet(s);
    }

    private static final Set<String> CHECKLIST_LEVELS = Set.of("objekt", "bereich", "verteiler");
    private static final Set<String> CHECKLIST_PHASES = Set.of("arbeitsvorbereitung", "besichtigen", "erproben");
    private static final Set<String> SOURCE_KINDS = Set.of(
            "Norm", "TRBS", "DGUV", "Gesetz_Verordnung", "VdS", "Herstellerangabe", "Eigene_Festlegung", "Sonstige");
    private static final Set<String> TEXT_USES = Set.of(
            "pdf_bewertungshinweis", "pdf_signaturhinweis", "pdf_rechtsrahmen",
            "pdf_ausschluesse", "gefahrenhinweis_blatt", "ui_hinweis", "sonstiges");
    private static final Set<String> TODO_IGNORED_KEYS = Set.of(
            "id", "ref", "quelleId", "formelId", "mangelschemaId", "klasseCode",
            "auswahllisteRef", "ersatzverfahrenFuer", "messgroesse",
            "katalogVariable", "variable", "vorgaengerPaketId");

    private static final Map<String, ValueType> CATALOG_TO_FORMULA_TYPE = Map.of(
            "zahl", ValueType.ZAHL,
            "bool", ValueType.BOOL,
            "code", ValueType.TEXT,
            "text", ValueType.TEXT);

    public static final class ValidationReport {

        public final boolean valid;
        public final List<String> errors;
        public final List<String> warnings;
        public final int totalNachweise;
        public final int unverifiedCount;
        public final boolean draftMode;
        public final String canonicalJson;
        public final String sha256;
        public final JsonNode parsedRoot;

        public ValidationReport(List<String> errors, List<String> warnings, int totalNachweise,
                int unverifiedCount, String canonicalJson, String sha256, JsonNode parsedRoot) {
            this.errors = Collections.unmodifiableList(new ArrayList<String>(errors));
            this.warnings = Collections.unmodifiableList(new ArrayList<String>(warnings));
            this.valid = this.errors.isEmpty();
            this.totalNachweise = totalNachweise;
            this.unverifiedCount = unverifiedCount;
            this.draftMode = unverifiedCount > 0;
            this.canonicalJson = canonicalJson;
            this.sha256 = sha256;
            this.parsedRoot = parsedRoot;
        }
    }

    private RulePackageValidator() {
    }

    public static ValidationReport validate(String jsonText, VariableCatalog catalog) {
        List<String> errors = new ArrayList<String>();
        List<String> warnings = new ArrayList<String>();

        JsonNode root;
        try {
            root = JcsCanonicalizer.parseStrictIJson(jsonText);
        } catch (IllegalArgumentException e) {
            errors.add("JSON: " + e.getMessage());
            return new ValidationReport(errors, warnings, 0, 0, null, null, null);
        }

        if (!root.isObject()) {
            errors.add("Schema: /: Regelpaket muss ein JSON-Objekt sein");
            return new ValidationReport(errors, warnings, 0, 0, null, null, root);
        }

        // Top-level schema checks (additionalProperties: false + required sections)
        Iterator<String> topNames = root.fieldNames();
        while (topNames.hasNext()) {
            String k = topNames.next();
            if (!TOP_LEVEL_ALLOWED.contains(k)) {
                errors.add("Schema: /" + k + ": unerwartetes Feld (additionalProperties: false)");
            }
        }
        for (String req : TOP_LEVEL_REQUIRED) {
            if (!root.has(req)) {
                errors.add("Schema: /: Pflichtfeld '" + req + "' fehlt");
            }
        }
        if (!FORMAT_VERSION.equals(root.path("formatVersion").asText(""))) {
            errors.add("Schema: /formatVersion: erwartet '1.2', gefunden '" + root.path("formatVersion").asText() + "'");
        }
        if (!errors.isEmpty()) {
            return new ValidationReport(errors, warnings, 0, 0, null, null, root);
        }

        // Validate paket metadata
        JsonNode meta = root.path("paket");
        if (!meta.isObject()) {
            errors.add("Schema: /paket: muss ein Objekt sein");
            return new ValidationReport(errors, warnings, 0, 0, null, null, root);
        }
        checkId(meta.path("id"), "/paket/id", errors);
        if (!meta.path("rulesVersion").isTextual() || !RULES_VERSION_PATTERN.matcher(meta.get("rulesVersion").textValue()).matches()) {
            errors.add("Schema: /paket/rulesVersion: ungültiges Format");
        }
        if (!meta.path("titel").isTextual() || meta.get("titel").textValue().isEmpty()) {
            errors.add("Schema: /paket/titel: fehlt");
        }
        String reqCatalogVer = meta.path("benoetigtKatalogVersion").asText("");
        if (!CATALOG_VERSION_PATTERN.matcher(reqCatalogVer).matches()) {
            errors.add("Schema: /paket/benoetigtKatalogVersion: ungültiges Format");
        }
        LocalDate gueltigAb = checkDate(meta.path("gueltigAb"), "/paket/gueltigAb", false, errors);
        LocalDate gueltigBis = checkDate(meta.path("gueltigBis"), "/paket/gueltigBis", true, errors);
        checkDate(meta.path("erstelltAm"), "/paket/erstelltAm", false, errors);
        if (!meta.path("autor").isTextual() || meta.get("autor").textValue().length() < 2) {
            errors.add("Schema: /paket/autor: mindestens 2 Zeichen erforderlich");
        }
        if (gueltigAb != null && gueltigBis != null && gueltigBis.isBefore(gueltigAb)) {
            errors.add("Paket " + meta.path("id").asText() + ": gueltigBis (" + gueltigBis + ") liegt vor gueltigAb (" + gueltigAb + ")");
        }

        if (catalog != null) {
            if (!catalog.version().equals(reqCatalogVer)) {
                errors.add("Paket benötigt Variablenkatalog " + reqCatalogVer + ", vorhanden ist " + catalog.version());
            }
        } else {
            warnings.add("Kein Variablenkatalog angegeben – Katalog-Verweise nicht geprüft.");
        }

        // Globally unique IDs across all sections
        String[] sections = {
            "quellen", "begriffe", "auswahllisten", "parameter", "tabellen", "formeln",
            "pruefregeln", "plausibilitaet", "mangelschemata", "rechtsrahmen",
            "checklisten", "textbausteine"
        };
        Map<String, String> allIds = new HashMap<String, String>();
        for (String sec : sections) {
            JsonNode arr = root.get(sec);
            if (!arr.isArray()) {
                errors.add("Schema: /" + sec + ": muss ein Array sein");
                continue;
            }
            for (int i = 0; i < arr.size(); i++) {
                JsonNode item = arr.get(i);
                String id = item.path("id").asText("");
                checkId(item.path("id"), "/" + sec + "/" + i + "/id", errors);
                if (!id.isEmpty()) {
                    String prev = allIds.putIfAbsent(id, sec);
                    if (prev != null) {
                        errors.add("ID doppelt: " + id + " (" + sec + " und " + prev + ")");
                    }
                }
            }
        }
        if (!errors.isEmpty() && !root.get("checklisten").isArray()) {
            return new ValidationReport(errors, warnings, 0, 0, null, null, root);
        }

        for (JsonNode cl : root.path("checklisten")) {
            for (JsonNode g : cl.path("gruppen")) {
                registerSubId(g.path("id").asText(""), "checklisten", allIds, errors);
                for (JsonNode pt : g.path("punkte")) {
                    registerSubId(pt.path("id").asText(""), "checklisten", allIds, errors);
                }
            }
        }
        for (JsonNode rr : root.path("rechtsrahmen")) {
            JsonNode pvs = rr.path("prueffristVorschlaege");
            if (pvs.isArray()) {
                for (JsonNode pv : pvs) {
                    registerSubId(pv.path("id").asText(""), "rechtsrahmen.prueffristVorschlaege", allIds, errors);
                }
            }
        }

        // Build lookup maps
        Map<String, JsonNode> quellen = new LinkedHashMap<String, JsonNode>();
        for (JsonNode q : root.path("quellen")) {
            quellen.put(q.path("id").asText(), q);
            if (!SOURCE_KINDS.contains(q.path("art").asText(""))) {
                errors.add("Quelle " + q.path("id").asText() + ": ungültige art '" + q.path("art").asText() + "'");
            }
        }

        Map<String, Set<String>> listen = new LinkedHashMap<String, Set<String>>();
        for (JsonNode a : root.path("auswahllisten")) {
            Set<String> codes = new LinkedHashSet<String>();
            JsonNode entries = a.path("eintraege");
            if (!entries.isArray() || entries.isEmpty()) {
                errors.add("Auswahlliste " + a.path("id").asText() + ": mindestens 1 Eintrag erforderlich");
            } else {
                for (JsonNode e : entries) {
                    String code = e.path("code").asText("");
                    if (!CODE_PATTERN.matcher(code).matches()) {
                        errors.add("Auswahlliste " + a.path("id").asText() + ": ungültiger Code '" + code + "'");
                    }
                    if (!codes.add(code)) {
                        errors.add("Auswahlliste " + a.path("id").asText() + ": Code doppelt");
                    }
                }
            }
            listen.put(a.path("id").asText(), codes);
        }

        Map<String, JsonNode> parameter = indexById(root.path("parameter"));
        Map<String, JsonNode> tabellen = indexById(root.path("tabellen"));
        Map<String, JsonNode> formeln = indexById(root.path("formeln"));
        Map<String, JsonNode> pruefregeln = indexById(root.path("pruefregeln"));
        Map<String, Set<String>> schemata = new LinkedHashMap<String, Set<String>>();
        for (JsonNode s : root.path("mangelschemata")) {
            Set<String> codes = new LinkedHashSet<String>();
            Set<Integer> ranks = new HashSet<Integer>();
            for (JsonNode k : s.path("klassen")) {
                if (!codes.add(k.path("code").asText(""))) {
                    errors.add("Mängelschema " + s.path("id").asText() + ": Code doppelt");
                }
                int rang = k.path("rang").asInt(-1);
                if (rang < 1) {
                    errors.add("Mängelschema " + s.path("id").asText() + ": ungültiger Rang " + rang);
                } else if (!ranks.add(rang)) {
                    errors.add("Mängelschema " + s.path("id").asText() + ": Rang doppelt");
                }
            }
            schemata.put(s.path("id").asText(), codes);
        }
        Set<String> bausteine = new HashSet<String>();
        for (JsonNode tb : root.path("textbausteine")) {
            bausteine.add(tb.path("id").asText());
            if (!TEXT_USES.contains(tb.path("verwendung").asText(""))) {
                errors.add("Textbaustein " + tb.path("id").asText() + ": ungültige verwendung '" + tb.path("verwendung").asText() + "'");
            }
        }

        // Collect & validate all nachweis objects
        List<NachweisHolder> nachweise = new ArrayList<NachweisHolder>();
        collectNachweise(root, "", nachweise);
        int openCount = 0;
        for (NachweisHolder nh : nachweise) {
            JsonNode n = nh.nachweis;
            String qid = n.path("quelleId").asText("");
            if (!quellen.containsKey(qid)) {
                errors.add(nh.path + ": unbekannte quelleId " + qid);
            }
            boolean verified = n.path("verified").asBoolean(false);
            if (!verified) {
                openCount++;
                continue;
            }
            String fundstelle = n.path("fundstelle").asText("");
            if (containsTodo(fundstelle)) {
                errors.add(nh.path + ": verified=true, aber fundstelle enthält TODO");
            }
            String by = n.path("verifiedBy").isTextual() ? n.get("verifiedBy").textValue() : "";
            if (by.trim().length() < 2) {
                errors.add(nh.path + ": verified=true, aber verifiedBy fehlt");
            }
            String at = n.path("verifiedAt").isTextual() ? n.get("verifiedAt").textValue() : "";
            if (!DATE_PATTERN.matcher(at).matches()) {
                errors.add(nh.path + ": verified=true, aber verifiedAt fehlt");
            }
            JsonNode q = quellen.get(qid);
            if (q != null && containsTodo(q.path("ausgabe").asText(""))) {
                errors.add(nh.path + ": verified=true, aber Quelle " + qid + " hat TODO in ausgabe");
            }
            List<String> todoHits = new ArrayList<String>();
            collectTodoTexts(nh.ownerEntry, nh.path, todoHits);
            for (String hit : todoHits) {
                errors.add(hit + ": verified=true, aber Text enthält TODO");
            }
        }

        // Parameters & plausibility empty-value checks when verified=true
        for (JsonNode p : root.path("parameter")) {
            String einheit = p.path("einheit").asText("");
            if (!UnitSystem.isKnownUnit(einheit)) {
                errors.add("Parameter " + p.path("id").asText() + ": unbekannte Einheit '" + einheit + "'");
            }
            if (p.path("nachweis").path("verified").asBoolean(false) && p.path("wert").isNull()) {
                errors.add("Parameter " + p.path("id").asText() + ": verified=true, aber wert=null");
            }
        }
        for (JsonNode pl : root.path("plausibilitaet")) {
            boolean minNull = pl.path("warnenWennKleiner").isNull() || !pl.has("warnenWennKleiner");
            boolean maxNull = pl.path("warnenWennGroesser").isNull() || !pl.has("warnenWennGroesser");
            if (pl.path("nachweis").path("verified").asBoolean(false) && minNull && maxNull) {
                errors.add("Plausibilität " + pl.path("id").asText() + ": verified=true, aber weder warnenWennKleiner noch warnenWennGroesser gesetzt");
            }
            if (!minNull && !maxNull && pl.get("warnenWennKleiner").doubleValue() >= pl.get("warnenWennGroesser").doubleValue()) {
                errors.add("Plausibilität " + pl.path("id").asText() + ": warnenWennKleiner >= warnenWennGroesser");
            }
        }

        // Tables validation
        for (JsonNode t : root.path("tabellen")) {
            String tid = t.path("id").asText();
            List<String> knamen = new ArrayList<String>();
            for (JsonNode s : t.path("schluessel")) {
                knamen.add(s.path("name").asText());
            }
            List<String> snamen = new ArrayList<String>();
            for (JsonNode s : t.path("spalten")) {
                snamen.add(s.path("name").asText());
            }
            List<String> sortedKeys = new ArrayList<String>(knamen);
            Collections.sort(sortedKeys);
            List<String> sortedCols = new ArrayList<String>(snamen);
            Collections.sort(sortedCols);

            JsonNode zeilen = t.path("zeilen");
            boolean verified = t.path("nachweis").path("verified").asBoolean(false);
            if (verified && (!zeilen.isArray() || zeilen.isEmpty())) {
                errors.add("Tabelle " + tid + ": verified=true, aber keine Zeilen vorhanden");
            }
            Set<List<Object>> seenRowKeys = new HashSet<List<Object>>();
            for (int i = 0; i < zeilen.size(); i++) {
                JsonNode z = zeilen.get(i);
                List<String> rowKeyNames = fieldNamesSorted(z.path("schluessel"));
                if (!rowKeyNames.equals(sortedKeys)) {
                    errors.add("Tabelle " + tid + " Zeile " + i + ": Schlüssel passen nicht zu " + knamen);
                    continue;
                }
                List<String> rowColNames = fieldNamesSorted(z.path("werte"));
                if (!rowColNames.equals(sortedCols)) {
                    errors.add("Tabelle " + tid + " Zeile " + i + ": Spalten passen nicht zu " + snamen);
                }
                List<Object> keyTuple = new ArrayList<Object>(knamen.size());
                for (JsonNode s : t.path("schluessel")) {
                    String kname = s.path("name").asText();
                    JsonNode kval = z.path("schluessel").path(kname);
                    String typ = s.path("typ").asText();
                    if ("code".equals(typ)) {
                        keyTuple.add(kval.asText());
                        String lref = s.path("auswahllisteRef").isTextual() ? s.get("auswahllisteRef").textValue() : null;
                        if (lref != null) {
                            if (!listen.containsKey(lref)) {
                                errors.add("Tabelle " + tid + ": unbekannte Auswahlliste " + lref);
                            } else if (!kval.isTextual() || !listen.get(lref).contains(kval.textValue())) {
                                errors.add("Tabelle " + tid + " Zeile " + i + ": Code '" + kval.asText() + "' nicht in " + lref);
                            }
                        }
                    } else if ("zahl".equals(typ)) {
                        if (!kval.isNumber()) {
                            errors.add("Tabelle " + tid + " Zeile " + i + ": Schlüssel " + kname + " muss eine Zahl sein");
                            keyTuple.add(kval.asText());
                        } else {
                            keyTuple.add(kval.doubleValue());
                        }
                    }
                }
                if (!seenRowKeys.add(keyTuple)) {
                    errors.add("Tabelle " + tid + ": Zeile mit Schlüssel " + keyTuple + " doppelt");
                }
                if (verified) {
                    Iterator<JsonNode> vals = z.path("werte").elements();
                    while (vals.hasNext()) {
                        if (vals.next().isNull()) {
                            errors.add("Tabelle " + tid + " Zeile " + i + ": verified=true, aber leere Werte");
                            break;
                        }
                    }
                }
            }
        }

        // Formulas: syntax, static typing, variables, units, table calls
        for (JsonNode f : root.path("formeln")) {
            String fid = f.path("id").asText();
            String ergebnisTyp = f.path("ergebnisTyp").asText("");
            JsonNode ergebnisEinheit = f.path("ergebnisEinheit");
            if ("zahl".equals(ergebnisTyp) && (!ergebnisEinheit.isTextual() || !UnitSystem.isKnownUnit(ergebnisEinheit.textValue()))) {
                errors.add("Formel " + fid + ": ergebnisTyp='zahl' erfordert gültige ergebnisEinheit");
            } else if ("bedingung".equals(ergebnisTyp) && !ergebnisEinheit.isNull() && !ergebnisEinheit.isMissingNode()) {
                errors.add("Formel " + fid + ": ergebnisTyp='bedingung' erfordert ergebnisEinheit=null");
            }
            validateFormulaExpression(f.path("berechnung"), "Formel " + fid, ergebnisTyp,
                    catalog, parameter, tabellen, formeln, errors, warnings);
        }

        // Formula cycle detection (DFS)
        detectFormulaCycles(formeln, errors);

        // Prüfregeln
        for (JsonNode r : root.path("pruefregeln")) {
            String rid = r.path("id").asText();
            String ebene = r.path("ebene").asText("");
            if (!VariableCatalog.LEVEL_RANK.containsKey(ebene)) {
                errors.add("Prüfregel " + rid + ": unbekannte Ebene '" + ebene + "'");
            }
            if (r.has("anwendbarWenn") && !r.get("anwendbarWenn").isNull()) {
                validateCondition(r.get("anwendbarWenn"), "Prüfregel " + rid + " anwendbarWenn",
                        ebene, catalog, listen, errors, warnings);
            }
            if (r.path("messgroesse").isTextual()) {
                String mg = r.get("messgroesse").textValue();
                if (!KATALOG_ID_PATTERN.matcher(mg).matches()) {
                    errors.add("Prüfregel " + rid + ": messgroesse '" + mg + "' ist keine Katalog-ID");
                } else {
                    VariableCatalog.VariableDef ke = lookupCatalog(catalog, mg, "Prüfregel " + rid + " messgroesse", errors);
                    checkLevelRank(ke, mg, ebene, "Prüfregel " + rid + " messgroesse", errors);
                    if (ke != null && !"messwert".equals(ke.rolle) && !"abgeleitet".equals(ke.rolle)) {
                        errors.add("Prüfregel " + rid + ": messgroesse " + mg + " ist kein Messwert (" + ke.rolle + ")");
                    }
                }
            }
            if (r.path("ersatzverfahrenFuer").isTextual()) {
                String ersatz = r.get("ersatzverfahrenFuer").textValue();
                if (ersatz.equals(rid)) {
                    errors.add("Prüfregel " + rid + ": ersatzverfahrenFuer darf nicht auf sich selbst verweisen");
                } else if (!pruefregeln.containsKey(ersatz)) {
                    errors.add("Prüfregel " + rid + ": unbekanntes ersatzverfahrenFuer " + ersatz);
                }
            }
            String fid = r.path("formelId").asText("");
            JsonNode f = formeln.get(fid);
            if (f == null) {
                errors.add("Prüfregel " + rid + ": unbekannte Formel " + fid);
            } else if (!"bedingung".equals(f.path("ergebnisTyp").asText())) {
                errors.add("Prüfregel " + rid + ": Formel " + fid + " ist keine Bedingung");
            } else if (catalog != null) {
                for (String ref : collectFormulaCatalogRefs(fid, formeln, new HashSet<String>())) {
                    checkLevelRank(catalog.get(ref), ref, ebene, "Prüfregel " + rid + " Formel " + fid, errors);
                }
            }
            Set<String> seenSchemas = new HashSet<String>();
            for (JsonNode mv : r.path("beiNichtErfuellt").path("mangelklasseVorschlaege")) {
                String sid = mv.path("mangelschemaId").asText("");
                String code = mv.path("klasseCode").asText("");
                if (!seenSchemas.add(sid)) {
                    errors.add("Prüfregel " + rid + ": doppelter Mängelklassen-Vorschlag für Schema " + sid);
                }
                if (!schemata.containsKey(sid) || !schemata.get(sid).contains(code)) {
                    errors.add("Prüfregel " + rid + ": Mängelklasse " + sid + "/" + code + " existiert nicht");
                }
            }
            for (JsonNode rr : root.path("rechtsrahmen")) {
                String msid = rr.path("mangelschemaId").asText("");
                if (schemata.containsKey(msid) && !seenSchemas.contains(msid)) {
                    warnings.add("Prüfregel " + rid + ": kein Mängelklassen-Vorschlag für Rechtsrahmen "
                            + rr.path("id").asText() + " (Schema " + msid + ")");
                }
            }
        }

        // Plausibilitätsregeln
        for (JsonNode pl : root.path("plausibilitaet")) {
            String plId = pl.path("id").asText();
            String kv = pl.path("katalogVariable").asText("");
            VariableCatalog.VariableDef ke = lookupCatalog(catalog, kv, "Plausibilität " + plId, errors);
            if (pl.has("anwendbarWenn") && !pl.get("anwendbarWenn").isNull()) {
                validateCondition(pl.get("anwendbarWenn"), "Plausibilität " + plId,
                        ke != null ? ke.ebene : null, catalog, listen, errors, warnings);
            }
            if (ke != null) {
                if (!"zahl".equals(ke.datentyp)) {
                    errors.add("Plausibilität " + plId + ": " + kv + " ist keine Zahl");
                } else if (!UnitSystem.sameDimension(pl.path("einheit").asText(null), ke.einheit)) {
                    errors.add("Plausibilität " + plId + ": dimensionsfremde Einheit '" + pl.path("einheit").asText() + "' (" + ke.einheit + ")");
                }
            }
        }

        // Checklisten
        for (JsonNode cl : root.path("checklisten")) {
            String clId = cl.path("id").asText();
            String clEbene = cl.path("ebene").asText("");
            if (!CHECKLIST_LEVELS.contains(clEbene)) {
                errors.add("Checkliste " + clId + ": ebene muss eine von " + CHECKLIST_LEVELS + " sein, gefunden '" + clEbene + "'");
            }
            if (!CHECKLIST_PHASES.contains(cl.path("phase").asText(""))) {
                errors.add("Checkliste " + clId + ": ungültige phase '" + cl.path("phase").asText() + "'");
            }
            if (cl.has("anwendbarWenn") && !cl.get("anwendbarWenn").isNull()) {
                validateCondition(cl.get("anwendbarWenn"), "Checkliste " + clId, clEbene, catalog, listen, errors, warnings);
            }
            for (JsonNode g : cl.path("gruppen")) {
                for (JsonNode pt : g.path("punkte")) {
                    if (pt.has("anwendbarWenn") && !pt.get("anwendbarWenn").isNull()) {
                        validateCondition(pt.get("anwendbarWenn"), "Prüfpunkt " + pt.path("id").asText(),
                                clEbene, catalog, listen, errors, warnings);
                    }
                }
            }
        }

        // Rechtsrahmen
        for (JsonNode rr : root.path("rechtsrahmen")) {
            String rrid = rr.path("id").asText();
            for (JsonNode q : rr.path("quellenIds")) {
                if (!quellen.containsKey(q.asText())) {
                    errors.add("Rechtsrahmen " + rrid + ": unbekannte Quelle " + q.asText());
                }
            }
            if (!schemata.containsKey(rr.path("mangelschemaId").asText(""))) {
                errors.add("Rechtsrahmen " + rrid + ": unbekanntes Mängelschema");
            }
            if (rr.path("prueffristRichtwertParameterId").isTextual()) {
                String pid = rr.get("prueffristRichtwertParameterId").textValue();
                JsonNode p = parameter.get(pid);
                if (p == null || !("Monate".equals(p.path("einheit").asText()) || "Jahre".equals(p.path("einheit").asText()))) {
                    errors.add("Rechtsrahmen " + rrid + ": Prüffrist-Parameter fehlt oder Einheit nicht Monate/Jahre");
                }
            }
            JsonNode pvs = rr.path("prueffristVorschlaege");
            if (pvs.isArray()) {
                for (JsonNode pv : pvs) {
                    String pvid = pv.path("id").asText();
                    validateCondition(pv.path("anwendbarWenn"),
                            "Rechtsrahmen " + rrid + " Prüffristvorschlag " + pvid,
                            "verteiler", catalog, listen, errors, warnings);
                    String fpid = pv.path("fristParameterId").asText("");
                    JsonNode fp = parameter.get(fpid);
                    if (fp == null || !("Monate".equals(fp.path("einheit").asText()) || "Jahre".equals(fp.path("einheit").asText()))) {
                        errors.add("Rechtsrahmen " + rrid + " Prüffristvorschlag " + pvid
                                + ": Parameter " + fpid + " fehlt oder Einheit nicht Monate/Jahre");
                    }
                }
            }
            for (JsonNode tb : rr.path("pdfHinweisTextbausteinIds")) {
                if (!bausteine.contains(tb.asText())) {
                    errors.add("Rechtsrahmen " + rrid + ": unbekannter Textbaustein " + tb.asText());
                }
            }
        }

        if (openCount == 0 && containsTodo(meta.path("autor").asText(""))) {
            errors.add("Paket: Alle Nachweise sind verifiziert, aber paket.autor enthält noch TODO");
        }

        String canonical = errors.isEmpty() ? JcsCanonicalizer.canonicalRulePackageText(root) : null;
        String sha = canonical == null ? null : JcsCanonicalizer.canonicalRulePackageSha256(root);
        return new ValidationReport(errors, warnings, nachweise.size(), openCount, canonical, sha, root);
    }

    private static void validateFormulaExpression(JsonNode exprObj, String ort, String expectedTyp,
            VariableCatalog catalog, Map<String, JsonNode> parameter, Map<String, JsonNode> tabellen,
            Map<String, JsonNode> formeln, List<String> errors, List<String> warnings) {

        Map<String, ValueType> types = new HashMap<String, ValueType>();
        Map<String, JsonNode> declared = new LinkedHashMap<String, JsonNode>();
        for (JsonNode var : exprObj.path("variablen")) {
            String name = var.path("name").asText("");
            if (declared.containsKey(name)) {
                errors.add(ort + ": Variable " + name + " doppelt deklariert");
            }
            declared.put(name, var);
            types.put(name, resolveVarType(var, ort, catalog, errors, warnings));
        }

        FormulaParser.ParseResult parsed;
        try {
            parsed = FormulaParser.parse(exprObj.path("ausdruck").asText(""), types);
        } catch (FormulaParser.FormulaSyntaxException e) {
            errors.add(ort + ": Formelfehler: " + e.getMessage());
            return;
        }

        if ("bedingung".equals(expectedTyp) && parsed.resultType != ValueType.BOOL) {
            errors.add(ort + ": ergebnisTyp='bedingung', Ausdruck liefert aber " + parsed.resultType);
        }
        if ("zahl".equals(expectedTyp) && parsed.resultType != ValueType.ZAHL) {
            errors.add(ort + ": ergebnisTyp='zahl', Ausdruck liefert aber " + parsed.resultType);
        }

        for (JsonNode var : exprObj.path("variablen")) {
            String herkunft = var.path("herkunft").asText("");
            String ref = var.path("ref").asText("");
            String ve = var.path("einheit").isTextual() ? var.get("einheit").textValue() : null;
            if ("parameter".equals(herkunft)) {
                JsonNode p = parameter.get(ref);
                if (p == null) {
                    errors.add(ort + ": unbekannter Parameter " + ref);
                } else {
                    String pe = p.path("einheit").isTextual() ? p.get("einheit").textValue() : null;
                    if (!UnitSystem.sameDimension(pe, ve)) {
                        errors.add(ort + ": dimensionsfremde Einheit '" + ve + "' für Parameter " + ref + " ('" + pe + "')");
                    } else if (pe != null && !pe.equals(ve)) {
                        warnings.add(ort + ": Einheit " + ve + " ≠ Parameter-Einheit " + pe + " – automatische Umrechnung innerhalb derselben Dimension");
                    }
                }
            } else if ("formel".equals(herkunft)) {
                JsonNode f = formeln.get(ref);
                if (f == null) {
                    errors.add(ort + ": unbekannte Formel " + ref);
                } else if (!"zahl".equals(f.path("ergebnisTyp").asText())) {
                    errors.add(ort + ": Formel " + ref + " liefert keine Zahl");
                } else {
                    String fe = f.path("ergebnisEinheit").isTextual() ? f.get("ergebnisEinheit").textValue() : null;
                    if (!UnitSystem.sameDimension(fe, ve)) {
                        errors.add(ort + ": dimensionsfremde Einheit '" + ve + "' für Formel " + ref + " ('" + fe + "')");
                    } else if (fe != null && !fe.equals(ve)) {
                        warnings.add(ort + ": Einheit " + ve + " ≠ Formel-Einheit " + fe + " – automatische Umrechnung innerhalb derselben Dimension");
                    }
                }
            }
        }

        for (String used : parsed.referencedNames) {
            if (!declared.containsKey(used)) {
                errors.add(ort + ": Name '" + used + "' im Ausdruck, aber nicht in variablen deklariert");
            }
        }
        for (String dec : declared.keySet()) {
            if (!parsed.referencedNames.contains(dec)) {
                warnings.add(ort + ": Variable '" + dec + "' deklariert, aber nicht verwendet");
            }
        }

        for (FormulaParser.CallInfo call : parsed.calls) {
            if (!"tabelle".equals(call.functionName)) {
                continue;
            }
            FormulaParser.Token a1 = call.argTokens.get(0);
            FormulaParser.Token a2 = call.argTokens.get(1);
            if (!"text".equals(a1.kind) || !"text".equals(a2.kind)) {
                errors.add(ort + ": tabelle() braucht Tabellen-ID und Spalte als Text");
                continue;
            }
            String tid = a1.text.substring(1, a1.text.length() - 1);
            String col = a2.text.substring(1, a2.text.length() - 1);
            JsonNode t = tabellen.get(tid);
            if (t == null) {
                errors.add(ort + ": unbekannte Tabelle " + tid);
                continue;
            }
            Set<String> cols = new HashSet<String>();
            for (JsonNode s : t.path("spalten")) {
                cols.add(s.path("name").asText());
            }
            if (!cols.contains(col)) {
                errors.add(ort + ": Tabelle " + tid + " hat keine Spalte " + col);
            }
            JsonNode keyDefs = t.path("schluessel");
            if (call.argTokens.size() - 2 != keyDefs.size()) {
                errors.add(ort + ": tabelle(" + tid + ") braucht " + keyDefs.size() + " Schlüsselwert(e)");
            } else {
                for (int i = 0; i < keyDefs.size(); i++) {
                    JsonNode kd = keyDefs.get(i);
                    FormulaParser.Token argTok = call.argTokens.get(i + 2);
                    if ("zahl".equals(kd.path("typ").asText()) && kd.path("einheit").isTextual()
                            && "name".equals(argTok.kind) && declared.containsKey(argTok.text)) {
                        String ve = declared.get(argTok.text).path("einheit").isTextual()
                                ? declared.get(argTok.text).get("einheit").textValue() : null;
                        String se = kd.get("einheit").textValue();
                        if (!UnitSystem.sameDimension(se, ve)) {
                            errors.add(ort + ": tabelle(" + tid + ") Schlüssel " + kd.path("name").asText()
                                    + ": dimensionsfremde Einheit '" + ve + "' für Variable '" + argTok.text + "' ('" + se + "')");
                        } else if (!se.equals(ve)) {
                            warnings.add(ort + ": tabelle(" + tid + ") Schlüssel " + kd.path("name").asText()
                                    + ": Einheit " + ve + " ≠ Schlüsseleinheit " + se + " – automatische Umrechnung innerhalb derselben Dimension");
                        }
                    }
                }
            }
        }
    }

    private static ValueType resolveVarType(JsonNode var, String ort, VariableCatalog catalog,
            List<String> errors, List<String> warnings) {
        String herkunft = var.path("herkunft").asText("");
        if ("parameter".equals(herkunft) || "formel".equals(herkunft)) {
            return ValueType.ZAHL;
        }
        String ref = var.path("ref").asText("");
        String ve = var.path("einheit").isTextual() ? var.get("einheit").textValue() : null;
        if (!KATALOG_ID_PATTERN.matcher(ref).matches()) {
            errors.add(ort + ": Variable " + var.path("name").asText() + ": ref '" + ref + "' ist keine Katalog-ID");
            return ve != null ? ValueType.ZAHL : ValueType.UNBEKANNT;
        }
        VariableCatalog.VariableDef ke = lookupCatalog(catalog, ref, ort, errors);
        if (ke != null) {
            if ("code_liste".equals(ke.datentyp)) {
                errors.add(ort + ": Katalogfeld " + ref + " ist Mehrfachauswahl (code_liste) und nur in anwendbarWenn (in/nicht_in/vorhanden/fehlt) zulässig");
                return ValueType.UNBEKANNT;
            }
            if ("zahl".equals(ke.datentyp)) {
                if (ve == null || !UnitSystem.sameDimension(ke.einheit, ve)) {
                    errors.add(ort + ": dimensionsfremde Einheit '" + ve + "' für Katalogfeld " + ref + " ('" + ke.einheit + "')");
                } else if (!ve.equals(ke.einheit)) {
                    warnings.add(ort + ": Einheit " + ve + " ≠ Katalog-Einheit " + ke.einheit + " – automatische Umrechnung innerhalb derselben Dimension");
                }
            } else if (ve != null) {
                errors.add(ort + ": Katalogfeld " + ref + " ist " + ke.datentyp + ", darf keine Einheit haben");
            }
            return CATALOG_TO_FORMULA_TYPE.getOrDefault(ke.datentyp, ValueType.UNBEKANNT);
        }
        return ve != null ? ValueType.ZAHL : ValueType.UNBEKANNT;
    }

    private static void validateCondition(JsonNode b, String ort, String targetLevel,
            VariableCatalog catalog, Map<String, Set<String>> listen,
            List<String> errors, List<String> warnings) {
        JsonNode alle = b.path("alle");
        if (!alle.isArray() || alle.isEmpty()) {
            errors.add(ort + ": bedingung.alle muss ein nicht-leeres Array sein");
            return;
        }
        for (int i = 0; i < alle.size(); i++) {
            JsonNode teil = alle.get(i);
            String varId = teil.path("variable").asText("");
            VariableCatalog.VariableDef ke = null;
            if (!KATALOG_ID_PATTERN.matcher(varId).matches()) {
                errors.add(ort + ": Teilbedingung " + i + ": Variable '" + varId + "' ist keine Katalog-ID");
            } else {
                ke = lookupCatalog(catalog, varId, ort + ": Teilbedingung " + i, errors);
                checkLevelRank(ke, varId, targetLevel, ort + ": Teilbedingung " + i, errors);
            }
            String op = teil.path("operator").asText("");
            if ("in".equals(op) || "nicht_in".equals(op)) {
                JsonNode werte = teil.path("werte");
                if (teil.has("wert")) {
                    errors.add(ort + ": Teilbedingung " + i + ": Operator '" + op + "' erlaubt kein 'wert'");
                }
                if (!werte.isArray() || werte.isEmpty()) {
                    errors.add(ort + ": Teilbedingung " + i + ": Operator '" + op + "' erfordert nicht-leere 'werte'");
                } else {
                    Set<String> seen = new HashSet<String>();
                    for (JsonNode w : werte) {
                        if (!seen.add(w.asText())) {
                            warnings.add(ort + ": Teilbedingung " + i + ": Wert doppelt");
                        }
                    }
                    if (ke != null && ("code".equals(ke.datentyp) || "code_liste".equals(ke.datentyp))
                            && ke.auswahllisteRef != null) {
                        if (!listen.containsKey(ke.auswahllisteRef)) {
                            errors.add(ort + ": Teilbedingung " + i + ": Auswahlliste " + ke.auswahllisteRef + " fehlt im Regelpaket");
                        } else {
                            for (JsonNode w : werte) {
                                if (!listen.get(ke.auswahllisteRef).contains(w.asText())) {
                                    errors.add(ort + ": Teilbedingung " + i + ": Code '" + w.asText() + "' nicht in Auswahlliste " + ke.auswahllisteRef);
                                }
                            }
                        }
                    }
                }
            } else if ("<".equals(op) || "<=".equals(op) || ">".equals(op) || ">=".equals(op)) {
                if (teil.has("werte")) {
                    errors.add(ort + ": Teilbedingung " + i + ": Operator '" + op + "' erlaubt kein 'werte'");
                }
                if (!teil.path("wert").isNumber()) {
                    errors.add(ort + ": Teilbedingung " + i + ": Operator '" + op + "' erfordert numerischen 'wert'");
                }
                if (ke != null && !"zahl".equals(ke.datentyp)) {
                    errors.add(ort + ": Teilbedingung " + i + ": Zahlenvergleich auf " + varId + " (" + ke.datentyp + ")");
                }
                String te = teil.path("einheit").isTextual() ? teil.get("einheit").textValue() : null;
                if (ke != null && "zahl".equals(ke.datentyp) && te != null && !te.equals(ke.einheit)) {
                    if (!UnitSystem.sameDimension(te, ke.einheit)) {
                        errors.add(ort + ": Teilbedingung " + i + ": dimensionsfremde Einheit '" + te + "'");
                    }
                }
            } else if ("vorhanden".equals(op) || "fehlt".equals(op)) {
                if (teil.has("werte") || teil.has("wert")) {
                    errors.add(ort + ": Teilbedingung " + i + ": Operator '" + op + "' erlaubt weder 'wert' noch 'werte'");
                }
            } else {
                errors.add(ort + ": Teilbedingung " + i + ": unbekannter Operator '" + op + "'");
            }
        }
    }

    private static void detectFormulaCycles(Map<String, JsonNode> formeln, List<String> errors) {
        Map<String, Integer> state = new HashMap<String, Integer>();
        for (String fid : formeln.keySet()) {
            if (!state.containsKey(fid)) {
                List<String> path = new ArrayList<String>();
                path.add(fid);
                dfsCycle(fid, path, formeln, state, errors);
            }
        }
    }

    private static void dfsCycle(String fid, List<String> chain, Map<String, JsonNode> formeln,
            Map<String, Integer> state, List<String> errors) {
        state.put(fid, 1);
        for (JsonNode v : formeln.get(fid).path("berechnung").path("variablen")) {
            if ("formel".equals(v.path("herkunft").asText())) {
                String next = v.path("ref").asText();
                if (!formeln.containsKey(next)) {
                    continue;
                }
                if (Integer.valueOf(1).equals(state.get(next))) {
                    List<String> cycle = new ArrayList<String>(chain);
                    cycle.add(next);
                    errors.add("Zyklus zwischen Formeln: " + String.join(" -> ", cycle));
                } else if (!state.containsKey(next)) {
                    List<String> nextChain = new ArrayList<String>(chain);
                    nextChain.add(next);
                    dfsCycle(next, nextChain, formeln, state, errors);
                }
            }
        }
        state.put(fid, 2);
    }

    private static List<String> collectFormulaCatalogRefs(String fid, Map<String, JsonNode> formeln, Set<String> visited) {
        if (!visited.add(fid) || !formeln.containsKey(fid)) {
            return Collections.emptyList();
        }
        List<String> refs = new ArrayList<String>();
        for (JsonNode v : formeln.get(fid).path("berechnung").path("variablen")) {
            String h = v.path("herkunft").asText();
            if ("katalog".equals(h)) {
                refs.add(v.path("ref").asText());
            } else if ("formel".equals(h)) {
                refs.addAll(collectFormulaCatalogRefs(v.path("ref").asText(), formeln, visited));
            }
        }
        return refs;
    }

    private static VariableCatalog.VariableDef lookupCatalog(VariableCatalog catalog, String varId, String ort, List<String> errors) {
        if (catalog == null) {
            return null;
        }
        VariableCatalog.VariableDef def = catalog.get(varId);
        if (def == null) {
            errors.add(ort + ": '" + varId + "' nicht im Variablenkatalog");
        }
        return def;
    }

    private static void checkLevelRank(VariableCatalog.VariableDef ke, String varId, String targetLevel, String ort, List<String> errors) {
        if (ke == null || targetLevel == null || !VariableCatalog.LEVEL_RANK.containsKey(targetLevel)) {
            return;
        }
        if ("abgeleitet".equals(ke.rolle) || varId.startsWith("wirksam.")) {
            return;
        }
        if (ke.ebene != null && VariableCatalog.LEVEL_RANK.containsKey(ke.ebene)) {
            if (VariableCatalog.LEVEL_RANK.get(ke.ebene) > VariableCatalog.LEVEL_RANK.get(targetLevel)) {
                errors.add(ort + ": Variable " + varId + " (Ebene " + ke.ebene + ") auf höherer Ebene " + targetLevel + " nicht auflösbar");
            }
        }
    }

    private static final class NachweisHolder {

        final String path;
        final JsonNode nachweis;
        final JsonNode ownerEntry;

        NachweisHolder(String path, JsonNode nachweis, JsonNode ownerEntry) {
            this.path = path;
            this.nachweis = nachweis;
            this.ownerEntry = ownerEntry;
        }
    }

    private static void collectNachweise(JsonNode node, String path, List<NachweisHolder> out) {
        if (node.isObject()) {
            if (node.has("nachweis") && node.get("nachweis").isObject()) {
                out.add(new NachweisHolder(path, node.get("nachweis"), node));
            }
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (!"nachweis".equals(e.getKey())) {
                    collectNachweise(e.getValue(), path + "/" + e.getKey(), out);
                }
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                collectNachweise(node.get(i), path + "/" + i, out);
            }
        }
    }

    private static void collectTodoTexts(JsonNode obj, String path, List<String> out) {
        if (obj.isTextual()) {
            if (containsTodo(obj.textValue())) {
                out.add(path);
            }
        } else if (obj.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = obj.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String k = e.getKey();
                JsonNode v = e.getValue();
                if ("nachweis".equals(k) || TODO_IGNORED_KEYS.contains(k)) {
                    continue;
                }
                if (v.isObject() && v.has("nachweis")) {
                    continue;
                }
                if (v.isArray()) {
                    for (int i = 0; i < v.size(); i++) {
                        JsonNode x = v.get(i);
                        if (!(x.isObject() && x.has("nachweis"))) {
                            collectTodoTexts(x, path + "/" + k + "/" + i, out);
                        }
                    }
                    continue;
                }
                collectTodoTexts(v, path + "/" + k, out);
            }
        }
    }

    public static boolean containsTodo(String s) {
        return s != null && TODO_PATTERN.matcher(s).find();
    }

    private static void checkId(JsonNode n, String path, List<String> errors) {
        if (!n.isTextual() || !ID_PATTERN.matcher(n.textValue()).matches()) {
            errors.add("Schema: " + path + ": ungültige ID '" + n.asText() + "'");
        }
    }

    private static LocalDate checkDate(JsonNode n, String path, boolean nullable, List<String> errors) {
        if (n.isNull() || n.isMissingNode()) {
            if (!nullable) {
                errors.add("Schema: " + path + ": Datum fehlt");
            }
            return null;
        }
        if (!n.isTextual() || !DATE_PATTERN.matcher(n.textValue()).matches()) {
            errors.add("Schema: " + path + ": ungültiges Datum '" + n.asText() + "'");
            return null;
        }
        try {
            return LocalDate.parse(n.textValue());
        } catch (DateTimeParseException e) {
            errors.add("Schema: " + path + ": ungültiges Kalenderdatum '" + n.textValue() + "'");
            return null;
        }
    }

    private static void registerSubId(String id, String section, Map<String, String> allIds, List<String> errors) {
        if (id == null || id.isEmpty()) {
            return;
        }
        String prev = allIds.putIfAbsent(id, section);
        if (prev != null) {
            errors.add("ID doppelt: " + id + " (" + section + " und " + prev + ")");
        }
    }

    private static Map<String, JsonNode> indexById(JsonNode arr) {
        Map<String, JsonNode> m = new LinkedHashMap<String, JsonNode>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                m.put(n.path("id").asText(), n);
            }
        }
        return m;
    }

    private static List<String> fieldNamesSorted(JsonNode obj) {
        List<String> list = new ArrayList<String>();
        if (obj != null && obj.isObject()) {
            Iterator<String> it = obj.fieldNames();
            while (it.hasNext()) {
                list.add(it.next());
            }
            Collections.sort(list);
        }
        return list;
    }
}
