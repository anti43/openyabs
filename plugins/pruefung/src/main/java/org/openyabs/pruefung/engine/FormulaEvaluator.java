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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.openyabs.pruefung.engine.FormulaAst.BinaryOp;
import org.openyabs.pruefung.engine.FormulaAst.BoolLiteral;
import org.openyabs.pruefung.engine.FormulaAst.FuncCall;
import org.openyabs.pruefung.engine.FormulaAst.InListOp;
import org.openyabs.pruefung.engine.FormulaAst.NumberLiteral;
import org.openyabs.pruefung.engine.FormulaAst.TextLiteral;
import org.openyabs.pruefung.engine.FormulaAst.UnaryOp;
import org.openyabs.pruefung.engine.FormulaAst.VarRef;

/**
 * Authoritative runtime evaluator for rule-package formula ASTs.
 * <p>
 * Supports strict lazy evaluation ({@code wenn}, {@code und}, {@code oder}),
 * {@code tabelle()} lookups with automatic numeric key unit conversion, and
 * safe conclusions for measurement qualifiers ({@code >}, {@code <}, {@code =}).
 */
public final class FormulaEvaluator {

    public enum Qualifier {
        EQ("="),
        GT(">"),
        LT("<");

        public final String symbol;

        Qualifier(String symbol) {
            this.symbol = symbol;
        }

        public static Qualifier parse(String s) {
            if (s == null || s.isEmpty() || "=".equals(s)) {
                return EQ;
            }
            if (">".equals(s)) {
                return GT;
            }
            if ("<".equals(s)) {
                return LT;
            }
            throw new IllegalArgumentException("Unknown measurement qualifier: " + s);
        }
    }

    /**
     * A bound variable value in the formula's declared unit.
     */
    public static final class BoundValue {

        public final Object value; // Double | Boolean | String | null
        public final Qualifier qualifier;
        public final String unit;
        public final boolean knownAbsent;

        private BoundValue(Object value, Qualifier qualifier, String unit, boolean knownAbsent) {
            this.value = value;
            this.qualifier = qualifier == null ? Qualifier.EQ : qualifier;
            this.unit = unit;
            this.knownAbsent = knownAbsent;
        }

        public static BoundValue number(double v, Qualifier q, String unit) {
            return new BoundValue(v, q, unit, false);
        }

        public static BoundValue number(double v, String unit) {
            return new BoundValue(v, Qualifier.EQ, unit, false);
        }

        public static BoundValue text(String s) {
            return new BoundValue(s, Qualifier.EQ, null, false);
        }

        public static BoundValue bool(boolean b) {
            return new BoundValue(b, Qualifier.EQ, null, false);
        }

        public static BoundValue missing(String unit) {
            return new BoundValue(null, Qualifier.EQ, unit, false);
        }

        public static BoundValue absent() {
            return new BoundValue(null, Qualifier.EQ, null, true);
        }

        public boolean isPresent() {
            return !knownAbsent && value != null;
        }

        public boolean isQualified() {
            return qualifier != Qualifier.EQ;
        }
    }

    public static final class EvalResult {

        public enum Status {
            OK,
            NICHT_BEWERTBAR
        }

        public final Status status;
        public final Object value; // Double | Boolean | String | null
        public final String reason;

        private EvalResult(Status status, Object value, String reason) {
            this.status = status;
            this.value = value;
            this.reason = reason;
        }

        public static EvalResult ok(Object value) {
            return new EvalResult(Status.OK, value, null);
        }

        public static EvalResult nichtBewertbar(String reason) {
            return new EvalResult(Status.NICHT_BEWERTBAR, null, reason);
        }

        public boolean isOk() {
            return status == Status.OK;
        }

        public Double asDouble() {
            return value instanceof Number ? ((Number) value).doubleValue() : null;
        }

        public Boolean asBoolean() {
            return value instanceof Boolean ? (Boolean) value : null;
        }
    }

    /**
     * Table lookup provider (usually backed by a parsed rule package).
     */
    public interface TableLookup {

        /**
         * Looks up a numeric cell value, converting numeric key arguments to
         * each key column's declared unit when needed.
         *
         * @return numeric cell value, or {@code null} if no matching row or cell is null
         */
        Double lookup(String tableId, String columnName, List<Object> keyValues, List<String> keyUnits);
    }

