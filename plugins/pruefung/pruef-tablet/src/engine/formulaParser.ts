/**
 * Safe restricted formula parser & static type checker for Rule Package Format 1.2.
 * No eval(), no arbitrary function calls — exact grammar & type parity with
 * FormulaParser.java and pruefe_regelpaket_v1.2.py.
 */
import type { FormulaVariable, RuleTable } from '../model/types';
import { sameDimension } from './units';

export type ValueType = 'zahl' | 'text' | 'bool';

export type Expr =
  | { kind: 'number'; value: number }
  | { kind: 'string'; value: string }
  | { kind: 'bool'; value: boolean }
  | { kind: 'var'; name: string }
  | { kind: 'unary'; op: '-' | 'nicht'; operand: Expr }
  | {
      kind: 'binary';
      op: '+' | '-' | '*' | '/' | '^' | '==' | '!=' | '<' | '<=' | '>' | '>=' | 'und' | 'oder';
      left: Expr;
      right: Expr;
    }
  | { kind: 'in'; left: Expr; items: Expr[] }
  | { kind: 'call'; name: string; args: Expr[] };

interface Token {
  type:
    | 'NUMBER'
    | 'STRING'
    | 'IDENT'
    | 'OP'
    | 'LPAREN'
    | 'RPAREN'
    | 'LBRACKET'
    | 'RBRACKET'
    | 'COMMA'
    | 'EOF';
  value: string;
  pos: number;
}

const ALLOWED_FUNCS = new Set([
  'min',
  'max',
  'abs',
  'wurzel',
  'runden',
  'wenn',
  'vorhanden',
  'tabelle',
]);

export class FormulaSyntaxError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'FormulaSyntaxError';
  }
}

export class FormulaTypeError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'FormulaTypeError';
  }
}

function tokenize(src: string): Token[] {
  const tokens: Token[] = [];
  let i = 0;
  const n = src.length;
  while (i < n) {
    const ch = src[i];
    if (/\s/.test(ch)) {
      i++;
      continue;
    }
    if (ch >= '0' && ch <= '9') {
      const start = i;
      while (i < n && src[i] >= '0' && src[i] <= '9') i++;
      if (i < n && src[i] === '.') {
        i++;
        if (i >= n || src[i] < '0' || src[i] > '9') {
          throw new FormulaSyntaxError(`Ungültige Zahl bei Position ${start}`);
        }
        while (i < n && src[i] >= '0' && src[i] <= '9') i++;
      }
      if (i < n && (src[i] === 'e' || src[i] === 'E')) {
        i++;
        if (i < n && (src[i] === '+' || src[i] === '-')) i++;
        if (i >= n || src[i] < '0' || src[i] > '9') {
          throw new FormulaSyntaxError(`Ungültiger Exponent bei Position ${start}`);
        }
        while (i < n && src[i] >= '0' && src[i] <= '9') i++;
      }
      tokens.push({ type: 'NUMBER', value: src.slice(start, i), pos: start });
      continue;
    }
    if (ch === '"') {
      const start = i++;
      let s = '';
      while (i < n && src[i] !== '"') {
        if (src[i] === '\\') {
          i++;
          if (i >= n) throw new FormulaSyntaxError('Unvollständige Escape-Sequenz in String');
          const esc = src[i++];
          if (esc === '"' || esc === '\\') s += esc;
          else if (esc === 'n') s += '\n';
          else if (esc === 't') s += '\t';
          else throw new FormulaSyntaxError(`Ungültige Escape-Sequenz \\${esc}`);
        } else {
          s += src[i++];
        }
      }
      if (i >= n) throw new FormulaSyntaxError('Nicht geschlossener String');
      i++;
      tokens.push({ type: 'STRING', value: s, pos: start });
      continue;
    }
    if (/[A-Za-z_]/.test(ch)) {
      const start = i++;
      while (i < n && /[A-Za-z0-9_]/.test(src[i])) i++;
      tokens.push({ type: 'IDENT', value: src.slice(start, i), pos: start });
      continue;
    }
    const two = src.slice(i, i + 2);
    if (two === '==' || two === '!=' || two === '<=' || two === '>=') {
      tokens.push({ type: 'OP', value: two, pos: i });
      i += 2;
      continue;
    }
    if ('+-*/^<>'.includes(ch)) {
      tokens.push({ type: 'OP', value: ch, pos: i });
      i++;
      continue;
    }
    if (ch === '(') { tokens.push({ type: 'LPAREN', value: ch, pos: i++ }); continue; }
    if (ch === ')') { tokens.push({ type: 'RPAREN', value: ch, pos: i++ }); continue; }
    if (ch === '[') { tokens.push({ type: 'LBRACKET', value: ch, pos: i++ }); continue; }
    if (ch === ']') { tokens.push({ type: 'RBRACKET', value: ch, pos: i++ }); continue; }
    if (ch === ',') { tokens.push({ type: 'COMMA', value: ch, pos: i++ }); continue; }
    throw new FormulaSyntaxError(`Unerwartetes Zeichen '${ch}' bei Position ${i}`);
  }
  tokens.push({ type: 'EOF', value: '', pos: n });
  return tokens;
}

