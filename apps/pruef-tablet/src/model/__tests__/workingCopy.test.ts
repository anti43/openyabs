import { describe, expect, it } from 'vitest';
import { createInitialOrder } from '../../data/demoBootstrap';
import { fromWorkingCopy, toWorkingCopy } from '../workingCopy';

const INSPECTOR = { name: 'Erika Elektro', qualifikation: 'Elektromeisterin' };

describe('Arbeitskopie = Upload-Payload fürs Plugin + App-Zustand', () => {
  it('writes measured values as {wert, qualifikator, instrumentId} and master data as plain values', () => {
    const order = createInitialOrder('hauptpruefung');
    const node = order.nodes.find((n) => n.ebene === 'stromkreis')!;
    node.fields['stromkreis.r_iso'] = 500;
    node.qualifiers['stromkreis.r_iso'] = '>';
    node.measurementMeta['stromkreis.r_iso'] = { instrumentId: 'inst-1', pruefspannungV: 500 };
    node.fields['stromkreis.leitungstyp'] = 'NYM-J';

    const payload = JSON.parse(toWorkingCopy(order));
    const k = payload.knoten.find((x: { nodeId: string }) => x.nodeId === node.nodeId);
    expect(k.daten['stromkreis.r_iso']).toEqual({ wert: 500, qualifikator: '>', instrumentId: 'inst-1', pruefspannungV: 500 });
    expect(k.daten['stromkreis.leitungstyp']).toBe('NYM-J');
    // only fields the plugin's OrderRoles knows
    expect(Object.keys(payload.rollen)).not.toContain('prueferQualifikationNachweis');
    expect(payload.rollen.prueferName).toBe(order.rollen.prueferName);
    for (const key of ['rollen', 'pflichtabfrage', 'knoten', 'paMesspunkte', 'checklistenAntworten', 'maengel', 'unterschriften']) {
      expect(payload).toHaveProperty(key);
    }
  });

  it('reopens the saved app state, or the bridge snapshot of a just reserved order', () => {
    const order = createInitialOrder('bestandsaufnahme');
    expect(fromWorkingCopy(toWorkingCopy(order), INSPECTOR)).toEqual(order);
  });

  it('does not upload defects carried over from the prior protocol again', () => {
    const order = createInitialOrder('folgepruefung');
    const carried = order.defects.filter((d) => d.vorprotokollDefectId).length;
    const payload = JSON.parse(toWorkingCopy(order));
    expect(payload.maengel.length).toBe(order.defects.length - carried);
  });
});
