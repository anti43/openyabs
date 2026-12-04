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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Three-valued evaluator ({@code WAHR}, {@code FALSCH}, {@code UNKLAR}) for
 * {@code anwendbarWenn} applicability conditions.
 * <p>
 * Implements the exact semantics from Section 2.2 of the specification:
 * <ul>
 * <li>{@code code_liste} (multi-select): {@code in} is true iff intersection is non-empty;
 * empty {@code []} is a known value (not {@code UNKLAR}); only {@code null} yields {@code UNKLAR}.</li>
 * <li>Structurally absent ancestor nodes ({@code knownAbsent = true}) are treated as known absent:
 * {@code vorhanden -> FALSCH}, {@code fehlt -> WAHR}, {@code in -> FALSCH},
 * {@code nicht_in -> WAHR}, numeric comparisons {@code -> FALSCH}.</li>
 * <li>Conjunction ({@code alle}): {@code FALSCH} dominates {@code UNKLAR};
 * {@code UNKLAR} dominates {@code WAHR}.</li>
 * </ul>
 */
public final class ConditionEvaluator {

    private static final double EPS = 1e-12;

    public enum TruthValue {
        WAHR("wahr"),
        FALSCH("falsch"),
        UNKLAR("unklar");

        public final String wireName;

        TruthValue(String wireName) {
            this.wireName = wireName;
        }
    }

    public static final class ResolvedField {

        public final Object value; // String | Number | Boolean | List<String> | null
        public final String unit;
        public final boolean knownAbsent;
        public final String sourceNodeId;

        private ResolvedField(Object value, String unit, boolean knownAbsent, String sourceNodeId) {
            this.value = value;
            this.unit = unit;
            this.knownAbsent = knownAbsent;
            this.sourceNodeId = sourceNodeId;
        }

        public static ResolvedField present(Object value, String unit, String sourceNodeId) {
            return new ResolvedField(value, unit, false, sourceNodeId);
        }

        public static ResolvedField missing(String unit, String sourceNodeId) {
            return new ResolvedField(null, unit, false, sourceNodeId);
        }

        public static ResolvedField absent() {
            return new ResolvedField(null, null, true, null);
        }
    }

    public interface FieldResolver {

        ResolvedField resolve(String catalogVarId);
    }

    public static final class ConditionResult {

        public final TruthValue truthValue;
        public final List<String> missingVariables;

        public ConditionResult(TruthValue truthValue, List<String> missingVariables) {
            this.truthValue = truthValue;
            this.missingVariables = Collections.unmodifiableList(missingVariables);
        }
    }

    private ConditionEvaluator() {
    }

    public static ConditionResult evaluate(JsonNode bedingung, FieldResolver resolver, VariableCatalog catalog) {
        if (bedingung == null || bedingung.isNull()) {
            return new ConditionResult(TruthValue.WAHR, Collections.emptyList());
        }
        JsonNode alle = bedingung.path("alle");
        if (!alle.isArray() || alle.isEmpty()) {
            return new ConditionResult(TruthValue.WAHR, Collections.emptyList());
        }

        boolean hasUnklar = false;
        List<String> missing = new ArrayList<String>();
        for (JsonNode part : alle) {
            String varId = part.path("variable").asText();
            String op = part.path("operator").asText();
            ResolvedField rf = resolver.resolve(varId);
            if (rf == null) {
                rf = ResolvedField.missing(catalog != null && catalog.get(varId) != null ? catalog.get(varId).einheit : null, null);
            }
            TruthValue tv = evalPart(part, op, rf, catalog != null ? catalog.get(varId) : null);
            if (tv == TruthValue.FALSCH) {
                return new ConditionResult(TruthValue.FALSCH, Collections.emptyList());
            }
            if (tv == TruthValue.UNKLAR) {
                hasUnklar = true;
                missing.add(varId);
            }
        }
        return new ConditionResult(hasUnklar ? TruthValue.UNKLAR : TruthValue.WAHR, missing);
    }

    private static TruthValue evalPart(JsonNode part, String op, ResolvedField rf, VariableCatalog.VariableDef def) {
        if ("vorhanden".equals(op)) {
            if (rf.knownAbsent || rf.value == null) {
                return TruthValue.FALSCH;
            }
            if (rf.value instanceof Collection<?> col) {
                return col.isEmpty() ? TruthValue.FALSCH : TruthValue.WAHR;
            }
            if (rf.value instanceof String s) {
                return s.trim().isEmpty() ? TruthValue.FALSCH : TruthValue.WAHR;
            }
            return TruthValue.WAHR;
        }
        if ("fehlt".equals(op)) {
            TruthValue v = evalPart(part, "vorhanden", rf, def);
            return v == TruthValue.WAHR ? TruthValue.FALSCH : TruthValue.WAHR;
        }

        // Structurally absent node -> known absent (never UNKLAR)
        if (rf.knownAbsent) {
            if ("nicht_in".equals(op)) {
                return TruthValue.WAHR;
            }
            return TruthValue.FALSCH;
        }

        // Existing node with unanswered field (null) -> UNKLAR
        if (rf.value == null) {
            return TruthValue.UNKLAR;
        }

        if ("in".equals(op) || "nicht_in".equals(op)) {
            JsonNode werte = part.path("werte");
            boolean matched;
            if (rf.value instanceof Collection<?> selected) {
                matched = false;
                for (Object item : selected) {
                    if (matchesAny(item, werte)) {
                        matched = true;
                        break;
                    }
                }
            } else {
                matched = matchesAny(rf.value, werte);
            }
            return "in".equals(op)
                    ? (matched ? TruthValue.WAHR : TruthValue.FALSCH)
                    : (matched ? TruthValue.FALSCH : TruthValue.WAHR);
        }

        if ("<".equals(op) || "<=".equals(op) || ">".equals(op) || ">=".equals(op)) {
            if (!(rf.value instanceof Number) || !part.path("wert").isNumber()) {
                return TruthValue.UNKLAR;
            }
            double actual = ((Number) rf.value).doubleValue();
            double target = part.get("wert").doubleValue();
            String fieldUnit = rf.unit != null ? rf.unit : (def != null ? def.einheit : null);
            String condUnit = part.path("einheit").isTextual() ? part.get("einheit").textValue() : fieldUnit;
            if (fieldUnit != null && condUnit != null && !fieldUnit.equals(condUnit)) {
                actual = UnitSystem.convert(actual, fieldUnit, condUnit);
            }
            boolean ok;
            switch (op) {
                case "<":
                    ok = actual < target - EPS;
                    break;
                case "<=":
                    ok = actual <= target + EPS;
                    break;
                case ">":
                    ok = actual > target + EPS;
                    break;
                case ">=":
                    ok = actual >= target - EPS;
                    break;
                default:
                    ok = false;
            }
            return ok ? TruthValue.WAHR : TruthValue.FALSCH;
        }

        throw new IllegalArgumentException("Unbekannter Bedingungsoperator: " + op);
    }

    private static boolean matchesAny(Object value, JsonNode werteArray) {
        if (!werteArray.isArray()) {
            return false;
        }
        for (JsonNode w : werteArray) {
            if (value instanceof Number n && w.isNumber()) {
                if (Math.abs(n.doubleValue() - w.doubleValue()) <= EPS) {
                    return true;
                }
            } else if (w.isTextual() && Objects.equals(String.valueOf(value), w.textValue())) {
                return true;
            }
        }
        return false;
    }
}
