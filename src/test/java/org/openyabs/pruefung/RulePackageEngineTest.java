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
package org.openyabs.pruefung;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.openyabs.pruefung.engine.ConditionEvaluator;
import org.openyabs.pruefung.engine.ConditionEvaluator.ConditionResult;
import org.openyabs.pruefung.engine.ConditionEvaluator.FieldResolver;
import org.openyabs.pruefung.engine.ConditionEvaluator.ResolvedField;
import org.openyabs.pruefung.engine.FormulaAst.ValueType;
import org.openyabs.pruefung.engine.FormulaEvaluator;
import org.openyabs.pruefung.engine.FormulaEvaluator.BoundValue;
import org.openyabs.pruefung.engine.FormulaEvaluator.EvalResult;
import org.openyabs.pruefung.engine.FormulaEvaluator.Qualifier;
import org.openyabs.pruefung.engine.FormulaParser;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.engine.PlantTreeResolver;
import org.openyabs.pruefung.engine.PlantTreeResolver.IntervalProposalInput;
import org.openyabs.pruefung.engine.PlantTreeResolver.IntervalRecommendation;
import org.openyabs.pruefung.engine.PlantTreeResolver.TreeNode;
import org.openyabs.pruefung.engine.RulePackageDiff;
import org.openyabs.pruefung.engine.RulePackageValidator;
import org.openyabs.pruefung.engine.RulePackageValidator.ValidationReport;
import org.openyabs.pruefung.engine.UnitSystem;
import org.openyabs.pruefung.engine.VariableCatalog;

class RulePackageEngineTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode loadSharedVectors() throws Exception {
        String text = Files.readString(Path.of("plugins/pruefung/specs/shared_test_vectors.json"), StandardCharsets.UTF_8);
        return MAPPER.readTree(text);
    }

    @Test
    void jcsVectorsMatchPythonReferenceByteForByte() throws Exception {
        JsonNode vectors = loadSharedVectors();
        for (JsonNode tc : vectors.get("jcs")) {
            String id = tc.get("id").asText();
            JsonNode parsed = JcsCanonicalizer.parseStrictIJson(tc.get("inputJson").asText());
            String canon = JcsCanonicalizer.canonicalRulePackageText(parsed);
            String sha = JcsCanonicalizer.canonicalRulePackageSha256(parsed);
            assertEquals(tc.get("expectedCanonical").asText(), canon, "JCS canonical mismatch for " + id);
            assertEquals(tc.get("expectedSha256").asText(), sha, "JCS SHA-256 mismatch for " + id);
        }

        for (JsonNode rej : vectors.get("jcsReject")) {
            String id = rej.get("id").asText();
            assertThrows(IllegalArgumentException.class,
                    () -> JcsCanonicalizer.parseStrictIJson(rej.get("inputJson").asText()),
                    "Expected I-JSON rejection for " + id);
        }
    }

    @Test
    void templateRulePackageMatchesPythonReferenceValidatorHash() throws Exception {
        VariableCatalog catalog = VariableCatalog.loadBundled();
        assertEquals("1.0", catalog.version());

        String templateJson = Files.readString(Path.of("plugins/pruefung/specs/regelpaket-vorlage-1.2.json"), StandardCharsets.UTF_8);
        ValidationReport report = RulePackageValidator.validate(templateJson, catalog);

        assertTrue(report.valid, "Expected template valid, got errors: " + report.errors);
        assertEquals(22, report.totalNachweise);
        assertEquals(22, report.unverifiedCount);
        assertTrue(report.draftMode);
        // Exact SHA-256 produced by python3 -I plugins/pruefung/specs/pruefe_regelpaket_v1.2.py
        assertEquals("f39e3b17103248afbfe102b514f269b31a9b791fcef95f7da807c93384d1c470", report.sha256);
    }

    @Test
    void sharedConditionVectorsPass() throws Exception {
        VariableCatalog catalog = VariableCatalog.loadBundled();
        JsonNode vectors = loadSharedVectors();
        for (JsonNode tc : vectors.get("bedingungen")) {
            String id = tc.get("id").asText();
            Set<String> absent = new HashSet<String>();
            for (JsonNode a : tc.path("strukturellAbwesend")) {
                absent.add(a.asText());
            }
            JsonNode werte = tc.path("werte");
            FieldResolver resolver = varId -> {
                if (absent.contains(varId)) {
                    return ResolvedField.absent();
                }
                VariableCatalog.VariableDef def = catalog.get(varId);
                String unit = def != null ? def.einheit : null;
                if (!werte.has(varId) || werte.get(varId).isNull()) {
                    return ResolvedField.missing(unit, "n1");
                }
                JsonNode v = werte.get(varId);
                if (v.isArray()) {
                    List<String> list = new ArrayList<String>();
                    for (JsonNode el : v) {
                        list.add(el.asText());
                    }
                    return ResolvedField.present(list, null, "n1");
                }
                if (v.isNumber()) {
                    return ResolvedField.present(v.doubleValue(), unit, "n1");
                }
                if (v.isBoolean()) {
                    return ResolvedField.present(v.booleanValue(), null, "n1");
                }
                return ResolvedField.present(v.asText(), null, "n1");
            };

            ConditionResult res = ConditionEvaluator.evaluate(tc.get("bedingung"), resolver, catalog);
            assertEquals(tc.get("erwartet").asText(), res.truthValue.wireName, "Condition vector failed: " + id);
        }
    }

    @Test
    void sharedFormulaAndTypeErrorVectorsPass() throws Exception {
        JsonNode vectors = loadSharedVectors();
        for (JsonNode tc : vectors.get("formeln")) {
            String id = tc.get("id").asText();
            Map<String, ValueType> types = new HashMap<String, ValueType>();
            Map<String, String> units = new HashMap<String, String>();
            for (JsonNode v : tc.path("variablen")) {
                String n = v.get("name").asText();
                types.put(n, parseValueType(v.get("typ").asText()));
                units.put(n, v.path("einheit").isTextual() ? v.get("einheit").textValue() : null);
            }
            FormulaParser.ParseResult parsed = FormulaParser.parse(tc.get("ausdruck").asText(), types);

            Map<String, BoundValue> env = new HashMap<String, BoundValue>();
            JsonNode werte = tc.path("werte");
            Iterator<Map.Entry<String, JsonNode>> it = werte.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String k = e.getKey();
                JsonNode val = e.getValue();
                if (val.isNull()) {
                    env.put(k, BoundValue.missing(units.get(k)));
                } else if (val.isNumber()) {
                    env.put(k, BoundValue.number(val.doubleValue(), units.get(k)));
                } else if (val.isBoolean()) {
                    env.put(k, BoundValue.bool(val.booleanValue()));
                } else {
                    env.put(k, BoundValue.text(val.asText()));
                }
            }

            Map<String, JsonNode> tableMap = new HashMap<String, JsonNode>();
            if (tc.has("tabellen")) {
                Iterator<Map.Entry<String, JsonNode>> ti = tc.get("tabellen").fields();
                while (ti.hasNext()) {
                    Map.Entry<String, JsonNode> te = ti.next();
                    tableMap.put(te.getKey(), te.getValue());
                }
            }
            FormulaEvaluator eval = new FormulaEvaluator(env, FormulaEvaluator.fromTablesJson(tableMap));
            EvalResult res = eval.evaluate(parsed.ast);
            String expectedStatus = tc.get("erwartetStatus").asText();
            if ("ok".equals(expectedStatus)) {
                assertTrue(res.isOk(), "Formula " + id + " expected OK, got: " + res.reason);
                if (tc.has("erwartetZahl")) {
                    assertEquals(tc.get("erwartetZahl").doubleValue(), res.asDouble(), 1e-9, "Formula value mismatch: " + id);
                }
                if (tc.has("erwartetBool")) {
                    assertEquals(tc.get("erwartetBool").booleanValue(), res.asBoolean(), "Formula bool mismatch: " + id);
                }
            } else {
                assertFalse(res.isOk(), "Formula " + id + " expected nicht_bewertbar, got: " + res.value);
            }
        }

        for (JsonNode tc : vectors.get("formelTypFehler")) {
            String id = tc.get("id").asText();
            Map<String, ValueType> types = new HashMap<String, ValueType>();
            for (JsonNode v : tc.path("variablen")) {
                types.put(v.get("name").asText(), parseValueType(v.get("typ").asText()));
            }
            String expectedTyp = tc.get("ergebnisTyp").asText();
            boolean rejected = false;
            try {
                FormulaParser.ParseResult p = FormulaParser.parse(tc.get("ausdruck").asText(), types);
                if ("bedingung".equals(expectedTyp) && p.resultType != ValueType.BOOL) {
                    rejected = true;
                }
                if ("zahl".equals(expectedTyp) && p.resultType != ValueType.ZAHL) {
                    rejected = true;
                }
            } catch (FormulaParser.FormulaSyntaxException expected) {
                rejected = true;
            }
            assertTrue(rejected, "Type error vector was not rejected: " + id);
        }
    }

    @Test
    void sharedQualifierVectorsPass() throws Exception {
        JsonNode vectors = loadSharedVectors();
        for (JsonNode tc : vectors.get("qualifikatoren")) {
            String id = tc.get("id").asText();
            Map<String, ValueType> types = new HashMap<String, ValueType>();
            Map<String, String> units = new HashMap<String, String>();
            for (JsonNode v : tc.path("variablen")) {
                types.put(v.get("name").asText(), parseValueType(v.get("typ").asText()));
                units.put(v.get("name").asText(), v.path("einheit").asText(null));
            }
            FormulaParser.ParseResult parsed = FormulaParser.parse(tc.get("ausdruck").asText(), types);
            Map<String, BoundValue> env = new HashMap<String, BoundValue>();
            Iterator<Map.Entry<String, JsonNode>> it = tc.path("werte").fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode obj = e.getValue();
                Qualifier q = Qualifier.parse(obj.path("qualifikator").asText("="));
                env.put(e.getKey(), BoundValue.number(obj.get("wert").doubleValue(), q, units.get(e.getKey())));
            }
            EvalResult res = new FormulaEvaluator(env, null).evaluate(parsed.ast);
            if ("ok".equals(tc.get("erwartetStatus").asText())) {
                assertTrue(res.isOk(), "Qualifier vector " + id + " expected OK, got: " + res.reason);
                assertEquals(tc.get("erwartetBool").booleanValue(), res.asBoolean(), "Qualifier bool mismatch: " + id);
            } else {
                assertFalse(res.isOk(), "Qualifier vector " + id + " expected nicht_bewertbar, got: " + res.value);
            }
        }
    }

    @Test
    void sharedAncestorAndRcboResolutionVectorsPass() throws Exception {
        VariableCatalog catalog = VariableCatalog.loadBundled();
        JsonNode vectors = loadSharedVectors();
        JsonNode vorf = vectors.get("vorfahrenAufloesung");
        TreeNode root = buildTree(vorf.get("baum"));

        for (JsonNode q : vorf.get("abfragen")) {
            String id = q.get("id").asText();
            TreeNode node = PlantTreeResolver.findNode(root, q.get("knotenId").asText());
            assertNotNull(node, "Node not found: " + q.get("knotenId").asText());
            ResolvedField rf = PlantTreeResolver.resolve(node, q.get("variable").asText(), catalog);
            if (q.path("erwartetStrukturellAbwesend").asBoolean(false)) {
                assertTrue(rf.knownAbsent, "Expected structurally absent for " + id);
            } else {
                assertFalse(rf.knownAbsent, "Did not expect absent for " + id);
                JsonNode exp = q.get("erwartetWert");
                if (exp.isNumber()) {
                    assertEquals(exp.doubleValue(), ((Number) rf.value).doubleValue(), 1e-9, id);
                } else {
                    assertEquals(exp.asText(), String.valueOf(rf.value), id);
                }
                assertEquals(q.get("erwartetQuelleKnotenId").asText(), rf.sourceNodeId, "Source node mismatch for " + id);
            }
        }

        // RCBO evaluates both stromkreis and rcd levels
        TreeNode rcbo = PlantTreeResolver.findNode(root, "sk-rcbo-1");
        assertEquals(List.of("stromkreis", "rcd"), rcbo.effectiveLevels());
    }

    @Test
    void sharedIntervalProposalVectorsPass() throws Exception {
        VariableCatalog catalog = VariableCatalog.loadBundled();
        JsonNode vectors = loadSharedVectors();
        for (JsonNode tc : vectors.get("prueffristVorschlaege")) {
            String id = tc.get("id").asText();
            Double stdMonths = tc.path("standardFristMonate").isNumber() ? tc.get("standardFristMonate").doubleValue() : null;
            List<IntervalProposalInput> props = new ArrayList<IntervalProposalInput>();
            for (JsonNode p : tc.get("vorschlaege")) {
                props.add(new IntervalProposalInput(p.get("id").asText(), p.get("fristMonate").doubleValue(), p.get("anwendbarWenn")));
            }
            Map<String, FieldResolver> resolvers = new LinkedHashMap<String, FieldResolver>();
            for (JsonNode tb : tc.get("teilbereiche")) {
                String nid = tb.get("knotenId").asText();
                JsonNode w = tb.get("werte");
                resolvers.put(nid, varId -> {
                    if (!w.has(varId) || w.get(varId).isNull()) {
                        return ResolvedField.missing(null, nid);
                    }
                    JsonNode v = w.get(varId);
                    if (v.isArray()) {
                        List<String> list = new ArrayList<String>();
                        for (JsonNode el : v) {
                            list.add(el.asText());
                        }
                        return ResolvedField.present(list, null, nid);
                    }
                    return ResolvedField.present(v.asText(), null, nid);
                });
            }
            IntervalRecommendation rec = PlantTreeResolver.evaluateIntervalProposals(stdMonths, props, resolvers, catalog);
            JsonNode exp = tc.get("erwartet");
            assertEquals(exp.get("status").asText(), rec.status, id);
            if (exp.get("empfohleneFristMonate").isNull()) {
                assertNull(rec.recommendedMonths, id);
            } else {
                assertEquals(exp.get("empfohleneFristMonate").doubleValue(), rec.recommendedMonths, 1e-9, id);
            }
            assertEquals(exp.get("offeneUnklar").size(), rec.openUnklar.size(), id);
        }
    }

    @Test
    void validatorRejectsReferenceErrorCasesAndComputesDiff() throws Exception {
        VariableCatalog catalog = VariableCatalog.loadBundled();
        String baseText = Files.readString(Path.of("plugins/pruefung/specs/regelpaket-vorlage-1.2.json"), StandardCharsets.UTF_8);

        // 1. Word-boundary TODO check: "Fotodokumentation" is valid, "TODO:" is rejected
        assertFalse(RulePackageValidator.containsTodo("Fotodokumentation der Verteilung"));
        assertTrue(RulePackageValidator.containsTodo("TODO: ergänzen"));
        assertTrue(RulePackageValidator.containsTodo("offene TODOs"));

        // 2. Verified parameter with null value -> rejected
        ObjectNode verifiedNullParam = (ObjectNode) MAPPER.readTree(baseText);
        ObjectNode p0 = (ObjectNode) verifiedNullParam.get("parameter").get(0);
        ObjectNode n0 = (ObjectNode) p0.get("nachweis");
        n0.put("fundstelle", "Abschnitt 1");
        n0.put("verified", true);
        n0.put("verifiedBy", "Max Prüfer");
        n0.put("verifiedAt", "2026-12-04");
        ValidationReport rNull = RulePackageValidator.validate(MAPPER.writeValueAsString(verifiedNullParam), catalog);
        assertFalse(rNull.valid);
        assertTrue(rNull.errors.stream().anyMatch(e -> e.contains("wert=null")));

        // 3. Formula cycle -> rejected
        ObjectNode cyclePkg = (ObjectNode) MAPPER.readTree(baseText);
        ArrayNode formeln = (ArrayNode) cyclePkg.get("formeln");
        formeln.add(MAPPER.readTree("{\"id\":\"cyc-a\",\"bezeichnung\":\"A\",\"ergebnisTyp\":\"zahl\",\"ergebnisEinheit\":\"Ohm\","
                + "\"berechnung\":{\"ausdruck\":\"b + 1\",\"variablen\":[{\"name\":\"b\",\"herkunft\":\"formel\",\"ref\":\"cyc-b\",\"einheit\":\"Ohm\"}]},"
                + "\"darstellung\":\"A\",\"nachweis\":{\"quelleId\":\"eigene-festlegung\",\"fundstelle\":\"Test\",\"verified\":false,\"verifiedBy\":null,\"verifiedAt\":null}}"));
        formeln.add(MAPPER.readTree("{\"id\":\"cyc-b\",\"bezeichnung\":\"B\",\"ergebnisTyp\":\"zahl\",\"ergebnisEinheit\":\"Ohm\","
                + "\"berechnung\":{\"ausdruck\":\"a + 1\",\"variablen\":[{\"name\":\"a\",\"herkunft\":\"formel\",\"ref\":\"cyc-a\",\"einheit\":\"Ohm\"}]},"
                + "\"darstellung\":\"B\",\"nachweis\":{\"quelleId\":\"eigene-festlegung\",\"fundstelle\":\"Test\",\"verified\":false,\"verifiedBy\":null,\"verifiedAt\":null}}"));
        ValidationReport rCycle = RulePackageValidator.validate(MAPPER.writeValueAsString(cyclePkg), catalog);
        assertFalse(rCycle.valid);
        assertTrue(rCycle.errors.stream().anyMatch(e -> e.contains("Zyklus")));

        // 4. Dimension mismatch (Ohm vs V) -> rejected
        ObjectNode dimPkg = (ObjectNode) MAPPER.readTree(baseText);
        ((ObjectNode) dimPkg.get("formeln").get(0).get("berechnung").get("variablen").get(0)).put("einheit", "V");
        ValidationReport rDim = RulePackageValidator.validate(MAPPER.writeValueAsString(dimPkg), catalog);
        assertFalse(rDim.valid);
        assertTrue(rDim.errors.stream().anyMatch(e -> e.contains("dimensionsfremde")));

        // 5. Level violation: stromkreis.* inside verteiler rule -> rejected
        ObjectNode lvlPkg = (ObjectNode) MAPPER.readTree(baseText);
        ((ObjectNode) lvlPkg.get("pruefregeln").get(1)).put("ebene", "verteiler");
        ValidationReport rLvl = RulePackageValidator.validate(MAPPER.writeValueAsString(lvlPkg), catalog);
        assertFalse(rLvl.valid);
        assertTrue(rLvl.errors.stream().anyMatch(e -> e.contains("nicht auflösbar")));

        // 6. UnitSystem conversions
        assertEquals(0.03, UnitSystem.convert(30.0, "mA", "A"), 1e-12);
        assertEquals(24.0, UnitSystem.convert(2.0, "Jahre", "Monate"), 1e-12);
        assertFalse(UnitSystem.sameDimension("Grad_C", "K"));
        assertThrows(IllegalArgumentException.class, () -> UnitSystem.convert(1.0, "Grad_C", "K"));

        // 7. RulePackageDiff detects added/modified entries
        List<RulePackageDiff.DiffEntry> diff = RulePackageDiff.diff(MAPPER.readTree(baseText), cyclePkg);
        assertEquals(2, diff.size());
    }

    private static ValueType parseValueType(String s) {
        switch (s) {
            case "zahl":
                return ValueType.ZAHL;
            case "bool":
                return ValueType.BOOL;
            case "text":
                return ValueType.TEXT;
            default:
                return ValueType.UNBEKANNT;
        }
    }

    private static TreeNode buildTree(JsonNode node) {
        Map<String, Object> fields = new LinkedHashMap<String, Object>();
        Iterator<Map.Entry<String, JsonNode>> it = node.path("felder").fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode v = e.getValue();
            if (v.isNull()) {
                fields.put(e.getKey(), null);
            } else if (v.isArray()) {
                List<String> list = new ArrayList<String>();
                for (JsonNode el : v) {
                    list.add(el.asText());
                }
                fields.put(e.getKey(), list);
            } else if (v.isNumber()) {
                fields.put(e.getKey(), v.doubleValue());
            } else if (v.isBoolean()) {
                fields.put(e.getKey(), v.booleanValue());
            } else {
                fields.put(e.getKey(), v.asText());
            }
        }
        List<TreeNode> kids = new ArrayList<TreeNode>();
        for (JsonNode ch : node.path("kinder")) {
            kids.add(buildTree(ch));
        }
        return new TreeNode(
                node.get("id").asText(),
                node.get("ebene").asText(),
                node.path("istRcbo").asBoolean(false),
                fields,
                Map.of(),
                kids);
    }
}
