/**
 * 3-valued condition evaluator (wahr | falsch | unklar) for anwendbarWenn.
 * Exact parity with ConditionEvaluator.java and pruefe_regelpaket_v1.2.py.
 */
import type { Condition, ConditionAtom, TruthValue, VariableCatalog, VariableDef } from '../model/types';
import { convertUnit } from './units';

export interface ResolvedField {
  present: boolean;
  structurallyAbsent: boolean;
  value: unknown;
  unit: string | null;
  sourceNodeId?: string;
}

export type FieldResolver = (variableId: string) => ResolvedField;

export interface ConditionResult {
  truthValue: TruthValue;
  unklarVariables: string[];
}

function getVarDef(catalog: VariableCatalog | undefined, id: string): VariableDef | undefined {
  return catalog?.variablen.find((v) => v.id === id);
}

function isEmptyValue(val: unknown): boolean {
  if (val === null || val === undefined) return true;
  if (typeof val === 'string' && val.trim() === '') return true;
  if (Array.isArray(val) && val.length === 0) return true;
  return false;
}

function evaluateAtom(
  atom: ConditionAtom,
  resolver: FieldResolver,
  catalog?: VariableCatalog,
): TruthValue {
  const field = resolver(atom.variable);
  const def = getVarDef(catalog, atom.variable);
  const op = atom.operator;

  if (field.structurallyAbsent) {
    if (op === 'fehlt' || op === 'nicht_in' || op === '!=') {
      return 'wahr';
    }
    return 'falsch';
  }

  if (op === 'vorhanden') {
    return field.present && !isEmptyValue(field.value) ? 'wahr' : 'falsch';
  }
  if (op === 'fehlt') {
    return !field.present || isEmptyValue(field.value) ? 'wahr' : 'falsch';
  }

  // Note: for code_liste, an empty array [] is KNOWN (not missing/unklar!),
  // whereas null/undefined IS missing -> unklar.
  if (!field.present || field.value === null || field.value === undefined) {
    return 'unklar';
  }

  const val = field.value;
  if (op === 'in' || op === 'nicht_in') {
    const allowed = atom.werte ?? [];
    let matched: boolean;
    if (Array.isArray(val)) {
      matched = val.some((item) => allowed.some((a) => String(a) === String(item)));
    } else {
      matched = allowed.some((a) => String(a) === String(val));
    }
    return op === 'in' ? (matched ? 'wahr' : 'falsch') : matched ? 'falsch' : 'wahr';
  }

  if (op === '==' || op === '!=') {
    let eq: boolean;
    if (typeof val === 'number' && typeof atom.wert === 'number') {
      const fromUnit = field.unit ?? def?.einheit ?? null;
      const toUnit = atom.einheit ?? fromUnit;
      const lhs = fromUnit && toUnit ? convertUnit(val, fromUnit, toUnit) : val;
      eq = Math.abs(lhs - atom.wert) <= 1e-12;
    } else if (typeof val === 'boolean' && typeof atom.wert === 'boolean') {
      eq = val === atom.wert;
    } else {
      eq = String(val) === String(atom.wert);
    }
    return op === '==' ? (eq ? 'wahr' : 'falsch') : eq ? 'falsch' : 'wahr';
  }

  if (op === '<' || op === '<=' || op === '>' || op === '>=') {
    if (typeof val !== 'number' || typeof atom.wert !== 'number') {
      return 'unklar';
    }
    const fromUnit = field.unit ?? def?.einheit ?? null;
    const toUnit = atom.einheit ?? fromUnit;
    const lhs = fromUnit && toUnit ? convertUnit(val, fromUnit, toUnit) : val;
    const rhs = atom.wert;
    let ok = false;
    switch (op) {
      case '<': ok = lhs < rhs - 1e-12; break;
      case '<=': ok = lhs <= rhs + 1e-12; break;
      case '>': ok = lhs > rhs + 1e-12; break;
      case '>=': ok = lhs >= rhs - 1e-12; break;
    }
    return ok ? 'wahr' : 'falsch';
  }

  return 'unklar';
}

export function evaluateCondition(
  condition: Condition | undefined | null,
  resolver: FieldResolver,
  catalog?: VariableCatalog,
): ConditionResult {
  if (!condition) {
    return { truthValue: 'wahr', unklarVariables: [] };
  }

  const unklarVars = new Set<string>();

  if (condition.alle && condition.alle.length > 0) {
    let hasFalse = false;
    let hasUnklar = false;
    for (const atom of condition.alle) {
      const tv = evaluateAtom(atom, resolver, catalog);
      if (tv === 'falsch') {
        hasFalse = true;
      } else if (tv === 'unklar') {
        hasUnklar = true;
        unklarVars.add(atom.variable);
      }
    }
    if (hasFalse) {
      return { truthValue: 'falsch', unklarVariables: [] };
    }
    if (hasUnklar) {
      return { truthValue: 'unklar', unklarVariables: Array.from(unklarVars) };
    }
    return { truthValue: 'wahr', unklarVariables: [] };
  }

  if (condition.mindestensEins && condition.mindestensEins.length > 0) {
    let hasTrue = false;
    let hasUnklar = false;
    for (const atom of condition.mindestensEins) {
      const tv = evaluateAtom(atom, resolver, catalog);
      if (tv === 'wahr') {
        hasTrue = true;
      } else if (tv === 'unklar') {
        hasUnklar = true;
        unklarVars.add(atom.variable);
      }
    }
    if (hasTrue) {
      return { truthValue: 'wahr', unklarVariables: [] };
    }
    if (hasUnklar) {
      return { truthValue: 'unklar', unklarVariables: Array.from(unklarVars) };
    }
    return { truthValue: 'falsch', unklarVariables: [] };
  }

  return { truthValue: 'wahr', unklarVariables: [] };
}
