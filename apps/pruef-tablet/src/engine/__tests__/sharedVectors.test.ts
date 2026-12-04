import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import type {
  Condition,
  FormulaVariable,
  IntervalProposalDef,
  Level,
  Qualifier,
  RulePackage,
  RuleTable,
  VariableCatalog,
} from '../../model/types';
import { evaluateCondition, type FieldResolver } from '../conditions';
import { type BoundValue, evaluateFormula } from '../formulaEvaluator';
import { parseFormula, typeCheckFormula } from '../formulaParser';
import { canonicalizeJson, canonicalSha256Hex, parseStrictIJson } from '../jcs';
import {
  computeThreePhaseWorstCase,
  evaluateIntervalProposals,
  evaluateOrientingWarningsForNode,
  findTreeNode,
  linkTreeParents,
  ORIENTING_NOTICE_TEXT,
  resolveField,
  type TreeNodeView,
} from '../treeResolver';

const SPECS_DIR = resolve(__dirname, '../../../../../specs/pruef-system');
const vectors = JSON.parse(readFileSync(resolve(SPECS_DIR, 'shared_test_vectors.json'), 'utf-8'));
const catalog: VariableCatalog = JSON.parse(
  readFileSync(resolve(SPECS_DIR, 'variablenkatalog-1.0.json'), 'utf-8'),
);
const vorlageRaw = readFileSync(resolve(SPECS_DIR, 'regelpaket-vorlage-1.2.json'), 'utf-8');

describe('RFC 8785 JCS & strict I-JSON parity with Python & Java', () => {
  for (const vec of vectors.jcs) {
    it(`jcs: ${vec.id}`, async () => {
      const canonical = canonicalizeJson(vec.inputJson, true);
      expect(canonical).toBe(vec.expectedCanonical);
      const sha = await canonicalSha256Hex(vec.inputJson, true);
      expect(sha).toBe(vec.expectedSha256);
    });
  }

  for (const vec of vectors.jcsReject) {
    it(`jcsReject: ${vec.id}`, () => {
      expect(() => parseStrictIJson(vec.inputJson)).toThrow();
    });
  }

  it('matches golden SHA-256 of regelpaket-vorlage-1.2.json byte-for-byte', async () => {
    const sha = await canonicalSha256Hex(vorlageRaw, true);
    expect(sha).toBe('f39e3b17103248afbfe102b514f269b31a9b791fcef95f7da807c93384d1c470');
  });
});

describe('3-valued conditions (anwendbarWenn)', () => {
  for (const vec of vectors.bedingungen) {
    it(`bedingung: ${vec.id}`, () => {
      const absent = new Set<string>(vec.strukturellAbwesend ?? []);
      const resolver: FieldResolver = (varId) => {
        if (absent.has(varId)) {
          return { present: false, structurallyAbsent: true, value: null, unit: null };
        }
        const def = catalog.variablen.find((v) => v.id === varId);
        const present = Object.prototype.hasOwnProperty.call(vec.werte, varId) && vec.werte[varId] !== null;
        return {
          present,
          structurallyAbsent: false,
          value: vec.werte[varId] ?? null,
          unit: def?.einheit ?? null,
        };
      };
      const res = evaluateCondition(vec.bedingung as Condition, resolver, catalog);
      expect(res.truthValue).toBe(vec.erwartet);
    });
  }
});

describe('Restricted formula engine & lazy evaluation', () => {
  for (const vec of vectors.formeln) {
    it(`formel: ${vec.id}`, () => {
      const bindings: Record<string, BoundValue> = {};
      for (const v of vec.variablen as FormulaVariable[]) {
        const raw = vec.werte[v.name];
        bindings[v.name] = {
          value: raw === undefined ? null : raw,
          qualifier: '=',
          unit: v.einheit ?? null,
        };
      }
      const tables: Record<string, RuleTable> = {};
      if (vec.tabellen) {
        for (const [tid, tdef] of Object.entries(vec.tabellen as Record<string, Omit<RuleTable, 'id'>>)) {
          tables[tid] = { id: tid, ...tdef };
        }
      }
      const res = evaluateFormula(
        vec.ausdruck,
        vec.ergebnisTyp,
        vec.variablen as FormulaVariable[],
        bindings,
        tables,
      );
      expect(res.status).toBe(vec.erwartetStatus);
      if (vec.erwartetZahl !== undefined) {
        expect(res.numberValue).toBeCloseTo(vec.erwartetZahl, 9);
      }
      if (vec.erwartetBool !== undefined) {
        expect(res.boolValue).toBe(vec.erwartetBool);
      }
    });
  }

  for (const vec of vectors.formelTypFehler) {
    it(`formelTypFehler: ${vec.id}`, () => {
      expect(() => {
        const ast = parseFormula(vec.ausdruck);
        typeCheckFormula(ast, vec.ergebnisTyp, vec.variablen as FormulaVariable[]);
      }).toThrow();
    });
  }
});

