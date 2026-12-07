/**
 * Lazy formula evaluator with strict safe-inference qualifier semantics (< / > / =)
 * and physical unit-converting tabelle() lookups.
 * Exact parity with FormulaEvaluator.java and shared_test_vectors.json.
 */
import type { FormulaVariable, Qualifier, RuleTable } from '../model/types';
import { type Expr, parseFormula, typeCheckFormula } from './formulaParser';
import { convertUnit } from './units';

export interface BoundValue {
  value: number | string | boolean | null;
  qualifier: Qualifier;
  unit?: string | null;
}

export interface FormulaEvalResult {
  status: 'ok' | 'nicht_bewertbar';
  numberValue?: number;
  boolValue?: boolean;
  reason?: string;
}

class NichtBewertbar extends Error {
  constructor(reason: string) {
    super(reason);
    this.name = 'NichtBewertbar';
  }
}

interface QualifiedComparison {
  op: '<' | '<=' | '>' | '>=';
  lhsNum: number;
  lhsQual: Qualifier;
  rhsNum: number;
  rhsQual: Qualifier;
}

/**
 * Evaluates a comparison between a possibly qualified measurement value and a crisp boundary.
 * Only draws mathematically certain conclusions for all true values consistent with the qualifier:
 * - `> a` means true value v ∈ (a, +∞)
 * - `< a` means true value v ∈ (-∞, a)
 * - `=` means true value v = a
 */
function evalQualifiedComparison(c: QualifiedComparison): boolean | 'uncertain' {
  // If both sides are qualified (neither '='), never guess.
  if (c.lhsQual !== '=' && c.rhsQual !== '=') {
    return 'uncertain';
  }
  // Normalize so qualified side is on the left
  if (c.rhsQual !== '=') {
    const flippedOp: '<' | '<=' | '>' | '>=' =
      c.op === '<' ? '>' : c.op === '<=' ? '>=' : c.op === '>' ? '<' : '<=';
    return evalQualifiedComparison({
      op: flippedOp,
      lhsNum: c.rhsNum,
      lhsQual: c.rhsQual,
      rhsNum: c.lhsNum,
      rhsQual: '=',
    });
  }

  const a = c.lhsNum;
  const b = c.rhsNum;
  const q = c.lhsQual;
  const eps = 1e-12;

  if (q === '>') {
    // True value v > a (strictly greater than a)
    switch (c.op) {
      case '>': return a >= b - eps ? true : 'uncertain';
      case '>=': return a >= b - eps ? true : 'uncertain';
      case '<': return a >= b - eps ? false : 'uncertain';
      case '<=': return a >= b - eps ? false : 'uncertain';
    }
  }
  if (q === '<') {
    // True value v < a (strictly less than a)
    switch (c.op) {
      case '<': return a <= b + eps ? true : 'uncertain';
      case '<=': return a <= b + eps ? true : 'uncertain';
      case '>': return a <= b + eps ? false : 'uncertain';
      case '>=': return a <= b + eps ? false : 'uncertain';
    }
  }
  return 'uncertain';
}

