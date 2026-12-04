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
package org.openyabs.pruefung.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.openyabs.pruefung.engine.ConditionEvaluator;
import org.openyabs.pruefung.engine.ConditionEvaluator.ConditionResult;
import org.openyabs.pruefung.engine.ConditionEvaluator.FieldResolver;
import org.openyabs.pruefung.engine.ConditionEvaluator.ResolvedField;
import org.openyabs.pruefung.engine.ConditionEvaluator.TruthValue;
import org.openyabs.pruefung.engine.FormulaAst.ValueType;
import org.openyabs.pruefung.engine.FormulaEvaluator;
import org.openyabs.pruefung.engine.FormulaEvaluator.BoundValue;
import org.openyabs.pruefung.engine.FormulaEvaluator.EvalResult;
import org.openyabs.pruefung.engine.FormulaEvaluator.Qualifier;
import org.openyabs.pruefung.engine.FormulaParser;
import org.openyabs.pruefung.engine.PlantTreeResolver;
import org.openyabs.pruefung.engine.PlantTreeResolver.IntervalProposalInput;
import org.openyabs.pruefung.engine.PlantTreeResolver.IntervalRecommendation;
import org.openyabs.pruefung.engine.PlantTreeResolver.TreeNode;
import org.openyabs.pruefung.engine.UnitSystem;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;

/**
 * Authoritative rule-evaluation engine in the openYabs Prüf-Plugin.
 * <p>
 * Evaluates all applicable {@code pruefregeln} (including dual
 * {@code stromkreis}+{@code rcd} evaluation for RCBOs), auto-excludes Out-of-Scope
 * subtrees (IT systems, Ex areas, medical Group 2), computes 3-phase Worst-Case
 * values, runs plausibility checks, and evaluates existential
 * {@code prueffristVorschlaege}.
 */