describe('Measurement qualifiers (safe inference only)', () => {
  for (const vec of vectors.qualifikatoren) {
    it(`qualifikator: ${vec.id}`, () => {
      const bindings: Record<string, BoundValue> = {};
      for (const v of vec.variablen as FormulaVariable[]) {
        const entry = vec.werte[v.name] as { wert: number; qualifikator: Qualifier } | undefined;
        bindings[v.name] = {
          value: entry ? entry.wert : null,
          qualifier: entry ? entry.qualifikator : '=',
          unit: v.einheit ?? null,
        };
      }
      const res = evaluateFormula(
        vec.ausdruck,
        'bedingung',
        vec.variablen as FormulaVariable[],
        bindings,
      );
      expect(res.status).toBe(vec.erwartetStatus);
      if (vec.erwartetBool !== undefined) {
        expect(res.boolValue).toBe(vec.erwartetBool);
      }
    });
  }
});

describe('Plant tree ancestor & RCBO resolution', () => {
  function convertTree(raw: any): TreeNodeView {
    return {
      id: raw.id,
      ebene: raw.ebene as Level,
      istRcbo: Boolean(raw.istRcbo),
      fields: raw.felder ?? {},
      qualifiers: {},
      children: (raw.kinder ?? []).map(convertTree),
    };
  }

  const root = linkTreeParents(convertTree(vectors.vorfahrenAufloesung.baum));

  for (const q of vectors.vorfahrenAufloesung.abfragen) {
    it(`vorfahren: ${q.id}`, () => {
      const node = findTreeNode(root, q.knotenId);
      expect(node).not.toBeNull();
      const rf = resolveField(node!, q.variable, catalog);
      if (q.erwartetStrukturellAbwesend) {
        expect(rf.structurallyAbsent).toBe(true);
      } else {
        expect(rf.present).toBe(true);
        expect(rf.value).toEqual(q.erwartetWert);
        expect(rf.sourceNodeId).toBe(q.erwartetQuelleKnotenId);
      }
    });
  }
});

describe('Existential prueffristVorschlaege evaluation', () => {
  for (const vec of vectors.prueffristVorschlaege) {
    it(`prueffrist: ${vec.id}`, () => {
      const teilbereiche = vec.teilbereiche.map((tb: any) => ({
        knotenId: tb.knotenId as string,
        resolver: ((varId: string) => {
          const present = Object.prototype.hasOwnProperty.call(tb.werte, varId) && tb.werte[varId] !== null;
          return {
            present,
            structurallyAbsent: false,
            value: tb.werte[varId] ?? null,
            unit: null,
          };
        }) as FieldResolver,
      }));
      const res = evaluateIntervalProposals(
        vec.standardFristMonate,
        vec.vorschlaege as IntervalProposalDef[],
        teilbereiche,
        catalog,
      );
      expect(res.status).toBe(vec.erwartet.status);
      expect(res.empfohleneFristMonate).toBe(vec.erwartet.empfohleneFristMonate);
      if (vec.erwartet.ausloeserVorschlagId !== undefined) {
        expect(res.ausloeserVorschlagId).toBe(vec.erwartet.ausloeserVorschlagId);
        expect(res.ausloeserKnotenId).toBe(vec.erwartet.ausloeserKnotenId);
      }
      expect(res.offeneUnklar).toEqual(vec.erwartet.offeneUnklar);
    });
  }
});

describe('Orienting on-site limit warnings & 3-phase worst-case', () => {
  it('computes 3-phase worst-case max (Z_S, R_LO) and min (R_iso, I_K)', () => {
    expect(computeThreePhaseWorstCase('max', 0.42, 0.78, 0.51)).toBeCloseTo(0.78, 6);
    expect(computeThreePhaseWorstCase('min', 500, 120, 350)).toBeCloseTo(120, 6);
    expect(computeThreePhaseWorstCase('max', null, undefined, null)).toBeNull();
  });

  it('produces clearly labeled orienting warnings from synthetic rule package (never binding)', () => {
    const synthPkg: RulePackage = {
      formatVersion: '1.2',
      paketId: 'synth-test',
      rulesVersion: '1.0.0',
      katalogVersion: '1.0',
      pruefregeln: [
        {
          id: 'synth-riso',
          bezeichnung: 'Synthetischer Isolationswiderstand',
          ebene: 'stromkreis',
          bewertungsFormel: {
            ergebnisTyp: 'bedingung',
            ausdruck: 'R_iso >= 10',
            variablen: [{ name: 'R_iso', quelle: 'stromkreis.r_iso', typ: 'zahl', einheit: 'MOhm', qualifikatorErlaubt: true }],
          },
        },
      ],
    };

    const node: TreeNodeView = {
      id: 'sk-1',
      ebene: 'stromkreis',
      istRcbo: false,
      fields: { 'stromkreis.r_iso': 4.2 },
      qualifiers: { 'stromkreis.r_iso': '=' },
      children: [],
    };
    const warnings = evaluateOrientingWarningsForNode(node, synthPkg, catalog);
    expect(warnings.length).toBe(1);
    expect(warnings[0].status).toBe('warnung');
    expect(warnings[0].hinweis).toContain(ORIENTING_NOTICE_TEXT);
  });
});
