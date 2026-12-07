import React, { useMemo, useState } from 'react';
import type {
  InspectionOrderState,
  Level,
  PlantNode,
  Qualifier,
  RulePackage,
  VariableCatalog,
} from '../model/types';
import {
  buildTreeFromFlatNodes,
  computeThreePhaseWorstCase,
  evaluateOrientingWarningsForNode,
  findTreeNode,
  ORIENTING_NOTICE_TEXT,
  resolveField,
} from '../engine/treeResolver';
import { formatGermanNumber, GermanKeypad } from './GermanKeypad';

export interface Phase5MeasurementProps {
  order: InspectionOrderState;
  rulePackage: RulePackage;
  catalog?: VariableCatalog;
  onUpdateOrder: (updater: (prev: InspectionOrderState) => InspectionOrderState) => void;
}

const CIRCUIT_PRESETS = [
  {
    id: 'b16-steckdose',
    label: 'B16 Steckdose (NYM 3×1,5)',
    istRcbo: false,
    fields: {
      'stromkreis.stromkreisart': 'endstromkreis',
      'stromkreis.polzahl': '1~',
      'stromkreis.leitung.typ': 'NYM-J',
      'stromkreis.leitung.adernzahl': 3,
      'stromkreis.leitung.querschnitt': 1.5,
      'stromkreis.schutzeinrichtung.art': 'LS',
      'stromkreis.schutzeinrichtung.charakteristik': 'B',
      'stromkreis.schutzeinrichtung.nennstrom': 16,
    },
  },
  {
    id: 'b10-licht',
    label: 'B10 Licht (NYM 3×1,5)',
    istRcbo: false,
    fields: {
      'stromkreis.stromkreisart': 'endstromkreis',
      'stromkreis.polzahl': '1~',
      'stromkreis.leitung.typ': 'NYM-J',
      'stromkreis.leitung.adernzahl': 3,
      'stromkreis.leitung.querschnitt': 1.5,
      'stromkreis.schutzeinrichtung.art': 'LS',
      'stromkreis.schutzeinrichtung.charakteristik': 'B',
      'stromkreis.schutzeinrichtung.nennstrom': 10,
    },
  },
  {
    id: 'rcbo-b16',
    label: 'RCBO B16 / 30 mA Typ A (direkt)',
    istRcbo: true,
    fields: {
      'stromkreis.ist_rcbo': true,
      'stromkreis.stromkreisart': 'endstromkreis',
      'stromkreis.polzahl': '1~',
      'stromkreis.leitung.typ': 'NYM-J',
      'stromkreis.leitung.adernzahl': 3,
      'stromkreis.leitung.querschnitt': 1.5,
      'stromkreis.schutzeinrichtung.art': 'RCBO',
      'stromkreis.schutzeinrichtung.charakteristik': 'B',
      'stromkreis.schutzeinrichtung.nennstrom': 16,
      'rcd.typ': 'A',
      'rcd.zeitverhalten': 'unverzoegert',
      'rcd.bemessungsdifferenzstrom': 30,
    },
  },
];

const MEAS_FIELDS: { key: string; label: string; unit: string; isRIso?: boolean; metric?: 'max' | 'min' }[] = [
  { key: 'stromkreis.r_lo', label: 'R_LO / R_PE', unit: 'Ω', metric: 'max' },
  { key: 'stromkreis.r_iso', label: 'R_iso', unit: 'MΩ', isRIso: true, metric: 'min' },
  { key: 'stromkreis.z_s', label: 'Z_S', unit: 'Ω', metric: 'max' },
  { key: 'stromkreis.i_k', label: 'I_K', unit: 'A', metric: 'min' },
];

export function incrementCircuitNumber(nummer: string): string {
  const m = /^(.*?)(\d+)$/.exec(nummer.trim());
  if (!m) return `${nummer || 'F'}2`;
  return `${m[1]}${Number(m[2]) + 1}`;
}