    private static final double EPS = 1e-12;

    private final Map<String, BoundValue> env;
    private final TableLookup tables;

    public FormulaEvaluator(Map<String, BoundValue> env, TableLookup tables) {
        this.env = env == null ? Collections.emptyMap() : env;
        this.tables = tables;
    }

    public EvalResult evaluate(FormulaAst ast) {
        return evalNode(ast, true);
    }

    private EvalResult evalNode(FormulaAst node, boolean topLevelAndPosition) {
        if (node instanceof NumberLiteral n) {
            return Double.isFinite(n.value()) ? EvalResult.ok(n.value()) : EvalResult.nichtBewertbar("nicht-endliche Zahl");
        }
        if (node instanceof TextLiteral t) {
            return EvalResult.ok(t.value());
        }
        if (node instanceof BoolLiteral b) {
            return EvalResult.ok(b.value());
        }
        if (node instanceof VarRef v) {
            BoundValue bv = env.get(v.name());
            if (bv == null || !bv.isPresent()) {
                return EvalResult.nichtBewertbar("Wert fehlt für " + v.name());
            }
            if (bv.isQualified()) {
                return EvalResult.nichtBewertbar("Qualifizierter Messwert (" + bv.qualifier.symbol + ") in Ausdruck nicht direkt rechenbar");
            }
            return EvalResult.ok(bv.value);
        }
        if (node instanceof UnaryOp u) {
            if ("nicht".equals(u.op())) {
                EvalResult inner = evalNode(u.operand(), false);
                if (!inner.isOk()) {
                    return inner;
                }
                return EvalResult.ok(!(Boolean) inner.value);
            }
            if ("-".equals(u.op())) {
                EvalResult inner = evalNode(u.operand(), false);
                if (!inner.isOk()) {
                    return inner;
                }
                return EvalResult.ok(-((Number) inner.value).doubleValue());
            }
            return EvalResult.nichtBewertbar("unbekannter unärer Operator " + u.op());
        }
        if (node instanceof BinaryOp b) {
            String op = b.op();
            // Short-circuit logical operators (lazy evaluation)
            if ("und".equals(op)) {
                EvalResult l = evalNode(b.left(), topLevelAndPosition);
                if (l.isOk() && Boolean.FALSE.equals(l.value)) {
                    return EvalResult.ok(Boolean.FALSE);
                }
                EvalResult r = evalNode(b.right(), topLevelAndPosition);
                if (r.isOk() && Boolean.FALSE.equals(r.value)) {
                    return EvalResult.ok(Boolean.FALSE);
                }
                if (!l.isOk()) {
                    return l;
                }
                if (!r.isOk()) {
                    return r;
                }
                return EvalResult.ok(Boolean.TRUE);
            }
            if ("oder".equals(op)) {
                EvalResult l = evalNode(b.left(), false);
                if (l.isOk() && Boolean.TRUE.equals(l.value)) {
                    return EvalResult.ok(Boolean.TRUE);
                }
                EvalResult r = evalNode(b.right(), false);
                if (r.isOk() && Boolean.TRUE.equals(r.value)) {
                    return EvalResult.ok(Boolean.TRUE);
                }
                if (!l.isOk()) {
                    return l;
                }
                if (!r.isOk()) {
                    return r;
                }
                return EvalResult.ok(Boolean.FALSE);
            }

            // Comparison operators: allow safe qualifier conclusion ONLY at top-level or inside top-level 'und'
            if ("<".equals(op) || "<=".equals(op) || ">".equals(op) || ">=".equals(op)) {
                return evalNumericComparison(op, b.left(), b.right(), topLevelAndPosition);
            }
            if ("==".equals(op) || "!=".equals(op)) {
                EvalResult l = evalNode(b.left(), false);
                if (!l.isOk()) {
                    return l;
                }
                EvalResult r = evalNode(b.right(), false);
                if (!r.isOk()) {
                    return r;
                }
                boolean eq;
                if (l.value instanceof Number && r.value instanceof Number) {
                    eq = Math.abs(((Number) l.value).doubleValue() - ((Number) r.value).doubleValue()) <= EPS;
                } else {
                    eq = Objects.equals(l.value, r.value);
                }
                return EvalResult.ok("==".equals(op) ? eq : !eq);
            }

            // Arithmetic operators (never accept qualified variables)
            EvalResult l = evalNode(b.left(), false);
            if (!l.isOk()) {
                return l;
            }
            EvalResult r = evalNode(b.right(), false);
            if (!r.isOk()) {
                return r;
            }
            double lv = ((Number) l.value).doubleValue();
            double rv = ((Number) r.value).doubleValue();
            double res;
            switch (op) {
                case "+":
                    res = lv + rv;
                    break;
                case "-":
                    res = lv - rv;
                    break;
                case "*":
                    res = lv * rv;
                    break;
                case "/":
                    if (rv == 0.0) {
                        return EvalResult.nichtBewertbar("Division durch 0");
                    }
                    res = lv / rv;
                    break;
                case "^":
                    res = Math.pow(lv, rv);
                    break;
                default:
                    return EvalResult.nichtBewertbar("unbekannter Operator " + op);
            }
            return Double.isFinite(res) ? EvalResult.ok(res) : EvalResult.nichtBewertbar("nicht-endliches Rechenergebnis");
        }
        if (node instanceof InListOp inOp) {
            EvalResult target = evalNode(inOp.target(), false);
            if (!target.isOk()) {
                return target;
            }
            for (Object lit : inOp.literals()) {
                if (target.value instanceof Number && lit instanceof Number) {
                    if (Math.abs(((Number) target.value).doubleValue() - ((Number) lit).doubleValue()) <= EPS) {
                        return EvalResult.ok(Boolean.TRUE);
                    }
                } else if (Objects.equals(target.value, lit)) {
                    return EvalResult.ok(Boolean.TRUE);
                }
            }
            return EvalResult.ok(Boolean.FALSE);
        }
        if (node instanceof FuncCall fc) {
            return evalFunc(fc);
        }
        return EvalResult.nichtBewertbar("unbekannter AST-Knoten");
    }

