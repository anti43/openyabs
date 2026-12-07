import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { BridgeSnapshotError, orderFromBridgeSnapshot } from '../bridgeSnapshot';
import { isWithoutMeasurements, SURVEY_NOTICE } from '../visualSurvey';

// same contract example the plugin's BridgeOrderPublishTest checks its snapshots against
const EXAMPLE = readFileSync(
  resolve(__dirname, '../../../../../specs/pruef-system/bridge_order_snapshot_example.json'),
  'utf-8',
);
const INSPECTOR = { name: 'Erika Elektro', qualifikation: 'Elektromeisterin' };

describe('Bridge-Auftrags-Snapshot (Vertrag Plugin ↔ App)', () => {
  it('builds the order state with protocol type, object data and plant tree', () => {
    const order = orderFromBridgeSnapshot(EXAMPLE, INSPECTOR);
    expect(order.protokollTyp).toBe('kaufberatung');
    expect(isWithoutMeasurements(order)).toBe(true);
    expect(order.status).toBe('reserviert');
    expect(order.objektBezeichnung).toBe('Einfamilienhaus (Kaufobjekt)');
    expect(order.standortAdresse).toBe('Lindenweg 3, 12345 Musterstadt');
    expect(order.errichtungsjahr).toBe(1978);
    expect(order.errichtungsjahrGeschaetzt).toBe(true);
    expect(order.netzsystem).toBe('TN-C-S');
    expect(order.paketUuid).toBe('');
    expect(order.rollen.prueferName).toBe('Erika Elektro');
    expect(order.nodes).toHaveLength(1);
    expect(order.nodes[0].ebene).toBe('objekt');
    expect(order.nodes[0].fields['objekt.errichtungsjahr']).toBe(1978);
  });

  it('carries the same notice text as the app', () => {
    expect(JSON.parse(EXAMPLE).hinweis).toBe(SURVEY_NOTICE);
  });

  it('maps measured values with qualifier and prior-year values for follow-up inspections', () => {
    const snap = JSON.parse(EXAMPLE);
    snap.protokollTyp = 'folgepruefung';
    snap.knoten.push({
      ...snap.knoten[0],
      nodeId: 'sk-1',
      parentNodeId: snap.knoten[0].nodeId,
      ebene: 'stromkreis',
      daten: { 'stromkreis.leitungstyp': 'NYM-J' },
      vorjahr: { 'stromkreis.isolationswiderstand_Riso': { wert: 500, qualifikator: '>' }, x: 'text' },
    });
    snap.altmaengel = [
      { defectId: 'd1', vorprotokollDefectId: 'd0', titel: 'Abdeckung fehlt', klasse: 'K2', altmangelStatus: 'weiterhin_offen' },
    ];
    const order = orderFromBridgeSnapshot(JSON.stringify(snap), INSPECTOR);
    expect(isWithoutMeasurements(order)).toBe(false);
    expect(order.nodes[1].vorjahr).toEqual({
      'stromkreis.isolationswiderstand_Riso': { value: 500, qualifier: '>' },
    });
    expect(order.defects[0].altmangelStatus).toBe('weiterhin_offen');
    expect(order.defects[0].klasseVorschlagTablet).toBe('K2');
  });

  it('rejects other snapshot versions and unknown protocol types', () => {
    const snap = JSON.parse(EXAMPLE);
    expect(() => orderFromBridgeSnapshot(JSON.stringify({ ...snap, snapshotVersion: 2 }), INSPECTOR)).toThrow(
      BridgeSnapshotError,
    );
    expect(() => orderFromBridgeSnapshot(JSON.stringify({ ...snap, protokollTyp: 'sk3602' }), INSPECTOR)).toThrow(
      BridgeSnapshotError,
    );
    expect(() => orderFromBridgeSnapshot('kein json', INSPECTOR)).toThrow(BridgeSnapshotError);
  });
});
