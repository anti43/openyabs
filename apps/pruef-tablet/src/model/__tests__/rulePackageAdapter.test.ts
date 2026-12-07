import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { RulePackageFormatError, rulePackageFromFormat12 } from '../rulePackageAdapter';

const TEMPLATE = readFileSync(
  resolve(__dirname, '../../../../../specs/pruef-system/regelpaket-vorlage-1.2.json'),
  'utf-8',
);

describe('Regelpaket Format 1.2 → App-Sicht', () => {
  it('maps the template: metadata, checklists per group, rules with self-contained formulas', () => {
    const rp = rulePackageFromFormat12(TEMPLATE);
    const src = JSON.parse(TEMPLATE);
    expect(rp.paketId).toBe(src.paket.id);
    expect(rp.rulesVersion).toBe(src.paket.rulesVersion);
    const groups = src.checklisten.reduce((n: number, c: { gruppen: unknown[] }) => n + c.gruppen.length, 0);
    expect(rp.checklisten).toHaveLength(groups);
    expect(rp.checklisten![0].phase).toBe(src.checklisten[0].phase);
    expect(rp.pruefregeln).toHaveLength(src.pruefregeln.length);

    // "Z_S <= Z_zul" with Z_zul from another formula: inlined; parameters without value stay unbound
    const zs = rp.pruefregeln!.find((r) => r.id === 'regel-zs-tn')!;
    expect(zs.bewertungsFormel!.ausdruck).toContain('tabelle(');
    expect(zs.bewertungsFormel!.variablen.some((v) => v.quelle === 'stromkreis.schleifenimpedanz_ZS')).toBe(true);
    expect(zs.bewertungsFormel!.variablen.some((v) => v.quelle?.startsWith('__unaufgeloest__.'))).toBe(true);
  });

  it('inlines parameters with a value and the same unit', () => {
    const src = JSON.parse(TEMPLATE);
    src.parameter.find((p: { id: string }) => p.id === 'ul-standard').wert = 50;
    const rp = rulePackageFromFormat12(JSON.stringify(src));
    const tt = rp.pruefregeln!.find((r) => r.id === 'regel-tt-abschaltung')!;
    expect(tt.bewertungsFormel!.ausdruck).toBe('R_A * I_dn <= (50)');
    expect(tt.bewertungsFormel!.variablen.map((v) => v.name)).toEqual(['R_A', 'I_dn']);
  });

  it('rejects other formats', () => {
    expect(() => rulePackageFromFormat12('{"formatVersion":"1.1","paket":{}}')).toThrow(RulePackageFormatError);
    expect(() => rulePackageFromFormat12('nicht json')).toThrow(RulePackageFormatError);
  });
});