export function parseFormula(src: string): Expr {
  const tokens = tokenize(src);
  let pos = 0;

  const peek = () => tokens[pos];
  const next = () => tokens[pos++];

  function expect(type: Token['type'], val?: string): Token {
    const t = peek();
    if (t.type !== type || (val !== undefined && t.value !== val)) {
      throw new FormulaSyntaxError(`Erwartet ${val ?? type}, gefunden '${t.value}' bei Position ${t.pos}`);
    }
    return next();
  }

  function parseOr(): Expr {
    let left = parseAnd();
    while (peek().type === 'IDENT' && peek().value === 'oder') {
      next();
      left = { kind: 'binary', op: 'oder', left, right: parseAnd() };
    }
    return left;
  }

  function parseAnd(): Expr {
    let left = parseNot();
    while (peek().type === 'IDENT' && peek().value === 'und') {
      next();
      left = { kind: 'binary', op: 'und', left, right: parseNot() };
    }
    return left;
  }

  function parseNot(): Expr {
    if (peek().type === 'IDENT' && peek().value === 'nicht') {
      next();
      return { kind: 'unary', op: 'nicht', operand: parseNot() };
    }
    return parseComparison();
  }

  function parseComparison(): Expr {
    const left = parseAdd();
    const t = peek();
    if (t.type === 'IDENT' && t.value === 'in') {
      next();
      expect('LBRACKET');
      const items: Expr[] = [];
      if (peek().type !== 'RBRACKET') {
        while (true) {
          items.push(parseListLiteralItem());
          if (peek().type === 'COMMA') {
            next();
            continue;
          }
          break;
        }
      }
      expect('RBRACKET');
      if (items.length === 0) {
        throw new FormulaSyntaxError('Liste nach "in" darf nicht leer sein');
      }
      return { kind: 'in', left, items };
    }
    if (
      t.type === 'OP' &&
      (t.value === '==' || t.value === '!=' || t.value === '<' || t.value === '<=' || t.value === '>' || t.value === '>=')
    ) {
      next();
      const right = parseAdd();
      return { kind: 'binary', op: t.value as '==' | '!=' | '<' | '<=' | '>' | '>=', left, right };
    }
    return left;
  }

  function parseListLiteralItem(): Expr {
    if (peek().type === 'OP' && peek().value === '-') {
      next();
      const num = expect('NUMBER');
      return { kind: 'number', value: -Number(num.value) };
    }
    if (peek().type === 'NUMBER') {
      return { kind: 'number', value: Number(next().value) };
    }
    if (peek().type === 'STRING') {
      return { kind: 'string', value: next().value };
    }
    throw new FormulaSyntaxError(`Nur Zahl- oder String-Literale in [...]-Liste zulässig bei Position ${peek().pos}`);
  }

  function parseAdd(): Expr {
    let left = parseMul();
    while (peek().type === 'OP' && (peek().value === '+' || peek().value === '-')) {
      const op = next().value as '+' | '-';
      left = { kind: 'binary', op, left, right: parseMul() };
    }
    return left;
  }

  function parseMul(): Expr {
    let left = parseUnary();
    while (peek().type === 'OP' && (peek().value === '*' || peek().value === '/')) {
      const op = next().value as '*' | '/';
      left = { kind: 'binary', op, left, right: parseUnary() };
    }
    return left;
  }

  function parseUnary(): Expr {
    if (peek().type === 'OP' && peek().value === '-') {
      next();
      return { kind: 'unary', op: '-', operand: parseUnary() };
    }
    return parsePow();
  }

  function parsePow(): Expr {
    const base = parsePrimary();
    if (peek().type === 'OP' && peek().value === '^') {
      next();
      // Right-associative: 2 ^ 3 ^ 2 = 2 ^ (3 ^ 2)
      return { kind: 'binary', op: '^', left: base, right: parseUnary() };
    }
    return base;
  }

  function parsePrimary(): Expr {
    const t = peek();
    if (t.type === 'NUMBER') {
      next();
      return { kind: 'number', value: Number(t.value) };
    }
    if (t.type === 'STRING') {
      next();
      return { kind: 'string', value: t.value };
    }
    if (t.type === 'LPAREN') {
      next();
      const inner = parseOr();
      expect('RPAREN');
      return inner;
    }
    if (t.type === 'IDENT') {
      next();
      if (t.value === 'wahr') return { kind: 'bool', value: true };
      if (t.value === 'falsch') return { kind: 'bool', value: false };
      if (peek().type === 'LPAREN') {
        next();
        const args: Expr[] = [];
        if (peek().type !== 'RPAREN') {
          while (true) {
            args.push(parseOr());
            if (peek().type === 'COMMA') {
              next();
              continue;
            }
            break;
          }
        }
        expect('RPAREN');
        return { kind: 'call', name: t.value, args };
      }
      return { kind: 'var', name: t.value };
    }
    throw new FormulaSyntaxError(`Unerwartetes Token '${t.value}' bei Position ${t.pos}`);
  }

  const expr = parseOr();
  if (peek().type !== 'EOF') {
    throw new FormulaSyntaxError(`Unerwartetes Token '${peek().value}' nach Formelende`);
  }
  return expr;
}