export function evaluateFormula(
  ausdruck: string,
  ergebnisTyp: 'zahl' | 'bedingung',
  variables: FormulaVariable[],
  bindings: Record<string, BoundValue>,
  tables?: Record<string, RuleTable>,
): FormulaEvalResult {
  const ast = parseFormula(ausdruck);
  typeCheckFormula(ast, ergebnisTyp, variables, tables);

  const varMap = new Map<string, FormulaVariable>();
  for (const v of variables) varMap.set(v.name, v);

  function getBinding(name: string): BoundValue | undefined {
    return bindings[name];
  }

  function evalStrict(node: Expr): number | string | boolean {
    switch (node.kind) {
      case 'number': return node.value;
      case 'string': return node.value;
      case 'bool': return node.value;
      case 'var': {
        const b = getBinding(node.name);
        if (!b || b.value === null || b.value === undefined) {
          throw new NichtBewertbar(`Fehlender Wert für Variable '${node.name}'`);
        }
        if (b.qualifier !== '=') {
          throw new NichtBewertbar(
            `Qualifizierter Messwert (${b.qualifier} ${String(b.value)}) für '${node.name}' in Rechenausdruck nicht eindeutig auswertbar`,
          );
        }
        return b.value;
      }
      case 'unary': {
        if (node.op === '-') {
          const v = evalStrict(node.operand) as number;
          return -v;
        }
        const v = evalStrict(node.operand) as boolean;
        return !v;
      }
      case 'binary': {
        // Short-circuit lazy boolean operators
        if (node.op === 'und') {
          const l = evalStrict(node.left) as boolean;
          if (!l) return false;
          return evalStrict(node.right) as boolean;
        }
        if (node.op === 'oder') {
          const l = evalStrict(node.left) as boolean;
          if (l) return true;
          return evalStrict(node.right) as boolean;
        }
        const l = evalStrict(node.left);
        const r = evalStrict(node.right);
        switch (node.op) {
          case '+': return (l as number) + (r as number);
          case '-': return (l as number) - (r as number);
          case '*': return (l as number) * (r as number);
          case '/': {
            const denom = r as number;
            if (Math.abs(denom) <= 1e-15) throw new NichtBewertbar('Division durch 0');
            const res = (l as number) / denom;
            if (!Number.isFinite(res)) throw new NichtBewertbar('Nicht-endliches Rechenergebnis');
            return res;
          }
          case '^': {
            const res = Math.pow(l as number, r as number);
            if (!Number.isFinite(res)) throw new NichtBewertbar('Nicht-endliche Potenz');
            return res;
          }
          case '==':
            return typeof l === 'number' && typeof r === 'number'
              ? Math.abs(l - r) <= 1e-12
              : l === r;
          case '!=':
            return typeof l === 'number' && typeof r === 'number'
              ? Math.abs(l - r) > 1e-12
              : l !== r;
          case '<': return (l as number) < (r as number) - 1e-12;
          case '<=': return (l as number) <= (r as number) + 1e-12;
          case '>': return (l as number) > (r as number) + 1e-12;
          case '>=': return (l as number) >= (r as number) - 1e-12;
        }
      }
      case 'in': {
        const lv = evalStrict(node.left);
        for (const item of node.items) {
          const iv = evalStrict(item);
          if (typeof lv === 'number' && typeof iv === 'number') {
            if (Math.abs(lv - iv) <= 1e-12) return true;
          } else if (lv === iv) {
            return true;
          }
        }
        return false;
      }
      case 'call': {
        switch (node.name) {
          case 'vorhanden': {
            const vNode = node.args[0];
            if (vNode.kind !== 'var') throw new NichtBewertbar('vorhanden() erfordert Variable');
            const b = getBinding(vNode.name);
            return Boolean(b && b.value !== null && b.value !== undefined);
          }
          case 'wenn': {
            // Lazy: only evaluate the selected branch!
            const cond = evalStrict(node.args[0]) as boolean;
            return cond ? evalStrict(node.args[1]) : evalStrict(node.args[2]);
          }
          case 'abs': return Math.abs(evalStrict(node.args[0]) as number);
          case 'wurzel': {
            const x = evalStrict(node.args[0]) as number;
            if (x < 0) throw new NichtBewertbar('Wurzel aus negativer Zahl');
            return Math.sqrt(x);
          }
          case 'runden': {
            const x = evalStrict(node.args[0]) as number;
            const places = node.args.length === 2 ? Math.round(evalStrict(node.args[1]) as number) : 0;
            const factor = Math.pow(10, places);
            return Math.round(x * factor) / factor;
          }
          case 'min': {
            const vals = node.args.map((a) => evalStrict(a) as number);
            return Math.min(...vals);
          }
          case 'max': {
            const vals = node.args.map((a) => evalStrict(a) as number);
            return Math.max(...vals);
          }
          case 'tabelle': {
            const tabId = (node.args[0] as { kind: 'string'; value: string }).value;
            const colName = (node.args[1] as { kind: 'string'; value: string }).value;
            const tab = tables?.[tabId];
            if (!tab) throw new NichtBewertbar(`Tabelle '${tabId}' nicht gefunden`);
            const keyArgs = node.args.slice(2);
            const keyVals: (string | number)[] = [];
            for (let i = 0; i < keyArgs.length; i++) {
              const argNode = keyArgs[i];
              const rawVal = evalStrict(argNode);
              const kDef = tab.schluessel[i];
              if (kDef.typ === 'zahl') {
                let num = rawVal as number;
                const argUnit =
                  argNode.kind === 'var'
                    ? (getBinding(argNode.name)?.unit ?? varMap.get(argNode.name)?.einheit ?? null)
                    : null;
                if (argUnit && kDef.einheit && argUnit !== kDef.einheit) {
                  num = convertUnit(num, argUnit, kDef.einheit);
                }
                keyVals.push(num);
              } else {
                keyVals.push(String(rawVal));
              }
            }
            for (const row of tab.zeilen) {
              let match = true;
              for (let i = 0; i < tab.schluessel.length; i++) {
                const kDef = tab.schluessel[i];
                const rowVal = row.schluessel[kDef.name];
                if (kDef.typ === 'zahl') {
                  if (typeof rowVal !== 'number' || Math.abs(rowVal - (keyVals[i] as number)) > 1e-9) {
                    match = false;
                    break;
                  }
                } else {
                  if (String(rowVal) !== String(keyVals[i])) {
                    match = false;
                    break;
                  }
                }
              }
              if (match) {
                const out = row.werte[colName];
                if (out === undefined || out === null) {
                  throw new NichtBewertbar(`Kein Wert in Spalte '${colName}'`);
                }
                return out;
              }
            }
            throw new NichtBewertbar(`Kein Tabelleneintrag in '${tabId}' für Schlüssel [${keyVals.join(', ')}]`);
          }
          default:
            throw new NichtBewertbar(`Unbekannte Funktion '${node.name}'`);
        }
      }
    }
  }

  /**
   * Top-level condition evaluator supporting safe qualifier inference for
   * direct comparisons on top-level or inside `und` conjunctions (Spec §2.2 / §4.3).
   */
  function evalTopLevelCondition(node: Expr): boolean {
    if (node.kind === 'binary' && node.op === 'und') {
      const l = evalTopLevelCondition(node.left);
      if (!l) return false;
      return evalTopLevelCondition(node.right);
    }
    if (
      node.kind === 'binary' &&
      (node.op === '<' || node.op === '<=' || node.op === '>' || node.op === '>=')
    ) {
      const leftVar = node.left.kind === 'var' ? getBinding(node.left.name) : undefined;
      const rightVar = node.right.kind === 'var' ? getBinding(node.right.name) : undefined;
      const leftQualified = leftVar && leftVar.qualifier !== '=';
      const rightQualified = rightVar && rightVar.qualifier !== '=';

      if (leftQualified || rightQualified) {
        if (leftVar && (leftVar.value === null || leftVar.value === undefined)) {
          throw new NichtBewertbar('Fehlender linker Wert');
        }
        if (rightVar && (rightVar.value === null || rightVar.value === undefined)) {
          throw new NichtBewertbar('Fehlender rechter Wert');
        }
        const lhsNum = leftQualified ? (leftVar!.value as number) : (evalStrict(node.left) as number);
        const rhsNum = rightQualified ? (rightVar!.value as number) : (evalStrict(node.right) as number);
        const res = evalQualifiedComparison({
          op: node.op,
          lhsNum,
          lhsQual: leftQualified ? leftVar!.qualifier : '=',
          rhsNum,
          rhsQual: rightQualified ? rightVar!.qualifier : '=',
        });
        if (res === 'uncertain') {
          throw new NichtBewertbar(
            `Qualifizierter Messwert erlaubt keinen sicheren Schluss für '${ausdruck}'`,
          );
        }
        return res;
      }
    }
    return evalStrict(node) as boolean;
  }

  try {
    if (ergebnisTyp === 'bedingung') {
      return { status: 'ok', boolValue: evalTopLevelCondition(ast) };
    }
    const n = evalStrict(ast) as number;
    return { status: 'ok', numberValue: n };
  } catch (e) {
    if (e instanceof NichtBewertbar) {
      return { status: 'nicht_bewertbar', reason: e.message };
    }
    throw e;
  }
}