export const Phase5Measurement: React.FC<Phase5MeasurementProps> = ({
  order,
  rulePackage,
  catalog,
  onUpdateOrder,
}) => {
  const [selectedParentId, setSelectedParentId] = useState<string>(
    order.nodes.find((n) => n.ebene === 'verteiler')?.nodeId ?? order.nodes[0]?.nodeId ?? '',
  );
  const [searchText, setSearchText] = useState('');
  const [onlyOpenOrDeferred, setOnlyOpenOrDeferred] = useState(false);
  const [batchPresetId, setBatchPresetId] = useState(CIRCUIT_PRESETS[0].id);
  const [batchCount, setBatchCount] = useState(3);
  const [expanded3PhaseNodeId, setExpanded3PhaseNodeId] = useState<string | null>(null);
  const [keypadTarget, setKeypadTarget] = useState<{
    nodeId: string;
    fieldIdx: number;
  } | null>(null);

  const treeRoot = useMemo(() => buildTreeFromFlatNodes(order.nodes), [order.nodes]);

  const setNodeField = (
    nodeId: string,
    fieldKey: string,
    value: unknown,
    qualifier?: Qualifier,
    extraMeta?: Record<string, unknown>,
  ) => {
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      nodes: prev.nodes.map((n) => {
        if (n.nodeId !== nodeId) return n;
        const nextQuals = { ...n.qualifiers };
        if (qualifier) nextQuals[fieldKey] = qualifier;
        const nextMeta = { ...n.measurementMeta };
        nextMeta[fieldKey] = {
          ...(nextMeta[fieldKey] ?? {}),
          instrumentId: prev.stickyDefaults.instrumentId,
          ...(fieldKey === 'stromkreis.r_iso'
            ? {
                pruefspannungV: prev.stickyDefaults.pruefspannungV,
                messart: prev.stickyDefaults.rIsoMessart,
              }
            : {}),
          ...(fieldKey === 'stromkreis.z_s' ? { noTrip: prev.stickyDefaults.zsNoTrip } : {}),
          ...(extraMeta ?? {}),
        };
        return {
          ...n,
          fields: { ...n.fields, [fieldKey]: value },
          qualifiers: nextQuals,
          measurementMeta: nextMeta,
        };
      }),
    }));
  };

  const addChildNode = (parentId: string, ebene: Level, istRcbo = false) => {
    const siblings = order.nodes.filter((n) => n.parentNodeId === parentId);
    const prefix =
      ebene === 'stromkreis' ? 'F' : ebene === 'rcd' ? 'Q' : ebene === 'verteiler' ? 'UV' : 'B';
    const nextNum = `${prefix}${siblings.length + 1}`;
    const newNode: PlantNode = {
      nodeId: `node-${Date.now()}-${Math.random().toString(16).slice(2, 6)}`,
      parentNodeId: parentId,
      sortOrder: order.nodes.length + 1,
      ebene,
      bezeichnung: istRcbo ? 'RCBO Stromkreis' : `Neuer ${ebene}`,
      nummer: nextNum,
      istRcbo,
      ausgeschlossen: false,
      zurueckgestellt: false,
      fields: istRcbo ? { 'stromkreis.ist_rcbo': true, 'rcd.typ': 'A', 'rcd.bemessungsdifferenzstrom': 30 } : {},
      qualifiers: {},
      measurementMeta: {},
    };
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      nodes: [...prev.nodes, newNode],
    }));
  };

  const duplicateCircuit = (src: PlantNode) => {
    const nextNum = incrementCircuitNumber(src.nummer);
    const cleanedFields: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(src.fields)) {
      // Clear measured values on duplicate, preserve circuit metadata!
      if (
        k === 'stromkreis.r_lo' ||
        k === 'stromkreis.r_iso' ||
        k === 'stromkreis.z_s' ||
        k === 'stromkreis.i_k' ||
        k === 'rcd.ausloesezeit_ta' ||
        k === 'rcd.ausloesestrom_ia'
      ) {
        continue;
      }
      cleanedFields[k] = v;
    }
    const copy: PlantNode = {
      ...src,
      nodeId: `node-${Date.now()}-${Math.random().toString(16).slice(2, 6)}`,
      nummer: nextNum,
      sortOrder: order.nodes.length + 1,
      zurueckgestellt: false,
      zurueckgestelltNotiz: undefined,
      fields: cleanedFields,
      qualifiers: {},
      measurementMeta: {},
    };
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      nodes: [...prev.nodes, copy],
    }));
  };

  const addBatchFromPreset = () => {
    const preset = CIRCUIT_PRESETS.find((p) => p.id === batchPresetId) ?? CIRCUIT_PRESETS[0];
    const existingCount = order.nodes.filter((n) => n.ebene === 'stromkreis').length;
    const created: PlantNode[] = [];
    for (let i = 0; i < Math.max(1, Math.min(batchCount, 24)); i++) {
      created.push({
        nodeId: `node-${Date.now()}-${i}-${Math.random().toString(16).slice(2, 5)}`,
        parentNodeId: selectedParentId,
        sortOrder: order.nodes.length + i + 1,
        ebene: 'stromkreis',
        bezeichnung: preset.label,
        nummer: `F${existingCount + i + 1}`,
        istRcbo: preset.istRcbo,
        ausgeschlossen: false,
        zurueckgestellt: false,
        fields: { ...preset.fields },
        qualifiers: {},
        measurementMeta: {},
      });
    }
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      nodes: [...prev.nodes, ...created],
    }));
  };

  const addPaPoint = (nodeId: string, art: 'HPA' | 'ZPA') => {
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      paPoints: [
        ...prev.paPoints,
        {
          pointId: `pa-${Date.now()}-${Math.random().toString(16).slice(2, 5)}`,
          nodeId,
          art,
          bezeichnung: art === 'HPA' ? 'Wasserleitung / Heizung an HES' : 'ZPA-Schiene Behandlungsraum',
          messwertOhm: null,
          qualifier: '=',
          instrumentId: prev.stickyDefaults.instrumentId,
          status: 'io',
        },
      ],
    }));
  };

  const visibleCircuits = order.nodes.filter((n) => {
    if (n.ebene !== 'stromkreis') return false;
    if (searchText.trim()) {
      const q = searchText.trim().toLowerCase();
      if (!n.nummer.toLowerCase().includes(q) && !n.bezeichnung.toLowerCase().includes(q)) {
        return false;
      }
    }
    if (onlyOpenOrDeferred) {
      const missingCore =
        n.fields['stromkreis.r_iso'] == null || n.fields['stromkreis.z_s'] == null;
      return n.zurueckgestellt || missingCore;
    }
    return true;
  });

  const group1Areas = order.nodes.filter(
    (n) => n.ebene === 'bereich' && n.fields['bereich.medizinische_raumgruppe'] === 'gruppe_1',
  );

  const activeKeypadNode = keypadTarget
    ? order.nodes.find((n) => n.nodeId === keypadTarget.nodeId)
    : undefined;
  const activeKeypadField = keypadTarget ? MEAS_FIELDS[keypadTarget.fieldIdx] : undefined;

  return (
    <div className="space-y-4">
      {/* Orienting disclaimer banner */}
      <div className="rounded-xl border border-blue-300 bg-blue-50 px-3 py-2 text-xs font-semibold text-blue-950">
        {ORIENTING_NOTICE_TEXT}
      </div>

      {/* Sticky Defaults bar */}
      <div className="rounded-2xl bg-white p-3 shadow-sm">
        <div className="text-xs font-bold uppercase tracking-wide text-slate-500">
          Sticky Defaults (Sitzungs-Vorbelegung für Messungen)
        </div>
        <div className="mt-2 flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() =>
              onUpdateOrder((p) => ({
                ...p,
                stickyDefaults: {
                  ...p.stickyDefaults,
                  pruefspannungV: p.stickyDefaults.pruefspannungV === 500 ? 250 : 500,
                },
              }))
            }
            className="rounded-lg bg-slate-100 px-3 py-1.5 text-xs font-bold text-slate-800"
          >
            U_iso: {order.stickyDefaults.pruefspannungV} V (Tippen zum Wechseln)
          </button>
          <button
            type="button"
            onClick={() =>
              onUpdateOrder((p) => ({
                ...p,
                stickyDefaults: {
                  ...p.stickyDefaults,
                  rIsoMessart:
                    p.stickyDefaults.rIsoMessart === 'aktiv_gegen_pe'
                      ? 'l_plus_n_gegen_pe'
                      : 'aktiv_gegen_pe',
                },
              }))
            }
            className="rounded-lg bg-slate-100 px-3 py-1.5 text-xs font-bold text-slate-800"
          >
            R_iso Messart:{' '}
            {order.stickyDefaults.rIsoMessart === 'l_plus_n_gegen_pe'
              ? 'L+N gegen PE (Bestand)'
              : 'Aktiv gegen PE'}
          </button>
          <button
            type="button"
            onClick={() =>
              onUpdateOrder((p) => ({
                ...p,
                stickyDefaults: { ...p.stickyDefaults, zsNoTrip: !p.stickyDefaults.zsNoTrip },
              }))
            }
            className={`rounded-lg px-3 py-1.5 text-xs font-bold ${
              order.stickyDefaults.zsNoTrip
                ? 'bg-indigo-600 text-white'
                : 'bg-slate-100 text-slate-800'
            }`}
          >
            Z_S Modus: {order.stickyDefaults.zsNoTrip ? 'No-Trip aktiv' : 'Standard'}
          </button>
        </div>
      </div>

      {/* Plant Tree Structure & Batch Creation */}
      <div className="rounded-2xl bg-white p-4 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-lg font-bold text-slate-900">Phase 5 – Anlagenbaum &amp; Messen</h2>
          <div className="flex flex-wrap gap-1.5">
            <select
              aria-label="Zielknoten für neue Einträge"
              value={selectedParentId}
              onChange={(e) => setSelectedParentId(e.target.value)}
              className="rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs font-semibold"
            >
              {order.nodes
                .filter((n) => n.ebene !== 'stromkreis')
                .map((n) => (
                  <option key={n.nodeId} value={n.nodeId}>
                    [{n.ebene.toUpperCase()}] {n.nummer} {n.bezeichnung}
                  </option>
                ))}
            </select>
            <button
              type="button"
              onClick={() => addChildNode(selectedParentId, 'verteiler')}
              className="rounded-lg bg-slate-200 px-2.5 py-1.5 text-xs font-bold"
            >
              + UV / Verteiler
            </button>
            <button
              type="button"
              onClick={() => addChildNode(selectedParentId, 'rcd')}
              className="rounded-lg bg-slate-200 px-2.5 py-1.5 text-xs font-bold"
            >
              + RCD
            </button>
            <button
              type="button"
              onClick={() => addChildNode(selectedParentId, 'stromkreis', true)}
              className="rounded-lg bg-blue-100 px-2.5 py-1.5 text-xs font-bold text-blue-900"
            >
              + RCBO (FI/LS)
            </button>
          </div>
        </div>

        {/* Batch Preset bar */}
        <div className="mt-3 flex flex-wrap items-center gap-2 rounded-xl bg-slate-50 p-2.5 text-xs">
          <span className="font-bold text-slate-700">Stapel-Anlage:</span>
          <select
            value={batchPresetId}
            onChange={(e) => setBatchPresetId(e.target.value)}
            className="rounded-lg border border-slate-300 bg-white px-2 py-1"
          >
            {CIRCUIT_PRESETS.map((p) => (
              <option key={p.id} value={p.id}>
                {p.label}
              </option>
            ))}
          </select>
          <input
            type="number"
            min={1}
            max={24}
            value={batchCount}
            onChange={(e) => setBatchCount(Number(e.target.value))}
            className="w-16 rounded-lg border border-slate-300 bg-white px-2 py-1"
          />
          <button
            type="button"
            onClick={addBatchFromPreset}
            className="rounded-lg bg-brand-600 px-3 py-1.5 font-bold text-white"
          >
            + {batchCount} Stromkreise anlegen
          </button>
        </div>

        {/* Search & Filter */}
        <div className="mt-3 flex flex-wrap items-center gap-2">
          <input
            type="search"
            value={searchText}
            onChange={(e) => setSearchText(e.target.value)}
            placeholder="Schnellsuche Stromkreis (z. B. F1, Steckdose) …"
            className="flex-1 rounded-xl border border-slate-300 px-3 py-2 text-sm"
          />
          <label className="flex items-center gap-1.5 rounded-xl bg-slate-100 px-3 py-2 text-xs font-bold text-slate-800">
            <input
              type="checkbox"
              checked={onlyOpenOrDeferred}
              onChange={(e) => setOnlyOpenOrDeferred(e.target.checked)}
            />
            Nur offene / zurückgestellte
          </label>
        </div>

        {/* Fast Measurement Cards / Table */}
        <div className="mt-3 space-y-3">
          {visibleCircuits.map((node) => {
            const view = findTreeNode(treeRoot, node.nodeId);
            const warnings = view ? evaluateOrientingWarningsForNode(view, rulePackage, catalog) : [];
            const effYear = view ? resolveField(view, 'wirksam.errichtungsjahr', catalog) : null;
            const effNetz = view ? resolveField(view, 'wirksam.netzsystem', catalog) : null;
            const is3Phase = node.fields['stromkreis.polzahl'] === '3~';

            return (
              <div
                key={node.nodeId}
                className={`rounded-xl border p-3 ${
                  node.zurueckgestellt ? 'border-amber-400 bg-amber-50/40' : 'border-slate-200 bg-white'
                }`}
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <span className="mr-2 rounded bg-slate-900 px-2 py-0.5 font-mono text-xs font-bold text-white">
                      {node.nummer}
                    </span>
                    <span className="font-bold text-slate-900">{node.bezeichnung}</span>
                    {node.istRcbo && (
                      <span className="ml-2 rounded bg-blue-100 px-2 py-0.5 text-xs font-bold text-blue-900">
                        RCBO (FI/LS)
                      </span>
                    )}
                    <div className="mt-0.5 text-xs text-slate-500">
                      Wirksam: Netz {String(effNetz?.value ?? '—')} · Baujahr{' '}
                      {String(effYear?.value ?? '—')}
                      {order.errichtungsjahrGeschaetzt ? ' (geschätzt)' : ''}
                    </div>
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    <button
                      type="button"
                      onClick={() =>
                        setNodeField(node.nodeId, 'stromkreis.polzahl', is3Phase ? '1~' : '3~')
                      }
                      className="rounded-lg bg-slate-100 px-2.5 py-1 text-xs font-bold"
                    >
                      {is3Phase ? '3~ Drehstrom' : '1~ Wechselstrom'}
                    </button>
                    <button
                      type="button"
                      onClick={() => duplicateCircuit(node)}
                      className="rounded-lg bg-slate-100 px-2.5 py-1 text-xs font-bold text-slate-800"
                    >
                      Duplizieren ({incrementCircuitNumber(node.nummer)})
                    </button>
                    <button
                      type="button"
                      onClick={() =>
                        onUpdateOrder((p) => ({
                          ...p,
                          hasLocalChanges: true,
                          nodes: p.nodes.map((x) =>
                            x.nodeId === node.nodeId
                              ? { ...x, zurueckgestellt: !x.zurueckgestellt }
                              : x,
                          ),
                        }))
                      }
                      className={`rounded-lg px-2.5 py-1 text-xs font-bold ${
                        node.zurueckgestellt
                          ? 'bg-amber-600 text-white'
                          : 'bg-amber-100 text-amber-900'
                      }`}
                    >
                      {node.zurueckgestellt ? 'Zurückgestellt' : 'Später messen'}
                    </button>
                  </div>
                </div>

                {node.zurueckgestellt && (
                  <input
                    type="text"
                    value={node.zurueckgestelltNotiz ?? ''}
                    onChange={(e) =>
                      onUpdateOrder((p) => ({
                        ...p,
                        nodes: p.nodes.map((x) =>
                          x.nodeId === node.nodeId
                            ? { ...x, zurueckgestelltNotiz: e.target.value }
                            : x,
                        ),
                      }))
                    }
                    placeholder="Kurznotiz (z. B. Abschaltung erst in Mittagspause möglich)"
                    className="mt-2 w-full rounded-lg border border-amber-300 bg-white px-2.5 py-1.5 text-xs"
                  />
                )}

                {/* Measurement tap cells */}
                <div className="mt-2.5 grid grid-cols-2 gap-2 sm:grid-cols-4">
                  {MEAS_FIELDS.map((mf, idx) => {
                    const val = node.fields[mf.key] as number | null | undefined;
                    const qual = node.qualifiers[mf.key] ?? '=';
                    const prior = node.vorjahr?.[mf.key];
                    return (
                      <button
                        key={mf.key}
                        type="button"
                        onClick={() => setKeypadTarget({ nodeId: node.nodeId, fieldIdx: idx })}
                        className="rounded-xl border border-slate-300 bg-slate-50 p-2 text-left hover:border-brand-500"
                      >
                        <div className="text-[11px] font-semibold text-slate-500">
                          {mf.label} ({mf.unit})
                        </div>
                        <div className="text-base font-bold text-slate-900">
                          {val != null ? formatGermanNumber(val, qual) : '—'}
                        </div>
                        {prior && (
                          <div className="text-[10px] text-slate-500">
                            Vorjahr: {formatGermanNumber(prior.value, prior.qualifier ?? '=')} {mf.unit}
                          </div>
                        )}
                      </button>
                    );
                  })}
                </div>

                {/* Expandable 3-phase L1/L2/L3 with automatic Worst-Case */}
                {is3Phase && (
                  <div className="mt-2">
                    <button
                      type="button"
                      onClick={() =>
                        setExpanded3PhaseNodeId((cur) => (cur === node.nodeId ? null : node.nodeId))
                      }
                      className="text-xs font-bold text-brand-600 underline"
                    >
                      {expanded3PhaseNodeId === node.nodeId
                        ? 'L1 / L2 / L3 ausblenden'
                        : 'Einzelwerte L1 / L2 / L3 aufklappen (automatischer Worst-Case)'}
                    </button>
                    {expanded3PhaseNodeId === node.nodeId && (
                      <div className="mt-2 grid grid-cols-3 gap-2 rounded-xl bg-slate-50 p-2 text-xs">
                        {(['l1', 'l2', 'l3'] as const).map((phaseKey) => {
                          const tp = node.measurementMeta['stromkreis.z_s']?.threePhase ?? {};
                          return (
                            <label key={phaseKey} className="font-semibold text-slate-700">
                              Z_S {phaseKey.toUpperCase()} (Ω)
                              <input
                                type="number"
                                step="0.01"
                                value={tp[phaseKey] ?? ''}
                                onChange={(e) => {
                                  const nextTp = {
                                    ...tp,
                                    [phaseKey]: e.target.value ? Number(e.target.value) : null,
                                  };
                                  const wc = computeThreePhaseWorstCase(
                                    'max',
                                    nextTp.l1,
                                    nextTp.l2,
                                    nextTp.l3,
                                  );
                                  setNodeField(node.nodeId, 'stromkreis.z_s', wc, '=', {
                                    threePhase: nextTp,
                                  });
                                }}
                                className="mt-1 w-full rounded border border-slate-300 bg-white p-1.5"
                              />
                            </label>
                          );
                        })}
                      </div>
                    )}
                  </div>
                )}

                {/* RCBO direct RCD test button & t_A / I_A */}
                {node.istRcbo && (
                  <div className="mt-2 flex flex-wrap items-center gap-2 rounded-lg bg-blue-50 p-2 text-xs">
                    <span className="font-bold text-blue-950">RCBO RCD-Anteil:</span>
                    <label className="flex items-center gap-1">
                      <input
                        type="checkbox"
                        checked={Boolean(node.fields['rcd.prueftaste_io'])}
                        onChange={(e) =>
                          setNodeField(node.nodeId, 'rcd.prueftaste_io', e.target.checked)
                        }
                      />
                      Prüftaste i.O.
                    </label>
                    <label className="flex items-center gap-1">
                      t_A (ms):
                      <input
                        type="number"
                        value={(node.fields['rcd.ausloesezeit_ta'] as number | undefined) ?? ''}
                        onChange={(e) =>
                          setNodeField(
                            node.nodeId,
                            'rcd.ausloesezeit_ta',
                            e.target.value ? Number(e.target.value) : null,
                          )
                        }
                        className="w-16 rounded border border-blue-300 bg-white px-1.5 py-0.5"
                      />
                    </label>
                  </div>
                )}

                {/* Orienting Live Limit Warnings */}
                {warnings.length > 0 && (
                  <div className="mt-2 space-y-1">
                    {warnings.map((w) => (
                      <div
                        key={w.ruleId}
                        className={`rounded-lg px-2.5 py-1.5 text-xs ${
                          w.status === 'ok'
                            ? 'bg-emerald-50 text-emerald-900'
                            : w.status === 'warnung'
                              ? 'bg-red-50 font-semibold text-red-900'
                              : 'bg-amber-50 text-amber-900'
                        }`}
                      >
                        <strong>{w.ruleTitle}:</strong> Ist {w.istText} · {w.sollText} —{' '}
                        <span>{w.hinweis}</span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      </div>

      {/* HPA / HES and ZPA Measurement Blocks */}
      <div className="rounded-2xl bg-white p-4 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="font-bold text-slate-900">Potentialausgleich (HPA / HES &amp; ZPA)</h3>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => addPaPoint(order.nodes[0]?.nodeId ?? 'obj-1', 'HPA')}
              className="rounded-lg bg-slate-100 px-3 py-1.5 text-xs font-bold"
            >
              + HPA / HES Messpunkt
            </button>
            {group1Areas.map((area) => (
              <button
                key={area.nodeId}
                type="button"
                onClick={() => addPaPoint(area.nodeId, 'ZPA')}
                className="rounded-lg bg-blue-100 px-3 py-1.5 text-xs font-bold text-blue-900"
              >
                + ZPA Messpunkt ({area.bezeichnung})
              </button>
            ))}
          </div>
        </div>
        <div className="mt-2 space-y-2">
          {order.paPoints.map((pt) => (
            <div
              key={pt.pointId}
              className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200 p-2.5 text-xs"
            >
              <div>
                <span className="mr-1.5 rounded bg-slate-800 px-1.5 py-0.5 font-bold text-white">
                  {pt.art}
                </span>
                <span className="font-semibold">{pt.bezeichnung}</span>
              </div>
              <div className="flex items-center gap-2">
                <input
                  type="number"
                  step="0.01"
                  value={pt.messwertOhm ?? ''}
                  onChange={(e) => {
                    const val = e.target.value ? Number(e.target.value) : null;
                    onUpdateOrder((p) => ({
                      ...p,
                      hasLocalChanges: true,
                      paPoints: p.paPoints.map((x) =>
                        x.pointId === pt.pointId ? { ...x, messwertOhm: val } : x,
                      ),
                    }));
                  }}
                  placeholder="Ω"
                  className="w-20 rounded border border-slate-300 px-2 py-1"
                />
                <span>Ω</span>
              </div>
            </div>
          ))}
        </div>
      </div>

      {/* German Decimal-Comma Keypad Modal */}
      {keypadTarget && activeKeypadNode && activeKeypadField && (
        <GermanKeypad
          label={`${activeKeypadNode.nummer} · ${activeKeypadField.label}`}
          unit={activeKeypadField.unit}
          initialValue={(activeKeypadNode.fields[activeKeypadField.key] as number | null) ?? null}
          initialQualifier={activeKeypadNode.qualifiers[activeKeypadField.key] ?? '='}
          showRIsoShortcuts={Boolean(activeKeypadField.isRIso)}
          onCancel={() => setKeypadTarget(null)}
          onConfirm={(val, qual, autoAdvance) => {
            setNodeField(activeKeypadNode.nodeId, activeKeypadField.key, val, qual);
            if (autoAdvance && keypadTarget.fieldIdx + 1 < MEAS_FIELDS.length) {
              setKeypadTarget({ nodeId: activeKeypadNode.nodeId, fieldIdx: keypadTarget.fieldIdx + 1 });
            } else {
              setKeypadTarget(null);
            }
          }}
        />
      )}
    </div>
  );
};