    /**
     * Evaluates {@code left <op> right}. If {@code allowQualifier} is true and
     * exactly one side is a standalone {@link VarRef} whose bound value carries
     * a {@code >} or {@code <} qualifier (while the other side is exact), returns
     * a result ONLY when the comparison holds (or fails) for ALL true values
     * consistent with the qualifier interval; otherwise returns {@code NICHT_BEWERTBAR}.
     */
    private EvalResult evalNumericComparison(String op, FormulaAst left, FormulaAst right, boolean allowQualifier) {
        BoundValue leftQual = (allowQualifier && left instanceof VarRef lv) ? env.get(lv.name()) : null;
        BoundValue rightQual = (allowQualifier && right instanceof VarRef rv) ? env.get(rv.name()) : null;
        boolean lq = leftQual != null && leftQual.isPresent() && leftQual.isQualified();
        boolean rq = rightQual != null && rightQual.isPresent() && rightQual.isQualified();

        if (lq && rq) {
            return EvalResult.nichtBewertbar("Beide Seiten eines Vergleichs sind qualifiziert");
        }
        if (lq) {
            EvalResult rhs = evalNode(right, false);
            if (!rhs.isOk()) {
                return rhs;
            }
            double bound = ((Number) leftQual.value).doubleValue();
            double limit = ((Number) rhs.value).doubleValue();
            return evaluateQualifiedVsExact(leftQual.qualifier, bound, op, limit);
        }
        if (rq) {
            EvalResult lhs = evalNode(left, false);
            if (!lhs.isOk()) {
                return lhs;
            }
            double limit = ((Number) lhs.value).doubleValue();
            double bound = ((Number) rightQual.value).doubleValue();
            String flippedOp = flipComparison(op);
            return evaluateQualifiedVsExact(rightQual.qualifier, bound, flippedOp, limit);
        }

        EvalResult l = evalNode(left, false);
        if (!l.isOk()) {
            return l;
        }
        EvalResult r = evalNode(right, false);
        if (!r.isOk()) {
            return r;
        }
        double lv = ((Number) l.value).doubleValue();
        double rv = ((Number) r.value).doubleValue();
        return EvalResult.ok(compareExact(lv, op, rv));
    }