public final class RuleEvaluationService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    public static final String OUT_OF_SCOPE_REASON = "außerhalb des Prüfumfangs dieser Software";

    public enum EvalOutcome {
        ERFUELLT,
        NICHT_ERFUELLT,
        NICHT_BEWERTBAR,
        NICHT_ANWENDBAR
    }

    public static final class RuleEvalItem {

        public String nodeId;
        public String nodeLabel;
        public String ebene;
        public String ruleId;
        public String ruleTitle;
        public String messgroesse;
        public String ersatzverfahrenFuer;
        public boolean pflichtmessung;
        public TruthValue applicability;
        public List<String> missingConditionVariables = new ArrayList<String>();
        public EvalOutcome outcome;
        public String formulaDisplay;
        public String fundstelle;
        public String suggestedDefectClass;
        public String message;
        public List<String> calculationTrace = new ArrayList<String>();
        public boolean measurementPresent;
        public boolean hasNpJustification;
    }

    public static final class PlausibilityWarning {

        public String nodeId;
        public String ruleId;
        public String variableId;
        public double value;
        public String unit;
        public String message;
    }

    public static final class OrderEvaluationReport {

        public List<RuleEvalItem> items = new ArrayList<RuleEvalItem>();
        public List<PlausibilityWarning> plausibilityWarnings = new ArrayList<PlausibilityWarning>();
        public Set<String> autoExcludedNodeIds = new HashSet<String>();
        public IntervalRecommendation intervalRecommendation;
        public List<String> openUnklarItems = new ArrayList<String>();
        public Map<String, TreeNode> treeById = new LinkedHashMap<String, TreeNode>();
    }

    private final VariableCatalog catalog;

    public RuleEvaluationService(VariableCatalog catalog) {
        this.catalog = catalog == null ? VariableCatalog.loadBundled() : catalog;
    }

    public OrderEvaluationReport evaluate(OrderAggregate agg) {
        OrderEvaluationReport report = new OrderEvaluationReport();
        if (agg == null || agg.rulePackage == null || agg.rulePackage.canonicalJson == null) {
            return report;
        }
        JsonNode pkg;
        try {
            pkg = MAPPER.readTree(agg.rulePackage.canonicalJson);
        } catch (Exception e) {
            throw new IllegalStateException("Regelpaket JSON nicht lesbar: " + e.getMessage(), e);
        }

        // Index rule package sections
        Map<String, JsonNode> params = indexById(pkg.path("parameter"));
        Map<String, JsonNode> tables = indexById(pkg.path("tabellen"));
        Map<String, JsonNode> formulas = indexById(pkg.path("formeln"));
        Map<String, JsonNode> quellen = indexById(pkg.path("quellen"));
        Map<String, JsonNode> rechtsrahmenById = indexById(pkg.path("rechtsrahmen"));
        JsonNode activeRr = rechtsrahmenById.get(agg.order.rechtsrahmenId);
        String activeSchemaId = activeRr != null ? activeRr.path("mangelschemaId").asText("") : "";
        FormulaEvaluator.TableLookup tableLookup = FormulaEvaluator.fromTablesJson(tables);

        // Build plant tree with 3-phase Worst-Case derivation and automatic Out-of-Scope propagation
        Map<String, PlantNodeRecord> recordById = new LinkedHashMap<String, PlantNodeRecord>();
        for (PlantNodeRecord n : agg.nodes) {
            recordById.put(n.nodeId, n);
        }
        List<TreeNode> roots = buildTree(agg.nodes, report.treeById);
        for (TreeNode r : roots) {
            propagateOutOfScopeExclusions(r, recordById, false, report.autoExcludedNodeIds);
        }

        // Evaluate all pruefregeln on every non-excluded node
        for (PlantNodeRecord rec : agg.nodes) {
            if (rec.ausgeschlossen || report.autoExcludedNodeIds.contains(rec.nodeId)) {
                continue;
            }
            TreeNode node = report.treeById.get(rec.nodeId);
            if (node == null) {
                continue;
            }
            FieldResolver resolver = PlantTreeResolver.resolverFor(node, catalog);
            List<String> nodeLevels = node.effectiveLevels(); // RCBO -> [stromkreis, rcd]

            // Parse optional per-rule n.p. justifications from daten_json
            JsonNode datenNode = parseJsonQuietly(rec.datenJson);
            JsonNode npMap = datenNode != null ? datenNode.path("_npBegruendungen") : null;

            for (JsonNode rule : pkg.path("pruefregeln")) {
                String ruleEbene = rule.path("ebene").asText("");
                if (!nodeLevels.contains(ruleEbene)) {
                    continue;
                }
                RuleEvalItem item = new RuleEvalItem();
                item.nodeId = rec.nodeId;
                item.nodeLabel = (rec.nummer != null && !rec.nummer.isEmpty() ? rec.nummer + " " : "") + rec.bezeichnung;
                item.ebene = ruleEbene;
                item.ruleId = rule.path("id").asText();
                item.ruleTitle = rule.path("bezeichnung").asText();
                item.messgroesse = rule.path("messgroesse").isTextual() ? rule.get("messgroesse").textValue() : null;
                item.ersatzverfahrenFuer = rule.path("ersatzverfahrenFuer").isTextual() ? rule.get("ersatzverfahrenFuer").textValue() : null;
                item.pflichtmessung = rule.path("pflichtmessung").asBoolean(false);
                item.hasNpJustification = npMap != null && npMap.path(item.ruleId).isTextual()
                        && !npMap.get(item.ruleId).textValue().trim().isEmpty();

                ConditionResult cond = ConditionEvaluator.evaluate(rule.path("anwendbarWenn"), resolver, catalog);
                item.applicability = cond.truthValue;
                item.missingConditionVariables.addAll(cond.missingVariables);
                if (cond.truthValue == TruthValue.FALSCH) {
                    item.outcome = EvalOutcome.NICHT_ANWENDBAR;
                    report.items.add(item);
                    continue;
                }
                if (cond.truthValue == TruthValue.UNKLAR) {
                    report.openUnklarItems.add(item.nodeLabel + " / " + item.ruleTitle + ": fehlend " + cond.missingVariables);
                }

                if (item.messgroesse != null) {
                    ResolvedField mg = PlantTreeResolver.resolve(node, item.messgroesse, catalog);
                    item.measurementPresent = !mg.knownAbsent && mg.value != null;
                } else {
                    item.measurementPresent = true;
                }

                String formelId = rule.path("formelId").asText();
                JsonNode formel = formulas.get(formelId);
                if (formel != null) {
                    item.formulaDisplay = formel.path("darstellung").asText();
                    item.fundstelle = formatSourceRef(formel.path("nachweis"), quellen);
                    EvalResult evalRes = evaluateFormulaById(formelId, node, formulas, params, quellen,
                            tableLookup, item.calculationTrace, new HashSet<String>());
                    if (!evalRes.isOk()) {
                        item.outcome = EvalOutcome.NICHT_BEWERTBAR;
                        item.message = evalRes.reason;
                    } else if (Boolean.TRUE.equals(evalRes.value)) {
                        item.outcome = EvalOutcome.ERFUELLT;
                    } else {
                        item.outcome = EvalOutcome.NICHT_ERFUELLT;
                        item.message = rule.path("beiNichtErfuellt").path("meldung").asText();
                        for (JsonNode mv : rule.path("beiNichtErfuellt").path("mangelklasseVorschlaege")) {
                            if (activeSchemaId.equals(mv.path("mangelschemaId").asText())) {
                                item.suggestedDefectClass = mv.path("klasseCode").asText();
                                break;
                            }
                        }
                    }
                } else {
                    item.outcome = EvalOutcome.NICHT_BEWERTBAR;
                    item.message = "Formel fehlt: " + formelId;
                }
                report.items.add(item);
            }

            // Plausibility checks for this node
            for (JsonNode pl : pkg.path("plausibilitaet")) {
                String varId = pl.path("katalogVariable").asText();
                VariableCatalog.VariableDef def = catalog.get(varId);
                if (def == null || (def.ebene != null && !nodeLevels.contains(def.ebene))) {
                    continue;
                }
                ConditionResult cond = ConditionEvaluator.evaluate(pl.path("anwendbarWenn"), resolver, catalog);
                if (cond.truthValue != TruthValue.WAHR) {
                    continue;
                }
                ResolvedField rf = PlantTreeResolver.resolve(node, varId, catalog);
                if (rf.knownAbsent || !(rf.value instanceof Number)) {
                    continue;
                }
                double val = ((Number) rf.value).doubleValue();
                String targetUnit = pl.path("einheit").asText(def.einheit);
                if (def.einheit != null && targetUnit != null && !def.einheit.equals(targetUnit)) {
                    val = UnitSystem.convert(val, def.einheit, targetUnit);
                }
                boolean warnLow = pl.path("warnenWennKleiner").isNumber() && val < pl.get("warnenWennKleiner").doubleValue();
                boolean warnHigh = pl.path("warnenWennGroesser").isNumber() && val > pl.get("warnenWennGroesser").doubleValue();
                if (warnLow || warnHigh) {
                    PlausibilityWarning pw = new PlausibilityWarning();
                    pw.nodeId = rec.nodeId;
                    pw.ruleId = pl.path("id").asText();
                    pw.variableId = varId;
                    pw.value = val;
                    pw.unit = targetUnit;
                    pw.message = pl.path("meldung").asText();
                    report.plausibilityWarnings.add(pw);
                }
            }
        }

        // Existential evaluation of prueffristVorschlaege across all non-excluded bereich/verteiler nodes
        if (activeRr != null) {
            Double standardMonths = null;
            if (activeRr.path("prueffristRichtwertParameterId").isTextual()) {
                JsonNode p = params.get(activeRr.get("prueffristRichtwertParameterId").textValue());
                if (p != null && p.path("wert").isNumber()) {
                    standardMonths = UnitSystem.convert(p.get("wert").doubleValue(), p.path("einheit").asText("Monate"), "Monate");
                }
            }
            List<IntervalProposalInput> propInputs = new ArrayList<IntervalProposalInput>();
            for (JsonNode pv : activeRr.path("prueffristVorschlaege")) {
                JsonNode fp = params.get(pv.path("fristParameterId").asText());
                if (fp != null && fp.path("wert").isNumber()) {
                    double m = UnitSystem.convert(fp.get("wert").doubleValue(), fp.path("einheit").asText("Monate"), "Monate");
                    propInputs.add(new IntervalProposalInput(pv.path("id").asText(), m, pv.path("anwendbarWenn")));
                }
            }
            Map<String, FieldResolver> areaResolvers = new LinkedHashMap<String, FieldResolver>();
            for (PlantNodeRecord rec : agg.nodes) {
                if (rec.ausgeschlossen || report.autoExcludedNodeIds.contains(rec.nodeId)) {
                    continue;
                }
                if ("bereich".equals(rec.ebene) || "verteiler".equals(rec.ebene)) {
                    TreeNode tn = report.treeById.get(rec.nodeId);
                    if (tn != null) {
                        areaResolvers.put(rec.nodeId, PlantTreeResolver.resolverFor(tn, catalog));
                    }
                }
            }
            report.intervalRecommendation = PlantTreeResolver.evaluateIntervalProposals(
                    standardMonths, propInputs, areaResolvers, catalog);
        }

        return report;
    }

    private EvalResult evaluateFormulaById(String formelId, TreeNode node, Map<String, JsonNode> formulas,
            Map<String, JsonNode> params, Map<String, JsonNode> quellen,
            FormulaEvaluator.TableLookup tableLookup, List<String> trace, Set<String> stack) {
        if (!stack.add(formelId)) {
            return EvalResult.nichtBewertbar("Zyklus in Formel " + formelId);
        }
        try {
            JsonNode formel = formulas.get(formelId);
            if (formel == null) {
                return EvalResult.nichtBewertbar("Unbekannte Formel " + formelId);
            }
            JsonNode ber = formel.path("berechnung");
            Map<String, ValueType> varTypes = new HashMap<String, ValueType>();
            Map<String, BoundValue> env = new HashMap<String, BoundValue>();

            for (JsonNode var : ber.path("variablen")) {
                String name = var.path("name").asText();
                String herkunft = var.path("herkunft").asText();
                String ref = var.path("ref").asText();
                String targetUnit = var.path("einheit").isTextual() ? var.get("einheit").textValue() : null;

                if ("parameter".equals(herkunft)) {
                    varTypes.put(name, ValueType.ZAHL);
                    JsonNode p = params.get(ref);
                    if (p == null || !p.path("wert").isNumber()) {
                        env.put(name, BoundValue.missing(targetUnit));
                    } else {
                        String pUnit = p.path("einheit").asText(targetUnit);
                        double v = UnitSystem.convert(p.get("wert").doubleValue(), pUnit, targetUnit);
                        env.put(name, BoundValue.number(v, targetUnit));
                        trace.add(name + " = " + v + (targetUnit != null ? " " + targetUnit : "")
                                + " (Parameter " + ref + ", " + formatSourceRef(p.path("nachweis"), quellen) + ")");
                    }
                } else if ("formel".equals(herkunft)) {
                    varTypes.put(name, ValueType.ZAHL);
                    EvalResult sub = evaluateFormulaById(ref, node, formulas, params, quellen, tableLookup, trace, stack);
                    if (!sub.isOk() || !(sub.value instanceof Number)) {
                        env.put(name, BoundValue.missing(targetUnit));
                    } else {
                        JsonNode subF = formulas.get(ref);
                        String subUnit = subF != null && subF.path("ergebnisEinheit").isTextual()
                                ? subF.get("ergebnisEinheit").textValue() : targetUnit;
                        double v = UnitSystem.convert(((Number) sub.value).doubleValue(), subUnit, targetUnit);
                        env.put(name, BoundValue.number(v, targetUnit));
                        trace.add(name + " = " + v + (targetUnit != null ? " " + targetUnit : "") + " (Formel " + ref + ")");
                    }
                } else {
                    VariableCatalog.VariableDef def = catalog.get(ref);
                    ValueType vt = ValueType.UNBEKANNT;
                    if (def != null) {
                        if ("zahl".equals(def.datentyp)) {
                            vt = ValueType.ZAHL;
                        } else if ("bool".equals(def.datentyp)) {
                            vt = ValueType.BOOL;
                        } else {
                            vt = ValueType.TEXT;
                        }
                    }
                    varTypes.put(name, vt);
                    ResolvedField rf = PlantTreeResolver.resolve(node, ref, catalog);
                    if (rf.knownAbsent) {
                        env.put(name, BoundValue.absent());
                    } else if (rf.value == null) {
                        env.put(name, BoundValue.missing(targetUnit));
                    } else if (rf.value instanceof Number n) {
                        String srcUnit = def != null ? def.einheit : targetUnit;
                        double v = (srcUnit != null && targetUnit != null && !srcUnit.equals(targetUnit))
                                ? UnitSystem.convert(n.doubleValue(), srcUnit, targetUnit)
                                : n.doubleValue();
                        Qualifier q = PlantTreeResolver.resolveQualifier(node, ref, catalog);
                        env.put(name, BoundValue.number(v, q, targetUnit));
                        trace.add(name + " = " + (q == Qualifier.EQ ? "" : q.symbol + " ") + v
                                + (targetUnit != null ? " " + targetUnit : "")
                                + " (aus " + ref + " @ Knoten " + rf.sourceNodeId + ")");
                    } else if (rf.value instanceof Boolean b) {
                        env.put(name, BoundValue.bool(b));
                        trace.add(name + " = " + b + " (aus " + ref + ")");
                    } else {
                        env.put(name, BoundValue.text(String.valueOf(rf.value)));
                        trace.add(name + " = " + rf.value + " (aus " + ref + " @ Knoten " + rf.sourceNodeId + ")");
                    }
                }
            }

            FormulaParser.ParseResult parsed = FormulaParser.parse(ber.path("ausdruck").asText(), varTypes);
            return new FormulaEvaluator(env, tableLookup).evaluate(parsed.ast);
        } finally {
            stack.remove(formelId);
        }
    }

    /**
     * Builds the {@link TreeNode} forest, computing automatic 3-phase Worst-Case
     * values ({@code max} for {@code Z_S} &amp; {@code R_LO}, {@code min} for
     * {@code R_iso} &amp; {@code I_K}).
     */
    public static List<TreeNode> buildTree(List<PlantNodeRecord> records, Map<String, TreeNode> byIdOut) {
        Map<String, List<PlantNodeRecord>> childrenByParent = new LinkedHashMap<String, List<PlantNodeRecord>>();
        List<PlantNodeRecord> roots = new ArrayList<PlantNodeRecord>();
        for (PlantNodeRecord r : records) {
            if (r.parentNodeId == null || r.parentNodeId.isEmpty()) {
                roots.add(r);
            } else {
                childrenByParent.computeIfAbsent(r.parentNodeId, k -> new ArrayList<PlantNodeRecord>()).add(r);
            }
        }
        List<TreeNode> out = new ArrayList<TreeNode>();
        for (PlantNodeRecord r : roots) {
            out.add(buildNodeRec(r, childrenByParent, byIdOut));
        }
        return out;
    }

    private static TreeNode buildNodeRec(PlantNodeRecord rec, Map<String, List<PlantNodeRecord>> byParent,
            Map<String, TreeNode> byIdOut) {
        Map<String, Object> fields = new LinkedHashMap<String, Object>();
        Map<String, Qualifier> quals = new LinkedHashMap<String, Qualifier>();
        JsonNode data = parseJsonQuietly(rec.datenJson);
        if (data != null && data.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = data.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String k = e.getKey();
                if (k.startsWith("_")) {
                    continue;
                }
                JsonNode v = e.getValue();
                if (v.isObject() && v.has("wert")) {
                    JsonNode w = v.get("wert");
                    fields.put(k, w.isNumber() ? w.doubleValue() : null);
                    quals.put(k, Qualifier.parse(v.path("qualifikator").asText("=")));
                } else if (v.isNull()) {
                    fields.put(k, null);
                } else if (v.isArray()) {
                    List<String> list = new ArrayList<String>();
                    for (JsonNode el : v) {
                        list.add(el.asText());
                    }
                    fields.put(k, list);
                } else if (v.isNumber()) {
                    fields.put(k, v.doubleValue());
                } else if (v.isBoolean()) {
                    fields.put(k, v.booleanValue());
                } else {
                    fields.put(k, v.asText());
                }
            }
        }
        // Automatic 3-phase Worst-Case aggregation when L1/L2/L3 values are present
        deriveWorstCase(fields, "stromkreis.schleifenimpedanz_ZS", true,
                "stromkreis.schleifenimpedanz_ZS_L1", "stromkreis.schleifenimpedanz_ZS_L2", "stromkreis.schleifenimpedanz_ZS_L3");
        deriveWorstCase(fields, "stromkreis.isolationswiderstand_Riso", false,
                "stromkreis.isolationswiderstand_Riso_L1", "stromkreis.isolationswiderstand_Riso_L2", "stromkreis.isolationswiderstand_Riso_L3");
        deriveWorstCase(fields, "stromkreis.kurzschlussstrom_IK", false,
                "stromkreis.kurzschlussstrom_IK_L1", "stromkreis.kurzschlussstrom_IK_L2", "stromkreis.kurzschlussstrom_IK_L3");
        deriveWorstCase(fields, "rcd.ausloesezeit_tA", true,
                "rcd.ausloesezeit_tA_0", "rcd.ausloesezeit_tA_180");

        List<TreeNode> kids = new ArrayList<TreeNode>();
        for (PlantNodeRecord ch : byParent.getOrDefault(rec.nodeId, Collections.emptyList())) {
            kids.add(buildNodeRec(ch, byParent, byIdOut));
        }
        TreeNode tn = new TreeNode(rec.nodeId, rec.ebene, rec.istRcbo, fields, quals, kids);
        if (byIdOut != null) {
            byIdOut.put(rec.nodeId, tn);
        }
        return tn;
    }

    private static void deriveWorstCase(Map<String, Object> fields, String targetKey, boolean takeMax, String... sourceKeys) {
        Double best = null;
        for (String sk : sourceKeys) {
            Object v = fields.get(sk);
            if (v instanceof Number n) {
                double d = n.doubleValue();
                if (best == null || (takeMax ? d > best : d < best)) {
                    best = d;
                }
            }
        }
        if (best != null) {
            fields.put(targetKey, best);
        }
    }

    private static void propagateOutOfScopeExclusions(TreeNode node, Map<String, PlantNodeRecord> recordById,
            boolean ancestorExcluded, Set<String> autoExcludedOut) {
        boolean excludedHere = ancestorExcluded;
        Object ns = node.fields.get(node.ebene + ".netzsystem");
        if ("IT".equals(ns)) {
            excludedHere = true;
        }
        if ("gruppe_2_ausgeschlossen".equals(node.fields.get("bereich.medizinische_raumgruppe"))) {
            excludedHere = true;
        }
        if (Boolean.TRUE.equals(node.fields.get("bereich.ist_ex_bereich"))) {
            excludedHere = true;
        }
        PlantNodeRecord rec = recordById.get(node.id);
        if (excludedHere) {
            autoExcludedOut.add(node.id);
            if (rec != null && !rec.ausgeschlossen) {
                rec.ausgeschlossen = true;
                if (rec.ausschlussGrund == null || rec.ausschlussGrund.isEmpty()) {
                    rec.ausschlussGrund = OUT_OF_SCOPE_REASON;
                }
            }
        }
        for (TreeNode ch : node.children) {
            propagateOutOfScopeExclusions(ch, recordById, excludedHere, autoExcludedOut);
        }
    }

    private static String formatSourceRef(JsonNode nachweis, Map<String, JsonNode> quellen) {
        if (nachweis == null || !nachweis.isObject()) {
            return "";
        }
        String qid = nachweis.path("quelleId").asText("");
        JsonNode q = quellen.get(qid);
        String qLabel = q != null ? q.path("kennung").asText(qid) + " (" + q.path("ausgabe").asText("") + ")" : qid;
        return qLabel + ", " + nachweis.path("fundstelle").asText("");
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

    private static JsonNode parseJsonQuietly(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception ignored) {
            return null;
        }
    }
}
