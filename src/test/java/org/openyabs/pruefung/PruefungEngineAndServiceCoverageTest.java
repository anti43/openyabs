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
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.archive.ArchiveRequest;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.engine.ConditionEvaluator;
import org.openyabs.pruefung.engine.ConditionEvaluator.ResolvedField;
import org.openyabs.pruefung.engine.ConditionEvaluator.TruthValue;
import org.openyabs.pruefung.engine.FormulaEvaluator;
import org.openyabs.pruefung.engine.FormulaEvaluator.BoundValue;
import org.openyabs.pruefung.engine.FormulaEvaluator.EvalResult;
import org.openyabs.pruefung.engine.FormulaEvaluator.Qualifier;
import org.openyabs.pruefung.engine.FormulaParser;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.engine.PlantTreeResolver;
import org.openyabs.pruefung.engine.PlantTreeResolver.IntervalProposalInput;
import org.openyabs.pruefung.engine.PlantTreeResolver.TreeNode;
import org.openyabs.pruefung.engine.RulePackageDiff;
import org.openyabs.pruefung.engine.RulePackageValidator;
import org.openyabs.pruefung.engine.RulePackageValidator.ValidationReport;
import org.openyabs.pruefung.engine.UnitSystem;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.AttachmentRecord;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.ChecklistAnswerRecord;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.MeasuringInstrument;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PaPointRecord;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.DomainModels.RulePackageRecord;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.pdfa.FopPdfAService;
import org.openyabs.pruefung.pdfa.PdfADocument;
import org.openyabs.pruefung.pdfa.PdfAException;
import org.openyabs.pruefung.service.CompletenessGate;
import org.openyabs.pruefung.service.CompletenessGate.GateResult;
import org.openyabs.pruefung.service.InspectionWorkflowService;
import org.openyabs.pruefung.service.PruefReportGenerator;
import org.openyabs.pruefung.service.RuleEvaluationService;
import org.openyabs.pruefung.service.RuleEvaluationService.OrderEvaluationReport;

/**
 * Comprehensive coverage tests for the rule engine, validator, completeness gate,
 * workflow service, PDF/A report generator, and FOP PDF/A-3b service.
 */
class PruefungEngineAndServiceCoverageTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    private static byte[] tinyPng() throws Exception {
        BufferedImage img = new BufferedImage(12, 12, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 12; x++) {
            for (int y = 0; y < 12; y++) {
                img.setRGB(x, y, Color.DARK_GRAY.getRGB());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void formulaEvaluatorConditionEvaluatorUnitsTreeCatalogAndDiffEdgeCases() throws Exception {
        // FormulaEvaluator: unary, wurzel, vorhanden, min/max/abs, power, lazy und/oder, wenn, in, ==/!=, div0, tabelle, qualifiers
        FormulaEvaluator.TableLookup lookup = (tbl, col, keys, units) -> "t1".equals(tbl) && "val".equals(col) ? 10.0 : null;
        Map<String, org.openyabs.pruefung.engine.FormulaAst.ValueType> types = Map.ofEntries(
                Map.entry("x", org.openyabs.pruefung.engine.FormulaAst.ValueType.ZAHL),
                Map.entry("y", org.openyabs.pruefung.engine.FormulaAst.ValueType.ZAHL),
                Map.entry("gt5", org.openyabs.pruefung.engine.FormulaAst.ValueType.ZAHL),
                Map.entry("lt5", org.openyabs.pruefung.engine.FormulaAst.ValueType.ZAHL),
                Map.entry("s", org.openyabs.pruefung.engine.FormulaAst.ValueType.TEXT),
                Map.entry("bTrue", org.openyabs.pruefung.engine.FormulaAst.ValueType.BOOL),
                Map.entry("bFalse", org.openyabs.pruefung.engine.FormulaAst.ValueType.BOOL),
                Map.entry("miss", org.openyabs.pruefung.engine.FormulaAst.ValueType.ZAHL),
                Map.entry("absVar", org.openyabs.pruefung.engine.FormulaAst.ValueType.ZAHL));
        Map<String, BoundValue> env = Map.ofEntries(
                Map.entry("x", BoundValue.number(5.0, "Ohm")),
                Map.entry("y", BoundValue.number(0.0, "Ohm")),
                Map.entry("gt5", BoundValue.number(5.0, Qualifier.GT, "Ohm")),
                Map.entry("lt5", BoundValue.number(5.0, Qualifier.LT, "Ohm")),
                Map.entry("s", BoundValue.text("TN-S")),
                Map.entry("bTrue", BoundValue.bool(true)),
                Map.entry("bFalse", BoundValue.bool(false)),
                Map.entry("miss", BoundValue.missing("Ohm")),
                Map.entry("absVar", BoundValue.absent()));
        FormulaEvaluator ev = new FormulaEvaluator(env, lookup);
        java.util.function.Function<String, EvalResult> evalExpr = expr -> ev.evaluate(FormulaParser.parse(expr, types).ast);

        assertEquals(-5.0, evalExpr.apply("-x").asDouble());
        assertEquals(true, evalExpr.apply("nicht bFalse").asBoolean());
        assertEquals(false, evalExpr.apply("bFalse und miss > 1").asBoolean()); // lazy short-circuit
        assertEquals(true, evalExpr.apply("bTrue oder miss > 1").asBoolean());
        assertEquals(false, evalExpr.apply("miss > 1 und bFalse").asBoolean());
        assertEquals(true, evalExpr.apply("miss > 1 oder bTrue").asBoolean());
        assertFalse(evalExpr.apply("miss > 1 und bTrue").isOk());
        assertFalse(evalExpr.apply("miss > 1 oder bFalse").isOk());
        assertEquals(3.0, evalExpr.apply("wurzel(9)").asDouble());
        assertFalse(evalExpr.apply("wurzel(-1)").isOk());
        assertEquals(8.0, evalExpr.apply("2 ^ 3").asDouble());
        assertEquals(true, evalExpr.apply("vorhanden(x)").asBoolean());
        assertEquals(false, evalExpr.apply("vorhanden(miss)").asBoolean());
        assertEquals(false, evalExpr.apply("vorhanden(absVar)").asBoolean());
        assertEquals(2.0, evalExpr.apply("min(5, 2, 9)").asDouble());
        assertEquals(9.0, evalExpr.apply("max(5, 2, 9)").asDouble());
        assertEquals(5.0, evalExpr.apply("abs(-x)").asDouble());
        assertEquals(true, evalExpr.apply("s == \"TN-S\"").asBoolean());
        assertEquals(true, evalExpr.apply("s != \"TT\"").asBoolean());
        assertEquals(true, evalExpr.apply("bTrue != bFalse").asBoolean());
        assertEquals(true, evalExpr.apply("x != 6").asBoolean());
        assertEquals(true, evalExpr.apply("-x in [-5, -1, 0]").asBoolean());
        assertEquals(true, evalExpr.apply("s in [\"TN-S\", \"TN-C-S\"]").asBoolean());
        assertEquals(10.0, evalExpr.apply("tabelle(\"t1\", \"val\", x)").asDouble());
        assertFalse(evalExpr.apply("tabelle(\"missing\", \"val\", x)").isOk());
        assertFalse(evalExpr.apply("x / y").isOk()); // division by zero
        assertEquals(1.0, evalExpr.apply("wenn(bTrue, 1, x / y)").asDouble()); // lazy wenn
        assertEquals(2.0, evalExpr.apply("wenn(bFalse, x / y, 2)").asDouble());

        // Qualifier comparisons (GT & LT on LHS & RHS + both qualified -> nichtBewertbar + arithmetic -> nichtBewertbar)
        assertEquals(true, evalExpr.apply("gt5 > 4").asBoolean());
        assertEquals(true, evalExpr.apply("gt5 >= 5").asBoolean());
        assertEquals(false, evalExpr.apply("gt5 <= 5").asBoolean());
        assertEquals(false, evalExpr.apply("gt5 < 5").asBoolean());
        assertFalse(evalExpr.apply("gt5 > 6").isOk());
        assertEquals(true, evalExpr.apply("lt5 < 6").asBoolean());
        assertEquals(true, evalExpr.apply("lt5 <= 5").asBoolean());
        assertEquals(false, evalExpr.apply("lt5 >= 5").asBoolean());
        assertEquals(false, evalExpr.apply("lt5 > 5").asBoolean());
        assertFalse(evalExpr.apply("lt5 < 4").isOk());
        assertEquals(true, evalExpr.apply("4 < gt5").asBoolean());
        assertEquals(true, evalExpr.apply("6 > lt5").asBoolean());
        assertFalse(evalExpr.apply("gt5 > lt5").isOk());
        assertFalse(evalExpr.apply("gt5 + 1").isOk());
        assertFalse(evalExpr.apply("gt5 == 5").isOk());
        assertFalse(evalExpr.apply("gt5 != 5").isOk());
        assertEquals(Qualifier.EQ, Qualifier.parse(null));
        assertEquals(Qualifier.GT, Qualifier.parse(">"));
        assertEquals(Qualifier.LT, Qualifier.parse("<"));
        assertThrows(IllegalArgumentException.class, () -> Qualifier.parse("~"));

        // ConditionEvaluator: alle + all supported Format 1.2 operators (in, nicht_in, <, <=, >, >=, vorhanden, fehlt, absent, missing)
        VariableCatalog cat = VariableCatalog.loadBundled();
        ConditionEvaluator.FieldResolver res = var -> switch (var) {
            case "objekt.netzsystem" -> ResolvedField.present("TN-S", null, "n0");
            case "objekt.errichtungsjahr" -> ResolvedField.present(2015, "Jahr", "n0");
            case "stromkreis.tags" -> ResolvedField.present(List.of("a", "b"), null, "n1");
            case "stromkreis.empty" -> ResolvedField.present("", null, "n1");
            case "stromkreis.emptyList" -> ResolvedField.present(List.of(), null, "n1");
            case "stromkreis.flag" -> ResolvedField.present(true, null, "n1");
            case "stromkreis.absent" -> ResolvedField.absent();
            default -> ResolvedField.missing(null, "n1");
        };
        assertEquals(TruthValue.WAHR, ConditionEvaluator.evaluate(null, res, cat).truthValue);
        assertEquals(TruthValue.WAHR, ConditionEvaluator.evaluate(MAPPER.readTree("{\"alle\":[]}"), res, cat).truthValue);
        assertEquals(TruthValue.UNKLAR, ConditionEvaluator.evaluate(MAPPER.readTree("""
                {"alle":[
                  {"variable":"objekt.netzsystem","operator":"in","werte":["TN-S"]},
                  {"variable":"stromkreis.unknown","operator":"in","werte":["x"]}
                ]}"""), res, cat).truthValue);
        assertEquals(TruthValue.FALSCH, ConditionEvaluator.evaluate(MAPPER.readTree("""
                {"alle":[
                  {"variable":"objekt.netzsystem","operator":"in","werte":["TT","IT"]},
                  {"variable":"stromkreis.unknown","operator":"in","werte":["x"]}
                ]}"""), res, cat).truthValue);
        assertEquals(TruthValue.WAHR, ConditionEvaluator.evaluate(MAPPER.readTree("""
                {"alle":[
                  {"variable":"objekt.netzsystem","operator":"nicht_in","werte":["TT"]},
                  {"variable":"objekt.errichtungsjahr","operator":">=","wert":2015},
                  {"variable":"objekt.errichtungsjahr","operator":"<=","wert":2020},
                  {"variable":"objekt.errichtungsjahr","operator":">","wert":2010},
                  {"variable":"objekt.errichtungsjahr","operator":"<","wert":2025},
                  {"variable":"stromkreis.tags","operator":"in","werte":["a"]},
                  {"variable":"stromkreis.tags","operator":"vorhanden"},
                  {"variable":"stromkreis.flag","operator":"vorhanden"},
                  {"variable":"stromkreis.empty","operator":"fehlt"},
                  {"variable":"stromkreis.emptyList","operator":"fehlt"},
                  {"variable":"stromkreis.absent","operator":"fehlt"},
                  {"variable":"stromkreis.absent","operator":"nicht_in","werte":["x"]}
                ]}"""), res, cat).truthValue);

        // UnitSystem edge cases
        assertFalse(UnitSystem.knownUnits().isEmpty());
        assertNull(UnitSystem.dimensionOf("not-a-unit"));
        assertFalse(UnitSystem.sameDimension("Ohm", "ms"));
        assertThrows(IllegalArgumentException.class, () -> UnitSystem.convert(1.0, "foo", "Ohm"));
        assertThrows(IllegalArgumentException.class, () -> UnitSystem.convert(1.0, "Ohm", "ms"));

        // VariableCatalog.parse validation error branches
        assertThrows(IllegalArgumentException.class, () -> VariableCatalog.parse("not-json"));
        assertThrows(IllegalArgumentException.class, () -> VariableCatalog.parse("{}"));
        assertThrows(IllegalArgumentException.class, () -> VariableCatalog.parse("""
                {"version":"1.0","variablen":[
                  {},
                  {"id":"v1","datentyp":"zahl","einheit":"BOGUS","ebene":"bogus","rolle":"bogus","qualifikatorErlaubt":"yes"},
                  {"id":"v1","datentyp":"text","ebene":"objekt","rolle":"stammdatum","qualifikatorErlaubt":true}
                ]}"""));

        // PlantTreeResolver edge cases (findNode, resolveQualifier, wirksam skipping RCD, RCBO, interval proposals)
        TreeNode sk = new TreeNode("sk1", "stromkreis", true,
                Map.of("stromkreis.schleifenimpedanz_ZS", 0.5),
                Map.of("stromkreis.schleifenimpedanz_ZS", Qualifier.LT), List.of());
        TreeNode rcd = new TreeNode("rcd1", "rcd", false, Map.of(), Map.of(), List.of(sk));
        TreeNode ber = new TreeNode("b1", "bereich", false, Map.of(), Map.of(), List.of(rcd));
        TreeNode root = new TreeNode("obj1", "objekt", false,
                Map.of("objekt.netzsystem", "TN-S"), Map.of(), List.of(ber));
        assertEquals(sk, PlantTreeResolver.findNode(root, "sk1"));
        assertNull(PlantTreeResolver.findNode(root, "missing"));
        assertNull(PlantTreeResolver.findNode(null, "sk1"));
        assertEquals(List.of("stromkreis", "rcd"), sk.effectiveLevels());
        assertEquals(Qualifier.LT, PlantTreeResolver.resolveQualifier(sk, "stromkreis.schleifenimpedanz_ZS", cat));
        assertEquals("TN-S", PlantTreeResolver.resolve(sk, "wirksam.netzsystem", cat).value);
        assertEquals(Qualifier.EQ, PlantTreeResolver.resolveQualifier(sk, "wirksam.netzsystem", cat));
        assertTrue(PlantTreeResolver.resolve(sk, "wirksam.nonexistent_xyz", cat).knownAbsent);

        var resolvers = PlantTreeResolver.collectAreaAndDistributionResolvers(root, cat);
        assertEquals(1, resolvers.size());
        var recStd = PlantTreeResolver.evaluateIntervalProposals(48.0, List.of(), resolvers, cat);
        assertEquals("standard", recStd.status);
        var recUnklar = PlantTreeResolver.evaluateIntervalProposals(48.0, List.of(
                new IntervalProposalInput("p-short", 12.0, MAPPER.readTree("""
                        {"alle":[{"variable":"bereich.raumart","operator":"in","werte":["feuchtraum"]}]}"""))),
                resolvers, cat);
        assertEquals("unklar_offen", recUnklar.status);
        var recMatch = PlantTreeResolver.evaluateIntervalProposals(48.0, List.of(
                new IntervalProposalInput("p-tns", 24.0, MAPPER.readTree("""
                        {"alle":[{"variable":"wirksam.netzsystem","operator":"in","werte":["TN-S"]}]}"""))),
                resolvers, cat);
        assertEquals("vorschlag", recMatch.status);
        assertEquals(24.0, recMatch.recommendedMonths);

        // RulePackageDiff
        assertTrue(RulePackageDiff.diff(null, null).isEmpty());
        JsonNode p1 = MAPPER.readTree("{\"parameter\":[{\"id\":\"a\",\"wert\":1},{\"id\":\"b\",\"wert\":2}]}");
        JsonNode p2 = MAPPER.readTree("{\"parameter\":[{\"id\":\"a\",\"wert\":9},{\"id\":\"c\",\"wert\":3}]}");
        assertEquals(2, RulePackageDiff.diff(null, p1).size());
        var diff = RulePackageDiff.diff(p1, p2);
        assertEquals(3, diff.size()); // a MODIFIED, b REMOVED, c ADDED
    }

    @Test
    void rulePackageValidatorCatchesAllStructuralSemanticAndTodoErrors() {
        VariableCatalog cat = VariableCatalog.loadBundled();

        // Invalid JSON & wrong formatVersion
        assertFalse(RulePackageValidator.validate("not-json", cat).valid);
        assertFalse(RulePackageValidator.validate("{\"formatVersion\":\"0.9\"}", cat).valid);

        // Richly broken Format 1.2 package exercising validator branches across every section
        String broken = """
        {
          "formatVersion": "1.2",
          "paket": {
            "id": "BAD ID!",
            "rulesVersion": "",
            "titel": "",
            "benoetigtKatalogVersion": "9.9",
            "gueltigAb": "not-a-date",
            "gueltigBis": "2020-01-01",
            "autor": "TODO Author",
            "erstelltAm": "2026-01-01"
          },
          "quellen": [
            {"id": "q1", "art": "UNGUELTIG", "kennung": "", "ausgabe": "", "titel": "T"},
            {"id": "q1", "art": "Eigene_Festlegung", "kennung": "K", "ausgabe": "2026", "titel": "Dup"}
          ],
          "begriffe": [
            {"id": "b1", "bezeichnung": "TODO Begriff", "erklaerung": "E",
             "nachweis": {"quelleId": "missing-src", "fundstelle": "TODO", "verified": true, "verifiedBy": "", "verifiedAt": "bad-date"}}
          ],
          "auswahllisten": [
            {"id": "l1", "bezeichnung": "Liste", "eintraege": [
              {"code": "C1", "bezeichnung": "C1", "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": true, "verifiedBy": "A", "verifiedAt": "2026-01-01"}},
              {"code": "C1", "bezeichnung": "Dup", "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
            ]}
          ],
          "parameter": [
            {"id": "p1", "bezeichnung": "P", "wert": "not-num", "einheit": "BOGUS",
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}},
            {"id": "p-ok", "bezeichnung": "OK", "wert": 1.0, "einheit": "Ohm",
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": true, "verifiedBy": "A", "verifiedAt": "2026-01-01"}}
          ],
          "tabellen": [
            {"id": "t1", "bezeichnung": "T",
             "schluessel": [{"name": "k", "datentyp": "zahl", "einheit": "BOGUS"}],
             "spalten": [{"name": "c", "datentyp": "zahl", "einheit": "Ohm"}],
             "zeilen": [
               {"schluessel": {"k": 1}, "werte": {"c": "bad"}},
               {"schluessel": {"k": 1}, "werte": {"c": 2.0}}
             ],
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ],
          "formeln": [
            {"id": "f1", "bezeichnung": "Bad syntax", "ergebnisTyp": "invalid",
             "berechnung": {"ausdruck": "1 + +", "variablen": [
               {"name": "u", "herkunft": "katalog", "ref": "does.not.exist", "einheit": "Ohm"},
               {"name": "p", "herkunft": "parameter", "ref": "missing-p", "einheit": "Ohm"}
             ]},
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}},
            {"id": "f2", "bezeichnung": "Undeclared", "ergebnisTyp": "bedingung",
             "berechnung": {"ausdruck": "undeclared_var + 1", "variablen": []},
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ],
          "pruefregeln": [
            {"id": "r1", "bezeichnung": "R", "ebene": "bad_level", "messgroesse": "unknown.var",
             "ersatzverfahrenFuer": "missing-rule",
             "anwendbarWenn": {"alle": [{"variable": "unknown.var", "operator": "bad_op", "wert": 1}]},
             "formelId": "missing-formula", "pflichtmessung": true,
             "beiNichtErfuellt": {"mangelklasseVorschlaege": [{"mangelschemaId": "missing-ms", "klasseCode": "X"}], "meldung": "TODO"},
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ],
          "plausibilitaet": [
            {"id": "pl1", "bezeichnung": "PL", "ebene": "stromkreis", "formelId": "missing-f", "hinweis": "H",
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ],
          "mangelschemata": [
            {"id": "ms1", "bezeichnung": "MS", "klassen": [],
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ],
          "rechtsrahmen": [
            {"id": "rr1", "bezeichnung": "RR", "quellenIds": ["missing-q"], "mangelschemaId": "missing-ms",
             "prueffristRichtwertParameterId": "missing-p",
             "prueffristVorschlaege": [{"id": "pv1", "bezeichnung": "PV", "parameterId": "missing-p",
               "anwendbarWenn": {"alle": [{"variable": "unknown.v", "operator": "==", "wert": "x"}]}}],
             "pdfHinweisTextbausteinIds": ["missing-tb"],
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ],
          "checklisten": [
            {"id": "cl1", "bezeichnung": "CL", "ebene": "bad_level", "punkte": []}
          ],
          "textbausteine": [
            {"id": "tb1", "verwendung": "invalid_use", "text": "TODO text",
             "nachweis": {"quelleId": "q1", "fundstelle": "Abs 1", "verified": false}}
          ]
        }
        """;
        ValidationReport rep = RulePackageValidator.validate(broken, cat);
        assertFalse(rep.valid);
        assertTrue(rep.errors.size() >= 15, "Expected many validation errors, got: " + rep.errors);
        assertTrue(RulePackageValidator.containsTodo("Bitte TODO ergänzen"));
        assertFalse(RulePackageValidator.containsTodo("Autodocumentation"));
    }

    @Test
    void completenessGateCoversAllInspectionAndVisualSurveyBlockers() throws Exception {
        VariableCatalog cat = VariableCatalog.loadBundled();

        // 1. Inspection order triggering EVERY blocker
        OrderAggregate agg = new OrderAggregate();
        agg.order = new InspectionOrder();
        agg.order.orderId = "ord-gate";
        agg.order.protokollTyp = ProtocolType.HAUPTPRUEFUNG;
        agg.rulePackage = new RulePackageRecord();
        agg.rulePackage.paketId = "p";
        agg.rulePackage.rulesVersion = "1.0";
        agg.rulePackage.status = "entwurf";
        agg.rulePackage.unverifiedCount = 1;

        MeasuringInstrument expInst = new MeasuringInstrument();
        expInst.instrumentId = "inst-exp";
        expInst.label = "Altes Gerät";
        expInst.calibrationValidUntil = LocalDate.of(2020, 1, 1);
        agg.instrumentsById.put(expInst.instrumentId, expInst);

        PlantNodeRecord ber = new PlantNodeRecord();
        ber.nodeId = "b1";
        ber.ebene = "bereich";
        ber.bezeichnung = "OP 1";
        ber.datenJson = "{\"bereich.medizinische_raumgruppe\":\"gruppe_1\",\"bereich.betreiber_raumklassifizierung_vorhanden\":false}";
        PlantNodeRecord excl = new PlantNodeRecord();
        excl.nodeId = "n-ex";
        excl.ebene = "stromkreis";
        excl.bezeichnung = "SK-Ex";
        excl.ausgeschlossen = true;
        PlantNodeRecord defNode = new PlantNodeRecord();
        defNode.nodeId = "n-def";
        defNode.ebene = "stromkreis";
        defNode.bezeichnung = "SK-Zurueck";
        defNode.zurueckgestellt = true;
        defNode.datenJson = "{\"_instrumentId\":\"inst-exp\"}";
        agg.nodes.addAll(List.of(ber, excl, defNode));

        ChecklistAnswerRecord npAns = new ChecklistAnswerRecord();
        npAns.punktId = "cl-p1";
        npAns.status = "np";
        agg.checklistAnswers.add(npAns);

        DefectRecord openDef = new DefectRecord();
        openDef.titel = "Offener Mangel";
        DefectRecord fixedDef = new DefectRecord();
        fixedDef.titel = "Behobener Altmangel";
        fixedDef.altmangelStatus = "behoben";
        agg.defects.addAll(List.of(openDef, fixedDef));

        OrderEvaluationReport eval = new OrderEvaluationReport();
        eval.openUnklarItems.add("r-1 @ SK1");
        RuleEvaluationService.RuleEvalItem missingMandatory = new RuleEvaluationService.RuleEvalItem();
        missingMandatory.nodeId = "n-def";
        missingMandatory.nodeLabel = "SK-Zurueck";
        missingMandatory.ruleId = "r-zs";
        missingMandatory.ruleTitle = "Z_S";
        missingMandatory.applicability = TruthValue.WAHR;
        missingMandatory.pflichtmessung = true;
        missingMandatory.measurementPresent = false;
        eval.items.add(missingMandatory);
        eval.intervalRecommendation = new PlantTreeResolver.IntervalRecommendation("unklar_offen", null, null, null,
                List.of(new PlantTreeResolver.OpenUnklarInterval("pv1", "b1")));

        GateResult res = CompletenessGate.check(agg, eval, LocalDate.of(2026, 6, 1), cat);
        assertFalse(res.passed);
        assertTrue(res.blockers.size() >= 10, "Blockers: " + res.blockers);

        // 2. Visual survey triggering EVERY survey blocker
        OrderAggregate surv = new OrderAggregate();
        surv.order = new InspectionOrder();
        surv.order.orderId = "ord-surv";
        surv.order.protokollTyp = ProtocolType.KAUFBERATUNG;
        surv.rulePackage = agg.rulePackage; // draft package
        PlantNodeRecord sNode = new PlantNodeRecord();
        sNode.nodeId = "sn1";
        sNode.ebene = "stromkreis";
        sNode.bezeichnung = "SK1";
        sNode.ausgeschlossen = true;
        sNode.datenJson = "{\"_instrumentId\":\"i1\",\"stromkreis.schleifenimpedanz_ZS\":{\"wert\":0.5}}";
        surv.nodes.add(sNode);
        PaPointRecord sPa = new PaPointRecord();
        sPa.bezeichnung = "HPA";
        sPa.messwertOhm = 0.1;
        surv.paPoints.add(sPa);
        surv.checklistAnswers.add(npAns);
        DefectRecord badDef = new DefectRecord();
        badDef.defectId = "d1";
        surv.defects.add(badDef);

        GateResult survRes = CompletenessGate.check(surv, null, LocalDate.of(2026, 6, 1), cat);
        assertFalse(survRes.passed);
        assertTrue(survRes.blockers.size() >= 7, "Survey blockers: " + survRes.blockers);
    }

    @Test
    void advancedRuleEvaluationWorkflowAndFullPdfAReportRendering() throws Exception {
        String richRulePkg = """
        {
          "formatVersion": "1.2",
          "paket": {
            "id": "rich-synth",
            "rulesVersion": "2026.1",
            "titel": "Erweitertes Synthetisches Paket",
            "beschreibung": "Tabelle, Ersatzverfahren, Bestandsschutz, Plausibilitaet",
            "benoetigtKatalogVersion": "1.0",
            "gueltigAb": "2026-01-01",
            "gueltigBis": null,
            "vorgaengerPaketId": null,
            "autor": "Test",
            "erstelltAm": "2026-01-01",
            "aenderungsnotiz": null
          },
          "quellen": [
            {"id": "src-1", "art": "Eigene_Festlegung", "kennung": "SYN-1", "ausgabe": "2026",
             "aenderungen": [], "titel": "Synthetische Quelle", "bezug": null, "abgerufenAm": null}
          ],
          "begriffe": [
            {"id": "b-1", "bezeichnung": "Testbegriff", "erklaerung": "Synthetisch",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false}}
          ],
          "auswahllisten": [
            {"id": "netzsystem", "bezeichnung": "Netzsystem", "eintraege": [
              {"code": "TN-S", "bezeichnung": "TN-S", "hinweis": null, "aktiv": true,
               "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
            ]},
            {"id": "raumart", "bezeichnung": "Raumart", "eintraege": [
              {"code": "feuchtraum", "bezeichnung": "Feuchtraum", "hinweis": null, "aktiv": true,
               "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
            ]}
          ],
          "parameter": [
            {"id": "p-frist", "bezeichnung": "Standardfrist", "symbol": "T", "wert": 48, "einheit": "Monate",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "p-kurz", "bezeichnung": "Kurzfrist", "symbol": "T_k", "wert": 12, "einheit": "Monate",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "p-fak", "bezeichnung": "Faktor", "symbol": "k", "wert": 0.67, "einheit": "1",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "tabellen": [
            {"id": "t-limits", "bezeichnung": "Synthetische Grenzwerte",
             "schluessel": [{"name": "In", "typ": "zahl", "auswahllisteRef": null, "einheit": "A"}],
             "spalten": [{"name": "ZsMax", "einheit": "Ohm"}],
             "zeilen": [{"schluessel": {"In": 16}, "werte": {"ZsMax": 2.0}}],
             "nachweis": {"quelleId": "src-1", "fundstelle": "Tab. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "formeln": [
            {"id": "f-zs-limit", "bezeichnung": "Grenzwert Z_S", "ergebnisTyp": "zahl", "ergebnisEinheit": "Ohm",
             "berechnung": {"ausdruck": "tabelle(\\"t-limits\\", \\"ZsMax\\", In) * k", "variablen": [
               {"name": "In", "herkunft": "katalog", "ref": "stromkreis.schutzeinrichtung.nennstrom", "einheit": "A"},
               {"name": "k", "herkunft": "parameter", "ref": "p-fak", "einheit": "1"}
             ]},
             "darstellung": "Z_S_max * k",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 2", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "f-zs-check", "bezeichnung": "Z_S <= Grenzwert", "ergebnisTyp": "bedingung", "ergebnisEinheit": null,
             "berechnung": {"ausdruck": "Z_S <= tabelle(\\"t-limits\\", \\"ZsMax\\", In) * k", "variablen": [
               {"name": "Z_S", "herkunft": "katalog", "ref": "stromkreis.schleifenimpedanz_ZS", "einheit": "Ohm"},
               {"name": "In", "herkunft": "katalog", "ref": "stromkreis.schutzeinrichtung.nennstrom", "einheit": "A"},
               {"name": "k", "herkunft": "parameter", "ref": "p-fak", "einheit": "1"}
             ]},
             "darstellung": "Z_S <= Z_S_max * k",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 2", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "f-rcd-ta", "bezeichnung": "RCD t_A", "ergebnisTyp": "bedingung", "ergebnisEinheit": null,
             "berechnung": {"ausdruck": "t_A <= 300", "variablen": [
               {"name": "t_A", "herkunft": "katalog", "ref": "rcd.ausloesezeit_tA", "einheit": "ms"}
             ]},
             "darstellung": "t_A <= 300 ms",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 3", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "pruefregeln": [
            {"id": "r-zs", "bezeichnung": "Z_S-Regel", "ebene": "stromkreis",
             "messgroesse": "stromkreis.schleifenimpedanz_ZS", "ersatzverfahrenFuer": null,
             "anwendbarWenn": null, "formelId": "f-zs-check", "grenzwertFormelId": "f-zs-limit",
             "faktorEnthaeltMessunsicherheit": true, "pflichtmessung": true,
             "beiNichtErfuellt": {"mangelklasseVorschlaege": [{"mangelschemaId": "ms-1", "klasseCode": "K1"}], "meldung": "Z_S hoch"},
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 2", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "r-rcd-bestand", "bezeichnung": "RCD-Bestandsschutz-Regel", "ebene": "rcd",
             "messgroesse": "rcd.ausloesezeit_tA", "ersatzverfahrenFuer": null,
             "anwendbarWenn": {"alle": [{"variable": "wirksam.errichtungsjahr", "operator": ">=", "wert": 2020}]},
             "bestandsschutzHinweis": "Altanlage vor 2020: Nachrüstung empfohlen",
             "formelId": "f-rcd-ta", "pflichtmessung": true,
             "beiNichtErfuellt": {"mangelklasseVorschlaege": [{"mangelschemaId": "ms-1", "klasseCode": "K1"}], "meldung": "t_A hoch"},
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 3", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "plausibilitaet": [
            {"id": "pl-low-zs", "katalogVariable": "stromkreis.schleifenimpedanz_ZS", "einheit": "Ohm",
             "anwendbarWenn": {"alle": [{"variable": "wirksam.netzsystem", "operator": "in", "werte": ["TN-S"]}]},
             "warnenWennKleiner": 0.05, "warnenWennGroesser": 100.0,
             "meldung": "Messwert ungewöhnlich niedrig – Messleitung prüfen",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 4", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "mangelschemata": [
            {"id": "ms-1", "bezeichnung": "Schema", "klassen": [
              {"code": "K1", "bezeichnung": "Erheblich", "rang": 1, "istMangel": true, "konsequenz": "Beheben",
               "erzeugtGefahrenhinweisBlatt": true,
               "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 5", "verified": false, "verifiedBy": null, "verifiedAt": null}}
            ], "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 5", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "rechtsrahmen": [
            {"id": "rr-1", "bezeichnung": "Rechtsrahmen 1", "beschreibung": "Test", "quellenIds": ["src-1"],
             "mangelschemaId": "ms-1", "prueffristRichtwertParameterId": "p-frist",
             "prueffristVorschlaege": [
               {"id": "pv-feucht", "bezeichnung": "Feuchtraum", "fristParameterId": "p-kurz",
                "anwendbarWenn": {"alle": [{"variable": "bereich.raumart", "operator": "in", "werte": ["feuchtraum"]}]},
                "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
             ],
             "pdfHinweisTextbausteinIds": ["tb-1"],
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "checklisten": [
            {"id": "cl-1", "phase": "besichtigen", "ebene": "bereich", "bezeichnung": "Sichtprüfung", "anwendbarWenn": null,
             "gruppen": [
               {"id": "g-1", "titel": "Allgemein", "punkte": [
                 {"id": "p-1", "text": "Gehäuse intakt", "anwendbarWenn": null, "fotoEmpfohlen": false,
                  "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 6", "verified": false, "verifiedBy": null, "verifiedAt": null}}
               ]}
             ]}
          ],
          "textbausteine": [
            {"id": "tb-1", "verwendung": "pdf_rechtsrahmen", "text": "Hinweistext Rechtsrahmen",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "tb-2", "verwendung": "gefahrenhinweis_blatt", "text": "Gefahrenhinweis-Text",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 5", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ]
        }
        """;

        String db = "engsvc_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            new JdbcMigrationService("org.openyabs.pruefung", () -> conn).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> conn);
            LocalArchiveService archive = new LocalArchiveService("org.openyabs.pruefung",
                    tempDir.resolve("eng-arch").toFile(), () -> conn);
            FopPdfAService pdfA = new FopPdfAService();

            BridgeConfig bcfg = new BridgeConfig();
            bcfg.enabled = true;
            bcfg.purgeImmediatelyAfterAccept = true;
            BridgeAdminClient stubBridge = new BridgeAdminClient(bcfg, null) {
                @Override
                public void pushOrder(String orderId, String assignedDeviceId, String snapshotJson) {
                }

                @Override
                public PulledOrderBundle pullAndVerifyOrder(String orderId) {
                    String payload = "{\"knoten\":[],\"paMesspunkte\":[],\"checklistenAntworten\":[],\"maengel\":[],\"unterschriften\":[]}";
                    String manifest = "{\"attachments\":[]}";
                    String sha = JcsCanonicalizer.sha256Hex(manifest.getBytes(StandardCharsets.UTF_8));
                    return new PulledOrderBundle(orderId, "konflikt", "dev-2", payload, manifest, sha, List.of(), List.of());
                }

                @Override
                public void markOrderAccepted(String orderId) {
                }

                @Override
                public boolean purgeOrder(String orderId) {
                    return true;
                }
            };

            InspectionWorkflowService wf = new InspectionWorkflowService(repo, archive, pdfA,
                    VariableCatalog.loadBundled(), stubBridge);
            wf.setProtocolPrefix("PR");
            wf.setRetentionYears(10);

            // Import draft package -> batch-verify -> release
            RulePackageRecord draft = wf.importRulePackage(richRulePkg, "Admin").record();
            assertTrue(draft.unverifiedCount > 0);
            RulePackageRecord verified = wf.batchVerifyAsNewVersion(
                    draft.paketUuid, "2026.2", null, null, null, null, "Admin", LocalDate.of(2026, 1, 5)).record();
            assertEquals(0, verified.unverifiedCount);
            wf.releaseRulePackage(verified.paketUuid, "Admin");

            // Create object (built in 2010 -> triggers Bestandsschutz on r-rcd-bestand) + expired instrument
            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 7;
            obj.bezeichnung = "Werkhalle 2";
            obj.standortStrasse = "Industrieweg 4";
            obj.standortPlz = "20095";
            obj.standortOrt = "Hamburg";
            obj.netzsystem = "TN-S";
            obj.errichtungsjahr = 2010;
            repo.saveObject(obj);

            MeasuringInstrument expInst = new MeasuringInstrument();
            expInst.label = "PROFITEST Alt";
            expInst.manufacturer = "GMC";
            expInst.model = "M";
            expInst.serialNumber = "SN-OLD";
            expInst.calibrationValidUntil = LocalDate.of(2024, 1, 1);
            expInst.uncertaintyPercent = 5.0;
            repo.saveInstrument(expInst);

            // Order with bridge pull (konflikt + purgeImmediatelyAfterAccept)
            InspectionOrder bridgeOrd = wf.createOrder(obj.objektId, verified.paketUuid, "rr-1", CaptureMode.TABLET_BRIDGE, "Admin");
            wf.pullUploadedOrderFromBridge(bridgeOrd.orderId, "Admin");
            assertEquals(OrderStatus.KONFLIKT, repo.findOrder(bridgeOrd.orderId).orElseThrow().status);

            // Local order exercising RCBO dual evaluation, table lookup, plausibility warning, HPA/ZPA, excluded node,
            // embedded PNG photo & signature, absent operator signature, expired calibration justification, hazards sheet!
            InspectionOrder ord = wf.createOrder(obj.objektId, verified.paketUuid, "rr-1", CaptureMode.LOKAL_DIREKT, "Max Prüfer");
            ord.kalibrierungAusnahmeGrund = "Ersatzgerät nach Ausfall, Rückführung geprüft";
            ord.empfohleneFristMonate = 12;
            ord.fristBegruendung = "Feuchtraum";
            ord.gesamtergebnis = "Mit Mängeln";
            ord.gesamtergebnisBestaetigt = true;
            ord.rollenJson = "{\"anlagenbetreiber\":\"Muster GmbH\",\"prueferName\":\"Max Prüfer\",\"prueferQualifikation\":\"EFK\",\"arbeitsverantwortlicherIstPruefer\":false,\"arbeitsverantwortlicherName\":\"Eva Leit\",\"anlagenverantwortungUebertragen\":true,\"anlagenverantwortlicherName\":\"Otto Netz\",\"vefkName\":\"Dr. VEFK\"}";
            ord.pflichtabfrageJson = "{\"sk3602\":false,\"ortsveraenderlich\":false}";
            ord.ausschluesseJson = "[\"Serverraum gesperrt\"]";
            repo.saveOrder(ord);

            String rootObjNodeId = repo.loadAggregate(ord.orderId).nodes.stream()
                    .filter(n -> "objekt".equals(n.ebene)).findFirst().map(n -> n.nodeId).orElse(null);

            PlantNodeRecord ber = new PlantNodeRecord();
            ber.orderId = ord.orderId;
            ber.parentNodeId = rootObjNodeId;
            ber.ebene = "bereich";
            ber.bezeichnung = "Waschhalle";
            ber.datenJson = "{\"bereich.raumart\":[\"feuchtraum\"]}";
            repo.saveNode(ber);

            PlantNodeRecord rcbo = new PlantNodeRecord();
            rcbo.orderId = ord.orderId;
            rcbo.parentNodeId = ber.nodeId;
            rcbo.ebene = "stromkreis";
            rcbo.bezeichnung = "RCBO Waschplatz";
            rcbo.nummer = "F1";
            rcbo.istRcbo = true;
            rcbo.datenJson = "{\"_instrumentId\":\"" + expInst.instrumentId
                    + "\",\"stromkreis.schutzeinrichtung.nennstrom\":16,\"stromkreis.schleifenimpedanz_ZS\":{\"wert\":0.03,\"qualifikator\":\"=\"},\"rcd.ausloesezeit_tA\":{\"wert\":25,\"qualifikator\":\"=\"}}";
            repo.saveNode(rcbo);

            PlantNodeRecord excl = new PlantNodeRecord();
            excl.orderId = ord.orderId;
            excl.parentNodeId = ber.nodeId;
            excl.ebene = "stromkreis";
            excl.bezeichnung = "Server-USV";
            excl.nummer = "F9";
            excl.ausgeschlossen = true;
            excl.ausschlussGrund = "24/7 Betrieb, keine Abschaltung möglich";
            repo.saveNode(excl);

            PaPointRecord pa = new PaPointRecord();
            pa.orderId = ord.orderId;
            pa.nodeId = ber.nodeId;
            pa.art = "HPA";
            pa.bezeichnung = "Heizungsrohr";
            pa.messwertOhm = 0.09;
            pa.qualifikator = "=";
            pa.instrumentId = expInst.instrumentId;
            pa.status = "io";
            repo.savePaPoint(pa);

            ChecklistAnswerRecord ca = new ChecklistAnswerRecord();
            ca.orderId = ord.orderId;
            ca.nodeId = ber.nodeId;
            ca.checklisteId = "cl-1";
            ca.punktId = "p-1";
            ca.status = "io";
            repo.saveChecklistAnswer(ca);

            DefectRecord def = new DefectRecord();
            def.orderId = ord.orderId;
            def.nodeId = rcbo.nodeId;
            def.titel = "Steckdose gebrochen";
            def.beschreibung = "Berührungsschutz beeinträchtigt";
            def.ortText = "Waschhalle Nord";
            def.klasseFinal = "K1";
            def.erzeugtGefahrenhinweis = true;
            repo.saveDefect(def);

            byte[] png = tinyPng();
            var photoArch = archive.store(ArchiveRequest.builder("mangel.png", "image/png", png)
                    .entity("photo", ord.orderId).build());
            AttachmentRecord photoAtt = new AttachmentRecord();
            photoAtt.orderId = ord.orderId;
            photoAtt.defectId = def.defectId;
            photoAtt.kind = "photo";
            photoAtt.mimeType = "image/png";
            photoAtt.sha256 = photoArch.sha256();
            photoAtt.archiveId = photoArch.archiveId();
            repo.saveAttachment(photoAtt);

            var sigArch = archive.store(ArchiveRequest.builder("sig.png", "image/png", png)
                    .entity("signature", ord.orderId).build());
            AttachmentRecord sigAtt = new AttachmentRecord();
            sigAtt.orderId = ord.orderId;
            sigAtt.kind = "signature";
            sigAtt.mimeType = "image/png";
            sigAtt.sha256 = sigArch.sha256();
            sigAtt.archiveId = sigArch.archiveId();
            repo.saveAttachment(sigAtt);

            SignatureRecord sigP = new SignatureRecord();
            sigP.orderId = ord.orderId;
            sigP.rolle = "pruefer";
            sigP.signerName = "Max Prüfer";
            sigP.ort = "Hamburg";
            sigP.signedAt = Instant.now();
            sigP.attachmentId = sigAtt.attachmentId;
            repo.saveSignature(sigP);

            SignatureRecord sigB = new SignatureRecord();
            sigB.orderId = ord.orderId;
            sigB.rolle = "betreiber";
            sigB.abwesendOderVerweigert = true;
            sigB.grund = "Betreiber nicht vor Ort";
            repo.saveSignature(sigB);

            wf.recordInspectorCorrection(ord.orderId, "knoten", rcbo.nodeId, "bezeichnung", "alt", "neu", "Präzisiert", "Max Prüfer");
            assertTrue(wf.batchConfirmGreenCircuits(ord.orderId, "Max Prüfer") >= 1);

            // Evaluate & verify plausibility warning + interval recommendation
            OrderEvaluationReport evalRep = wf.evaluateOrder(ord.orderId);
            assertFalse(evalRep.plausibilityWarnings.isEmpty());
            assertEquals("vorschlag", evalRep.intervalRecommendation.status);
            assertEquals(12.0, evalRep.intervalRecommendation.recommendedMonths);

            // Render draft preview PDF (draft watermark) AND finalize (generates main PDF + hazard sheet PDF)
            PruefReportGenerator reportGen = new PruefReportGenerator(pdfA, archive);
            OrderAggregate draftAgg = repo.loadAggregate(ord.orderId);
            draftAgg.rulePackage = draft; // draft triggers watermark
            File draftPdfFile = tempDir.resolve("draft.pdf").toFile();
            assertTrue(reportGen.generateInspectionReportPdfA3b(draftAgg, evalRep, "{}", "a".repeat(64), draftPdfFile).isCompliant());
            assertTrue(draftPdfFile.length() > 1000);

            var outcome = wf.finalizeOrder(ord.orderId, "Max Prüfer", LocalDate.of(2026, 6, 1));
            assertNotNull(outcome.pdfArchive());
            assertNotNull(outcome.hazardArchive());

            // Correction v2 + Reinspection + Follow-up
            InspectionOrder v2 = wf.createCorrectionVersion(ord.orderId, "Tippfehler", "Max Prüfer");
            assertEquals(2, v2.versionNr);
            File v2PdfFile = tempDir.resolve("v2.pdf").toFile();
            assertTrue(reportGen.generateInspectionReportPdfA3b(
                    repo.loadAggregate(v2.orderId), wf.evaluateOrder(v2.orderId), "{}", "b".repeat(64), v2PdfFile).isCompliant());

            InspectionOrder reinsp = wf.createReinspectionProtocol(ord.orderId, "Max Prüfer");
            assertEquals(ProtocolType.NACHPRUEFUNG, reinsp.protokollTyp);
            File reinspPdfFile = tempDir.resolve("reinsp.pdf").toFile();
            assertTrue(reportGen.generateInspectionReportPdfA3b(
                    repo.loadAggregate(reinsp.orderId), wf.evaluateOrder(reinsp.orderId), "{}", "c".repeat(64), reinspPdfFile).isCompliant());

            InspectionOrder followUp = wf.createFollowUpOrder(ord.orderId, null, CaptureMode.LOKAL_DIREKT, "Max Prüfer");
            assertEquals(ProtocolType.FOLGEPRUEFUNG, followUp.protokollTyp);

            // PdfADocument.Builder + FopPdfAService + PdfAException coverage
            PdfADocument customDoc = PdfADocument.builder("Custom Landscape")
                    .author("Autor")
                    .subject("Betreff")
                    .language("de-DE")
                    .landscape(true)
                    .withCompanyLetterhead("REF-1")
                    .footerLeft("Fußzeile")
                    .watermark("ENTWURF")
                    .heading(1, "H1").heading(2, "H2").heading(3, "H3")
                    .paragraph("Normal")
                    .boldParagraph("Fett")
                    .mutedParagraph("Gedämpft")
                    .callout("Achtung", "#B3261E", "#FCE8E6")
                    .keyValues("KV", "K1", "V1", "K2", "V2")
                    .table("Tab", List.of("A", "B"), List.of(1, 2), List.of(List.of("1", "2")), true)
                    .image("Bild", png, "image/png", 40, 30)
                    .pageBreak()
                    .embedFile("data.json", "application/json", "Data", "Data", "{}".getBytes(StandardCharsets.UTF_8))
                    .build();
            File customPdfFile = tempDir.resolve("custom.pdf").toFile();
            pdfA.renderToPdfA3b(customDoc, customPdfFile);
            assertTrue(pdfA.validatePdfA3b(customPdfFile).isCompliant());
            File corruptPdfFile = tempDir.resolve("corrupt.pdf").toFile();
            Files.writeString(corruptPdfFile.toPath(), "not-a-pdf", StandardCharsets.UTF_8);
            assertThrows(PdfAException.class, () -> pdfA.validatePdfA3b(corruptPdfFile));
            assertThrows(IllegalArgumentException.class,
                    () -> PdfADocument.builder("x").embedFile("  ", "text/plain", "", "", new byte[0]));

            PdfAException ex1 = new PdfAException("msg");
            PdfAException ex2 = new PdfAException("msg2", ex1);
            assertEquals("msg", ex1.getMessage());
            assertEquals(ex1, ex2.getCause());
        }
    }
}