    /**
     * Safe interval conclusion for {@code x <op> limit} where:
     * - {@code GT}: true value {@code x in (bound, +inf)}
     * - {@code LT}: true value {@code x in (-inf, bound)}
     */
    private static EvalResult evaluateQualifiedVsExact(Qualifier q, double bound, String op, double limit) {
        if (q == Qualifier.GT) {
            // x > bound
            switch (op) {
                case ">":
                case ">=":
                    // If bound >= limit then every x > bound satisfies x > limit and x >= limit
                    return bound >= limit - EPS
                            ? EvalResult.ok(Boolean.TRUE)
                            : EvalResult.nichtBewertbar("Qualifizierter Wert (> " + bound + ") gegenüber Grenze " + limit + " nicht eindeutig");
                case "<":
                case "<=":
                    // If bound >= limit then NO x > bound can satisfy x <= limit or x < limit -> safely FALSE
                    return bound >= limit - EPS
                            ? EvalResult.ok(Boolean.FALSE)
                            : EvalResult.nichtBewertbar("Qualifizierter Wert (> " + bound + ") gegenüber Grenze " + limit + " nicht eindeutig");
                default:
                    return EvalResult.nichtBewertbar("Qualifikator nicht auswertbar");
            }
        }
        if (q == Qualifier.LT) {
            // x < bound
            switch (op) {
                case "<":
                case "<=":
                    // If bound <= limit then every x < bound satisfies x < limit and x <= limit
                    return bound <= limit + EPS
                            ? EvalResult.ok(Boolean.TRUE)
                            : EvalResult.nichtBewertbar("Qualifizierter Wert (< " + bound + ") gegenüber Grenze " + limit + " nicht eindeutig");
                case ">":
                case ">=":
                    // If bound <= limit then NO x < bound can satisfy x >= limit or x > limit -> safely FALSE
                    return bound <= limit + EPS
                            ? EvalResult.ok(Boolean.FALSE)
                            : EvalResult.nichtBewertbar("Qualifizierter Wert (< " + bound + ") gegenüber Grenze " + limit + " nicht eindeutig");
                default:
                    return EvalResult.nichtBewertbar("Qualifikator nicht auswertbar");
            }
        }
        return EvalResult.ok(compareExact(bound, op, limit));
    }

    private static String flipComparison(String op) {
        switch (op) {
            case "<":
                return ">";
            case "<=":
                return ">=";
            case ">":
                return "<";
            case ">=":
                return "<=";
            default:
                return op;
        }
    }

    private static boolean compareExact(double a, String op, double b) {
        switch (op) {
            case "<":
                return a < b - EPS;
            case "<=":
                return a <= b + EPS;
            case ">":
                return a > b + EPS;
            case ">=":
                return a >= b - EPS;
            default:
                throw new IllegalArgumentException("Unexpected comparison op: " + op);
        }
    }

