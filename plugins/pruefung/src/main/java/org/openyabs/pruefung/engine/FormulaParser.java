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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.openyabs.pruefung.engine.FormulaAst.BinaryOp;
import org.openyabs.pruefung.engine.FormulaAst.BoolLiteral;
import org.openyabs.pruefung.engine.FormulaAst.FuncCall;
import org.openyabs.pruefung.engine.FormulaAst.InListOp;
import org.openyabs.pruefung.engine.FormulaAst.NumberLiteral;
import org.openyabs.pruefung.engine.FormulaAst.TextLiteral;
import org.openyabs.pruefung.engine.FormulaAst.UnaryOp;
import org.openyabs.pruefung.engine.FormulaAst.ValueType;
import org.openyabs.pruefung.engine.FormulaAst.VarRef;

/**
 * Recursive-descent parser with static type checking for rule package formula
 * expressions, mirroring {@code Parser} in {@code pruefe_regelpaket_v1.2.py}.
 */
public final class FormulaParser {

    public static final class FormulaSyntaxException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public FormulaSyntaxException(String message) {
            super(message);
        }
    }

    public static final class Token {

        public final String kind; // zahl | text | op | name
        public final String text;

        Token(String kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    public static final class CallInfo {

        public final String functionName;
        public final List<Token> argTokens; // kind="ausdruck" if multi-token expression

        CallInfo(String functionName, List<Token> argTokens) {
            this.functionName = functionName;
            this.argTokens = Collections.unmodifiableList(argTokens);
        }
    }

    public static final class ParseResult {

        public final FormulaAst ast;
        public final ValueType resultType;
        public final Set<String> referencedNames;
        public final List<CallInfo> calls;

        ParseResult(FormulaAst ast, ValueType resultType, Set<String> referencedNames, List<CallInfo> calls) {
            this.ast = ast;
            this.resultType = resultType;
            this.referencedNames = Collections.unmodifiableSet(referencedNames);
            this.calls = Collections.unmodifiableList(calls);
        }
    }

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\\s*(?:(?<zahl>\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)"
            + "|(?<text>\"[^\"]*\")"
            + "|(?<op><=|>=|==|!=|[-+*/^()<>,\\[\\]])"
            + "|(?<name>[A-Za-z_][A-Za-z0-9_]*))");

    private static final Set<String> KEYWORDS = Set.of("und", "oder", "nicht", "in", "wahr", "falsch");

    private static final Map<String, int[]> FUNCTIONS = Map.of(
            "min", new int[]{2, Integer.MAX_VALUE},
            "max", new int[]{2, Integer.MAX_VALUE},
            "abs", new int[]{1, 1},
            "wurzel", new int[]{1, 1},
            "wenn", new int[]{3, 3},
            "vorhanden", new int[]{1, 1},
            "tabelle", new int[]{3, Integer.MAX_VALUE});

    private final List<Token> tokens;
    private final Map<String, ValueType> types;
    private int pos;
    private final Set<String> names = new LinkedHashSet<String>();
    private final List<CallInfo> calls = new ArrayList<CallInfo>();

    private FormulaParser(List<Token> tokens, Map<String, ValueType> types) {
        this.tokens = tokens;
        this.types = types == null ? Collections.emptyMap() : types;
    }

    public static ParseResult parse(String expression, Map<String, ValueType> varTypes) {
        List<Token> toks = tokenize(expression);
        FormulaParser p = new FormulaParser(toks, varTypes);
        TypedAst root = p.parseOder();
        if (p.pos != p.tokens.size()) {
            throw new FormulaSyntaxException("überzähliges Element: '" + p.peekText() + "'");
        }
        return new ParseResult(root.ast, root.type, p.names, p.calls);
    }

    public static List<Token> tokenize(String s) {
        if (s == null) {
            throw new FormulaSyntaxException("Ausdruck ist leer");
        }
        String trimmed = s.stripTrailing();
        List<Token> out = new ArrayList<Token>();
        int idx = 0;
        while (idx < trimmed.length()) {
            Matcher m = TOKEN_PATTERN.matcher(trimmed);
            m.region(idx, trimmed.length());
            if (!m.lookingAt() || m.end() == idx) {
                String snippet = trimmed.substring(idx, Math.min(trimmed.length(), idx + 10));
                throw new FormulaSyntaxException("unerwartetes Zeichen an Position " + idx + ": '" + snippet + "'");
            }
            if (m.group("zahl") != null) {
                out.add(new Token("zahl", m.group("zahl")));
            } else if (m.group("text") != null) {
                out.add(new Token("text", m.group("text")));
            } else if (m.group("op") != null) {
                out.add(new Token("op", m.group("op")));
            } else if (m.group("name") != null) {
                out.add(new Token("name", m.group("name")));
            }
            idx = m.end();
        }
        return out;
    }

    private record TypedAst(FormulaAst ast, ValueType type) {
    }

    private Token peek() {
        return pos < tokens.size() ? tokens.get(pos) : null;
    }

    private String peekText() {
        Token t = peek();
        return t == null ? null : t.text;
    }

    private Token take(String expected) {
        Token t = peek();
        if (t == null || (expected != null && !expected.equals(t.text))) {
            throw new FormulaSyntaxException("erwartet '" + expected + "', gefunden '" + (t == null ? "EOF" : t.text) + "'");
        }
        pos++;
        return t;
    }

    private static void expectType(ValueType actual, Set<ValueType> allowed, String context) {
        if (actual != ValueType.UNBEKANNT && !allowed.contains(actual)) {
            throw new FormulaSyntaxException(context + " erwartet " + allowed + ", gefunden " + actual);
        }
    }

    private TypedAst parseOder() {
        TypedAst left = parseUnd();
        while ("oder".equals(peekText())) {
            expectType(left.type, Set.of(ValueType.BOOL), "'oder'");
            take("oder");
            TypedAst right = parseUnd();
            expectType(right.type, Set.of(ValueType.BOOL), "'oder'");
            left = new TypedAst(new BinaryOp("oder", left.ast, right.ast), ValueType.BOOL);
        }
        return left;
    }

    private TypedAst parseUnd() {
        TypedAst left = parseNicht();
        while ("und".equals(peekText())) {
            expectType(left.type, Set.of(ValueType.BOOL), "'und'");
            take("und");
            TypedAst right = parseNicht();
            expectType(right.type, Set.of(ValueType.BOOL), "'und'");
            left = new TypedAst(new BinaryOp("und", left.ast, right.ast), ValueType.BOOL);
        }
        return left;
    }

    private TypedAst parseNicht() {
        if ("nicht".equals(peekText())) {
            take("nicht");
            TypedAst operand = parseNicht();
            expectType(operand.type, Set.of(ValueType.BOOL), "'nicht'");
            return new TypedAst(new UnaryOp("nicht", operand.ast), ValueType.BOOL);
        }
        return parseVergleich();
    }

    private TypedAst parseVergleich() {
        TypedAst left = parseSumme();
        String w = peekText();
        if ("<".equals(w) || "<=".equals(w) || ">".equals(w) || ">=".equals(w)) {
            take(w);
            TypedAst right = parseSumme();
            expectType(left.type, Set.of(ValueType.ZAHL), "'" + w + "'");
            expectType(right.type, Set.of(ValueType.ZAHL), "'" + w + "'");
            return new TypedAst(new BinaryOp(w, left.ast, right.ast), ValueType.BOOL);
        }
        if ("==".equals(w) || "!=".equals(w)) {
            take(w);
            TypedAst right = parseSumme();
            if (left.type != ValueType.UNBEKANNT && right.type != ValueType.UNBEKANNT && left.type != right.type) {
                throw new FormulaSyntaxException("'" + w + "' vergleicht " + left.type + " mit " + right.type);
            }
            return new TypedAst(new BinaryOp(w, left.ast, right.ast), ValueType.BOOL);
        }
        if ("in".equals(w)) {
            expectType(left.type, Set.of(ValueType.ZAHL, ValueType.TEXT), "'in'");
            take("in");
            take("[");
            List<Object> literals = new ArrayList<Object>();
            literals.add(parseLiteral());
            while (",".equals(peekText())) {
                take(",");
                literals.add(parseLiteral());
            }
            take("]");
            return new TypedAst(new InListOp(left.ast, Collections.unmodifiableList(literals)), ValueType.BOOL);
        }
        return left;
    }

    private Object parseLiteral() {
        Token t = take(null);
        if ("op".equals(t.kind) && "-".equals(t.text)) {
            Token n = take(null);
            if (!"zahl".equals(n.kind)) {
                throw new FormulaSyntaxException("nach '-' in Listen nur Zahl erlaubt, gefunden '" + n.text + "'");
            }
            return -Double.parseDouble(n.text);
        }
        if ("zahl".equals(t.kind)) {
            return Double.parseDouble(t.text);
        }
        if ("text".equals(t.kind)) {
            return t.text.substring(1, t.text.length() - 1);
        }
        throw new FormulaSyntaxException("in Listen nur Zahlen/Texte erlaubt, gefunden '" + t.text + "'");
    }

    private TypedAst parseSumme() {
        TypedAst left = parseProdukt();
        while ("+".equals(peekText()) || "-".equals(peekText())) {
            String op = take(null).text;
            expectType(left.type, Set.of(ValueType.ZAHL), "'" + op + "'");
            TypedAst right = parseProdukt();
            expectType(right.type, Set.of(ValueType.ZAHL), "'" + op + "'");
            left = new TypedAst(new BinaryOp(op, left.ast, right.ast), ValueType.ZAHL);
        }
        return left;
    }

    private TypedAst parseProdukt() {
        TypedAst left = parsePotenz();
        while ("*".equals(peekText()) || "/".equals(peekText())) {
            String op = take(null).text;
            expectType(left.type, Set.of(ValueType.ZAHL), "'" + op + "'");
            TypedAst right = parsePotenz();
            expectType(right.type, Set.of(ValueType.ZAHL), "'" + op + "'");
            left = new TypedAst(new BinaryOp(op, left.ast, right.ast), ValueType.ZAHL);
        }
        return left;
    }

    private TypedAst parsePotenz() {
        TypedAst base = parseUnaer();
        if ("^".equals(peekText())) {
            take("^");
            expectType(base.type, Set.of(ValueType.ZAHL), "'^'");
            TypedAst exp = parsePotenz(); // right-associative
            expectType(exp.type, Set.of(ValueType.ZAHL), "'^'");
            return new TypedAst(new BinaryOp("^", base.ast, exp.ast), ValueType.ZAHL);
        }
        return base;
    }

    private TypedAst parseUnaer() {
        if ("-".equals(peekText())) {
            take("-");
            TypedAst inner = parseUnaer();
            expectType(inner.type, Set.of(ValueType.ZAHL), "unäres '-'");
            return new TypedAst(new UnaryOp("-", inner.ast), ValueType.ZAHL);
        }
        return parsePrimaer();
    }

    private TypedAst parsePrimaer() {
        Token t = take(null);
        if ("zahl".equals(t.kind)) {
            return new TypedAst(new NumberLiteral(Double.parseDouble(t.text)), ValueType.ZAHL);
        }
        if ("text".equals(t.kind)) {
            return new TypedAst(new TextLiteral(t.text.substring(1, t.text.length() - 1)), ValueType.TEXT);
        }
        if ("wahr".equals(t.text)) {
            return new TypedAst(new BoolLiteral(true), ValueType.BOOL);
        }
        if ("falsch".equals(t.text)) {
            return new TypedAst(new BoolLiteral(false), ValueType.BOOL);
        }
        if ("(".equals(t.text)) {
            TypedAst inner = parseOder();
            take(")");
            return inner;
        }
        if ("name".equals(t.kind) && !KEYWORDS.contains(t.text)) {
            if ("(".equals(peekText())) {
                String fn = t.text;
                int[] arity = FUNCTIONS.get(fn);
                if (arity == null) {
                    throw new FormulaSyntaxException("unbekannte Funktion " + fn + "()");
                }
                take("(");
                List<FormulaAst> argAsts = new ArrayList<FormulaAst>();
                List<Token> argSummary = new ArrayList<Token>();
                List<ValueType> argTypes = new ArrayList<ValueType>();
                if (!")".equals(peekText())) {
                    parseArg(argAsts, argSummary, argTypes);
                    while (",".equals(peekText())) {
                        take(",");
                        parseArg(argAsts, argSummary, argTypes);
                    }
                }
                take(")");
                if (argAsts.size() < arity[0] || argAsts.size() > arity[1]) {
                    throw new FormulaSyntaxException(fn + "() mit falscher Argumentanzahl (" + argAsts.size() + ")");
                }
                calls.add(new CallInfo(fn, argSummary));

                if ("vorhanden".equals(fn)) {
                    if (!"name".equals(argSummary.get(0).kind)) {
                        throw new FormulaSyntaxException("vorhanden() erwartet genau einen Variablennamen");
                    }
                    return new TypedAst(new FuncCall(fn, argAsts), ValueType.BOOL);
                }
                if ("wenn".equals(fn)) {
                    expectType(argTypes.get(0), Set.of(ValueType.BOOL), "wenn() Bedingung");
                    ValueType a = argTypes.get(1);
                    ValueType b = argTypes.get(2);
                    ValueType res;
                    if (a == ValueType.UNBEKANNT) {
                        res = b;
                    } else if (b == ValueType.UNBEKANNT || a == b) {
                        res = a;
                    } else {
                        throw new FormulaSyntaxException("wenn() liefert je nach Zweig " + a + " oder " + b);
                    }
                    return new TypedAst(new FuncCall(fn, argAsts), res);
                }
                if ("tabelle".equals(fn)) {
                    for (int i = 2; i < argTypes.size(); i++) {
                        expectType(argTypes.get(i), Set.of(ValueType.ZAHL, ValueType.TEXT), "tabelle() Schlüssel");
                    }
                    return new TypedAst(new FuncCall(fn, argAsts), ValueType.ZAHL);
                }
                for (ValueType at : argTypes) {
                    expectType(at, Set.of(ValueType.ZAHL), fn + "()");
                }
                return new TypedAst(new FuncCall(fn, argAsts), ValueType.ZAHL);
            }
            names.add(t.text);
            return new TypedAst(new VarRef(t.text), types.getOrDefault(t.text, ValueType.UNBEKANNT));
        }
        throw new FormulaSyntaxException("unerwartet: '" + t.text + "'");
    }

    private void parseArg(List<FormulaAst> argAsts, List<Token> argSummary, List<ValueType> argTypes) {
        Token first = peek();
        int start = pos;
        TypedAst parsed = parseOder();
        argAsts.add(parsed.ast);
        argTypes.add(parsed.type);
        if (pos == start + 1 && first != null) {
            argSummary.add(first);
        } else {
            argSummary.add(new Token("ausdruck", null));
        }
    }
}