export function typeCheckFormula(
  expr: Expr,
  expectedResult: 'zahl' | 'bedingung',
  variables: FormulaVariable[],
  tables?: Record<string, RuleTable>,
): ValueType {
  const varMap = new Map<string, FormulaVariable>();
  for (const v of variables) {
    varMap.set(v.name, v);
  }

  function infer(node: Expr): ValueType {
    switch (node.kind) {
      case 'number': return 'zahl';
      case 'string': return 'text';
      case 'bool': return 'bool';
      case 'var': {
        const def = varMap.get(node.name);
        if (!def) {
          throw new FormulaTypeError(`Undeklarierte Formelvariable: ${node.name}`);
        }
        return def.typ;
      }
      case 'unary': {
        const t = infer(node.operand);
        if (node.op === '-') {
          if (t !== 'zahl') throw new FormulaTypeError(`Unäres '-' erfordert zahl, erhalten ${t}`);
          return 'zahl';
        }
        if (t !== 'bool') throw new FormulaTypeError(`'nicht' erfordert bool, erhalten ${t}`);
        return 'bool';
      }
      case 'binary': {
        const lt = infer(node.left);
        const rt = infer(node.right);
        if (node.op === '+' || node.op === '-' || node.op === '*' || node.op === '/' || node.op === '^') {
          if (lt !== 'zahl' || rt !== 'zahl') {
            throw new FormulaTypeError(`Operator '${node.op}' erfordert (zahl, zahl), erhalten (${lt}, ${rt})`);
          }
          return 'zahl';
        }
        if (node.op === 'und' || node.op === 'oder') {
          if (lt !== 'bool' || rt !== 'bool') {
            throw new FormulaTypeError(`Operator '${node.op}' erfordert (bool, bool), erhalten (${lt}, ${rt})`);
          }
          return 'bool';
        }
        if (node.op === '<' || node.op === '<=' || node.op === '>' || node.op === '>=') {
          if (lt !== 'zahl' || rt !== 'zahl') {
            throw new FormulaTypeError(`Vergleich '${node.op}' erfordert (zahl, zahl), erhalten (${lt}, ${rt})`);
          }
          return 'bool';
        }
        // == or !=
        if (lt !== rt) {
          throw new FormulaTypeError(`Vergleich '${node.op}' erfordert identische Typen, erhalten (${lt}, ${rt})`);
        }
        return 'bool';
      }
      case 'in': {
        const lt = infer(node.left);
        if (lt !== 'zahl' && lt !== 'text') {
          throw new FormulaTypeError(`Operator 'in' erfordert zahl oder text links, erhalten ${lt}`);
        }
        for (const item of node.items) {
          const it = infer(item);
          if (it !== lt) {
            throw new FormulaTypeError(`Elementtyp '${it}' in 'in [...]' passt nicht zu '${lt}'`);
          }
        }
        return 'bool';
      }
      case 'call': {
        if (!ALLOWED_FUNCS.has(node.name)) {
          throw new FormulaTypeError(`Unbekannte oder nicht zulässige Funktion: ${node.name}`);
        }
        switch (node.name) {
          case 'abs':
          case 'wurzel': {
            if (node.args.length !== 1) throw new FormulaTypeError(`${node.name}() erwartet genau 1 Argument`);
            if (infer(node.args[0]) !== 'zahl') throw new FormulaTypeError(`${node.name}() erwartet zahl`);
            return 'zahl';
          }
          case 'runden': {
            if (node.args.length !== 1 && node.args.length !== 2) {
              throw new FormulaTypeError('runden() erwartet 1 oder 2 Argumente');
            }
            for (const a of node.args) {
              if (infer(a) !== 'zahl') throw new FormulaTypeError('runden() erwartet zahl');
            }
            return 'zahl';
          }
          case 'min':
          case 'max': {
            if (node.args.length < 2) throw new FormulaTypeError(`${node.name}() erwartet mindestens 2 Argumente`);
            for (const a of node.args) {
              if (infer(a) !== 'zahl') throw new FormulaTypeError(`${node.name}() erwartet zahl`);
            }
            return 'zahl';
          }
          case 'vorhanden': {
            if (node.args.length !== 1 || node.args[0].kind !== 'var') {
              throw new FormulaTypeError('vorhanden() erwartet genau einen Variablennamen');
            }
            infer(node.args[0]);
            return 'bool';
          }
          case 'wenn': {
            if (node.args.length !== 3) throw new FormulaTypeError('wenn() erwartet 3 Argumente');
            if (infer(node.args[0]) !== 'bool') {
              throw new FormulaTypeError('Erstes Argument von wenn() muss bool sein');
            }
            const tThen = infer(node.args[1]);
            const tElse = infer(node.args[2]);
            if (tThen !== tElse) {
              throw new FormulaTypeError(`Zweige von wenn() haben unterschiedliche Typen: ${tThen} vs ${tElse}`);
            }
            return tThen;
          }
          case 'tabelle': {
            if (node.args.length < 3) {
              throw new FormulaTypeError('tabelle() erwartet (tabellenId, spalte, schluessel...)');
            }
            if (node.args[0].kind !== 'string' || node.args[1].kind !== 'string') {
              throw new FormulaTypeError('Erste zwei Argumente von tabelle() müssen String-Literale sein');
            }
            const tabId = node.args[0].value;
            const colName = node.args[1].value;
            const keyArgs = node.args.slice(2);
            const keyTypes = keyArgs.map((a) => infer(a));
            if (tables && tables[tabId]) {
              const tab = tables[tabId];
              if (!tab.spalten.some((s) => s.name === colName)) {
                throw new FormulaTypeError(`Spalte '${colName}' in Tabelle '${tabId}' nicht vorhanden`);
              }
              if (tab.schluessel.length !== keyArgs.length) {
                throw new FormulaTypeError(`Tabelle '${tabId}' erwartet ${tab.schluessel.length} Schlüssel`);
              }
              for (let i = 0; i < tab.schluessel.length; i++) {
                const kDef = tab.schluessel[i];
                const expectedKt: ValueType = kDef.typ === 'zahl' ? 'zahl' : 'text';
                if (keyTypes[i] !== expectedKt) {
                  throw new FormulaTypeError(`Schlüssel ${i} von Tabelle '${tabId}' erwartet ${expectedKt}`);
                }
                const argNode = keyArgs[i];
                if (kDef.typ === 'zahl' && argNode.kind === 'var') {
                  const vDef = varMap.get(argNode.name);
                  if (vDef?.einheit && kDef.einheit && !sameDimension(vDef.einheit, kDef.einheit)) {
                    throw new FormulaTypeError(
                      `Inkompatible Einheit für Tabellenschlüssel '${kDef.name}': ${vDef.einheit} vs ${kDef.einheit}`,
                    );
                  }
                }
              }
            }
            return 'zahl';
          }
          default:
            throw new FormulaTypeError(`Unbekannte Funktion: ${node.name}`);
        }
      }
    }
  }

  const inferred = infer(expr);
  const expectedType: ValueType = expectedResult === 'zahl' ? 'zahl' : 'bool';
  if (inferred !== expectedType) {
    throw new FormulaTypeError(`Formel liefert '${inferred}', erwartet '${expectedType}' (${expectedResult})`);
  }
  return inferred;
}