    private EvalResult evalFunc(FuncCall fc) {
        String fn = fc.name();
        List<FormulaAst> args = fc.args();
        if ("vorhanden".equals(fn)) {
            if (args.get(0) instanceof VarRef vr) {
                BoundValue bv = env.get(vr.name());
                return EvalResult.ok(bv != null && bv.isPresent());
            }
            return EvalResult.nichtBewertbar("vorhanden() erfordert Variablennamen");
        }
        if ("wenn".equals(fn)) {
            // Strict lazy evaluation: only evaluate the selected branch!
            EvalResult cond = evalNode(args.get(0), false);
            if (!cond.isOk()) {
                return cond;
            }
            return Boolean.TRUE.equals(cond.value)
                    ? evalNode(args.get(1), false)
                    : evalNode(args.get(2), false);
        }
        if ("abs".equals(fn)) {
            EvalResult a = evalNode(args.get(0), false);
            return a.isOk() ? EvalResult.ok(Math.abs(((Number) a.value).doubleValue())) : a;
        }
        if ("wurzel".equals(fn)) {
            EvalResult a = evalNode(args.get(0), false);
            if (!a.isOk()) {
                return a;
            }
            double v = ((Number) a.value).doubleValue();
            if (v < 0.0) {
                return EvalResult.nichtBewertbar("Wurzel aus negativer Zahl");
            }
            return EvalResult.ok(Math.sqrt(v));
        }
        if ("min".equals(fn) || "max".equals(fn)) {
            double best = "min".equals(fn) ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
            for (FormulaAst arg : args) {
                EvalResult r = evalNode(arg, false);
                if (!r.isOk()) {
                    return r;
                }
                double v = ((Number) r.value).doubleValue();
                best = "min".equals(fn) ? Math.min(best, v) : Math.max(best, v);
            }
            return EvalResult.ok(best);
        }
        if ("tabelle".equals(fn)) {
            if (tables == null) {
                return EvalResult.nichtBewertbar("Keine Tabellenquelle verfügbar");
            }
            EvalResult tid = evalNode(args.get(0), false);
            EvalResult col = evalNode(args.get(1), false);
            if (!tid.isOk() || !col.isOk()) {
                return EvalResult.nichtBewertbar("Tabellen-ID oder Spalte fehlt");
            }
            java.util.List<Object> keys = new java.util.ArrayList<Object>(args.size() - 2);
            java.util.List<String> units = new java.util.ArrayList<String>(args.size() - 2);
            for (int i = 2; i < args.size(); i++) {
                FormulaAst keyAst = args.get(i);
                EvalResult kv = evalNode(keyAst, false);
                if (!kv.isOk()) {
                    return kv;
                }
                keys.add(kv.value);
                String u = null;
                if (keyAst instanceof VarRef vr) {
                    BoundValue bv = env.get(vr.name());
                    if (bv != null) {
                        u = bv.unit;
                    }
                }
                units.add(u);
            }
            Double found = tables.lookup(String.valueOf(tid.value), String.valueOf(col.value), keys, units);
            if (found == null || !Double.isFinite(found)) {
                return EvalResult.nichtBewertbar("Kein Tabellentreffer in '" + tid.value + "'");
            }
            return EvalResult.ok(found);
        }
        return EvalResult.nichtBewertbar("Unbekannte Funktion " + fn);
    }

    /**
     * Helper {@link TableLookup} backed directly by a parsed rule-package
     * {@code tabellen} JSON array or map.
     */
    public static TableLookup fromTablesJson(Map<String, JsonNode> tablesById) {
        return (tableId, columnName, keyValues, keyUnits) -> {
            JsonNode table = tablesById == null ? null : tablesById.get(tableId);
            if (table == null || !table.isObject()) {
                return null;
            }
            JsonNode keyDefs = table.path("schluessel");
            JsonNode rows = table.path("zeilen");
            if (!keyDefs.isArray() || !rows.isArray() || keyDefs.size() != keyValues.size()) {
                return null;
            }
            Object[] normalizedKeys = new Object[keyValues.size()];
            for (int i = 0; i < keyDefs.size(); i++) {
                JsonNode kd = keyDefs.get(i);
                String typ = kd.path("typ").asText("");
                Object raw = keyValues.get(i);
                if ("zahl".equals(typ)) {
                    if (!(raw instanceof Number)) {
                        return null;
                    }
                    double val = ((Number) raw).doubleValue();
                    String keyUnit = kd.path("einheit").isTextual() ? kd.get("einheit").textValue() : null;
                    String argUnit = keyUnits.get(i);
                    if (keyUnit != null && argUnit != null && !keyUnit.equals(argUnit)) {
                        val = UnitSystem.convert(val, argUnit, keyUnit);
                    }
                    normalizedKeys[i] = val;
                } else {
                    normalizedKeys[i] = String.valueOf(raw);
                }
            }
            for (JsonNode row : rows) {
                JsonNode rowKeys = row.path("schluessel");
                boolean match = true;
                for (int i = 0; i < keyDefs.size(); i++) {
                    JsonNode kd = keyDefs.get(i);
                    String kname = kd.path("name").asText();
                    String typ = kd.path("typ").asText("");
                    JsonNode rk = rowKeys.path(kname);
                    if ("zahl".equals(typ)) {
                        if (!rk.isNumber() || Math.abs(rk.doubleValue() - ((Double) normalizedKeys[i])) > EPS) {
                            match = false;
                            break;
                        }
                    } else {
                        if (!rk.isTextual() || !rk.textValue().equals(normalizedKeys[i])) {
                            match = false;
                            break;
                        }
                    }
                }
                if (match) {
                    JsonNode cell = row.path("werte").path(columnName);
                    return cell.isNumber() ? cell.doubleValue() : null;
                }
            }
            return null;
        };
    }
}
