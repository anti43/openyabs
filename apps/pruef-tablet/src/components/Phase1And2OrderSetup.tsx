import React, { useState } from 'react';
import type { InspectionOrderState, MeasuringInstrument, OldDefectStatus } from '../model/types';
import { isWithoutMeasurements } from '../model/visualSurvey';

export interface Phase1And2Props {
  order: InspectionOrderState;
  instruments: MeasuringInstrument[];
  todayIso: string;
  onUpdateOrder: (updater: (prev: InspectionOrderState) => InspectionOrderState) => void;
}

export const Phase1And2OrderSetup: React.FC<Phase1And2Props> = ({
  order,
  instruments,
  todayIso,
  onUpdateOrder,
}) => {
  const [showVefk, setShowVefk] = useState(Boolean(order.rollen.vefkName));
  const [showExInfo, setShowExInfo] = useState(false);

  const selectedInstrument = instruments.find(
    (i) => i.instrumentId === order.stickyDefaults.instrumentId,
  );
  const isSelectedCalExpired =
    selectedInstrument != null && selectedInstrument.calibrationValidUntil < todayIso;

  const isPraxis = (order.gebaeudetyp ?? '').toLowerCase().includes('praxis');
  const showMedGroups = order.pflichtabfrage.medizinischeBereicheVorhanden || isPraxis;

  const oldDefects = order.defects.filter((d) => Boolean(d.vorprotokollDefectId));

  const setOldDefectStatus = (defectId: string, status: OldDefectStatus) => {
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      defects: prev.defects.map((d) =>
        d.defectId === defectId ? { ...d, altmangelStatus: status } : d,
      ),
    }));
  };

  return (
    <div className="space-y-5">
      {/* Out-of-Scope notice */}
      <div className="rounded-xl border border-slate-300 bg-slate-50 p-3 text-xs text-slate-700">
        <strong>Abgrenzung:</strong> Prüfungen nach Klausel SK 3602 / VdS 2871, ortsveränderliche
        Betriebsmittel (VDE 0701/0702), Raumgruppe 2, ausgewiesene Ex-Bereiche und IT-Systeme werden
        nicht abgebildet.
      </div>

      {/* Follow-up 1-tap confirmation */}
      {order.protokollTyp === 'folgepruefung' && (
        <div className="rounded-2xl border-2 border-blue-200 bg-blue-50 p-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h3 className="font-bold text-blue-950">Folgeprüfung (Vorprotokoll {order.vorprotokollId})</h3>
              <p className="text-sm text-blue-900">
                Stammdaten, Anlagenstruktur und Pflichtabfragen wurden aus dem Vorprotokoll vorbelegt.
              </p>
            </div>
            <button
              type="button"
              onClick={() =>
                onUpdateOrder((p) => ({ ...p, stammdatenBestaetigt: true, hasLocalChanges: true }))
              }
              className={`rounded-xl px-4 py-2.5 text-sm font-bold ${
                order.stammdatenBestaetigt
                  ? 'bg-emerald-600 text-white'
                  : 'bg-brand-600 text-white'
              }`}
            >
              {order.stammdatenBestaetigt
                ? '✓ Stammdaten bestätigt'
                : 'Stammdaten unverändert bestätigen'}
            </button>
          </div>

          {oldDefects.length > 0 && (
            <div className="mt-3 space-y-2">
              <div className="text-xs font-bold uppercase tracking-wide text-blue-900">
                Offene Alt-Mängel aus Vorprotokoll
              </div>
              {oldDefects.map((d) => (
                <div
                  key={d.defectId}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-xl bg-white p-3 shadow-sm"
                >
                  <div>
                    <div className="font-semibold text-slate-900">{d.titel}</div>
                    <div className="text-xs text-slate-600">{d.ortText}</div>
                  </div>
                  <div className="flex gap-2">
                    <button
                      type="button"
                      onClick={() => setOldDefectStatus(d.defectId, 'behoben')}
                      className={`rounded-lg px-3 py-1.5 text-xs font-bold ${
                        d.altmangelStatus === 'behoben'
                          ? 'bg-emerald-600 text-white'
                          : 'bg-slate-100 text-slate-700'
                      }`}
                    >
                      Behoben
                    </button>
                    <button
                      type="button"
                      onClick={() => setOldDefectStatus(d.defectId, 'weiterhin_offen')}
                      className={`rounded-lg px-3 py-1.5 text-xs font-bold ${
                        d.altmangelStatus === 'weiterhin_offen'
                          ? 'bg-red-600 text-white'
                          : 'bg-slate-100 text-slate-700'
                      }`}
                    >
                      Weiterhin offen
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Phase 1: Object & Dates */}
      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <h2 className="text-lg font-bold text-slate-900">Phase 1 – Auftrag, Rollen &amp; Technik</h2>
        <div className="mt-3 grid gap-3 sm:grid-cols-2">
          <div>
            <div className="text-xs font-semibold text-slate-500">Objekt</div>
            <div className="font-semibold">{order.objektBezeichnung}</div>
            <div className="text-sm text-slate-600">{order.standortAdresse}</div>
          </div>
          <div className="grid grid-cols-2 gap-2">
            <label className="text-xs font-semibold text-slate-600">
              Prüfbeginn
              <input
                type="date"
                value={order.pruefbeginn}
                onChange={(e) =>
                  onUpdateOrder((p) => ({ ...p, pruefbeginn: e.target.value, hasLocalChanges: true }))
                }
                className="mt-1 w-full rounded-lg border border-slate-300 p-2 text-sm"
              />
            </label>
            <label className="text-xs font-semibold text-slate-600">
              Prüfende
              <input
                type="date"
                value={order.pruefende}
                onChange={(e) =>
                  onUpdateOrder((p) => ({ ...p, pruefende: e.target.value, hasLocalChanges: true }))
                }
                className="mt-1 w-full rounded-lg border border-slate-300 p-2 text-sm"
              />
            </label>
          </div>
        </div>

        {/* Roles without bureaucracy */}
        <div className="mt-4 space-y-2 border-t border-slate-200 pt-3">
          <div className="text-sm font-bold text-slate-800">Rollen (Vorbelegt)</div>
          <div className="grid gap-2 text-sm sm:grid-cols-2">
            <div>
              <span className="text-slate-500">Anlagenbetreiber:</span>{' '}
              <strong>{order.rollen.anlagenbetreiber}</strong>
            </div>
            <div>
              <span className="text-slate-500">Prüfer:</span>{' '}
              <strong>
                {order.rollen.prueferName} ({order.rollen.prueferQualifikation})
              </strong>
            </div>
          </div>

          <label className="flex items-start gap-2 rounded-xl bg-slate-50 p-2.5 text-sm">
            <input
              type="checkbox"
              checked={order.rollen.arbeitsverantwortlicherIstPruefer}
              onChange={(e) =>
                onUpdateOrder((p) => ({
                  ...p,
                  hasLocalChanges: true,
                  rollen: { ...p.rollen, arbeitsverantwortlicherIstPruefer: e.target.checked },
                }))
              }
              className="mt-1 h-4 w-4"
            />
            <span>Arbeitsverantwortlicher = Prüfer</span>
          </label>

          <label className="flex items-start gap-2 rounded-xl bg-slate-50 p-2.5 text-sm">
            <input
              type="checkbox"
              checked={order.rollen.anlagenverantwortungUebertragen}
              onChange={(e) =>
                onUpdateOrder((p) => ({
                  ...p,
                  hasLocalChanges: true,
                  rollen: { ...p.rollen, anlagenverantwortungUebertragen: e.target.checked },
                }))
              }
              className="mt-1 h-4 w-4"
            />
            <span>
              <strong>
                Anlagenverantwortung für die Dauer der Prüfung vom Betreiber an den Prüfer übertragen
              </strong>{' '}
              (wird im Bericht ausgewiesen; bei Abwahl ist eine fachlich geeignete Elektrofachkraft
              zu benennen).
            </span>
          </label>

          {!order.rollen.anlagenverantwortungUebertragen && (
            <div className="grid gap-2 rounded-xl border border-amber-300 bg-amber-50 p-3 sm:grid-cols-2">
              <label className="text-xs font-semibold text-amber-950">
                Benannter Anlagenverantwortlicher (Pflicht)
                <input
                  type="text"
                  value={order.rollen.anlagenverantwortlicherName ?? ''}
                  onChange={(e) =>
                    onUpdateOrder((p) => ({
                      ...p,
                      hasLocalChanges: true,
                      rollen: { ...p.rollen, anlagenverantwortlicherName: e.target.value },
                    }))
                  }
                  placeholder="Name der Elektrofachkraft"
                  className="mt-1 w-full rounded-lg border border-amber-400 bg-white p-2 text-sm"
                />
              </label>
              <label className="text-xs font-semibold text-amber-950">
                Qualifikation (Pflicht)
                <input
                  type="text"
                  value={order.rollen.anlagenverantwortlicherQualifikation ?? ''}
                  onChange={(e) =>
                    onUpdateOrder((p) => ({
                      ...p,
                      hasLocalChanges: true,
                      rollen: { ...p.rollen, anlagenverantwortlicherQualifikation: e.target.value },
                    }))
                  }
                  placeholder="z. B. Elektrofachkraft / Elektromeister"
                  className="mt-1 w-full rounded-lg border border-amber-400 bg-white p-2 text-sm"
                />
              </label>
            </div>
          )}

          <button
            type="button"
            onClick={() => setShowVefk((v) => !v)}
            className="text-xs font-semibold text-brand-600 underline"
          >
            {showVefk ? 'vEFK ausblenden' : '+ vEFK (optional) angeben'}
          </button>
          {showVefk && (
            <input
              type="text"
              value={order.rollen.vefkName ?? ''}
              onChange={(e) =>
                onUpdateOrder((p) => ({
                  ...p,
                  hasLocalChanges: true,
                  rollen: { ...p.rollen, vefkName: e.target.value },
                }))
              }
              placeholder="Name & Qualifikation der vEFK"
              className="w-full rounded-lg border border-slate-300 p-2 text-sm"
            />
          )}
        </div>

        {/* Technical basics: Errichtungsjahr & Netzsystem */}
        <div className="mt-4 grid gap-3 border-t border-slate-200 pt-3 sm:grid-cols-3">
          <div>
            <label className="block text-xs font-semibold text-slate-600" htmlFor="err-jahr">
              Errichtungsjahr (Objekt, vererbt)
            </label>
            <input
              id="err-jahr"
              type="number"
              value={order.errichtungsjahr ?? ''}
              onChange={(e) => {
                const yr = e.target.value ? Number(e.target.value) : null;
                onUpdateOrder((p) => ({
                  ...p,
                  errichtungsjahr: yr,
                  hasLocalChanges: true,
                  nodes: p.nodes.map((n) =>
                    n.ebene === 'objekt'
                      ? { ...n, fields: { ...n.fields, 'objekt.errichtungsjahr': yr } }
                      : n,
                  ),
                }));
              }}
              className="mt-1 w-full rounded-lg border border-slate-300 p-2 text-sm"
            />
            <label className="mt-1 flex items-center gap-1.5 text-xs text-slate-700">
              <input
                type="checkbox"
                checked={order.errichtungsjahrGeschaetzt}
                onChange={(e) =>
                  onUpdateOrder((p) => ({
                    ...p,
                    errichtungsjahrGeschaetzt: e.target.checked,
                    hasLocalChanges: true,
                  }))
                }
              />
              geschätzt – keine Bestandsunterlagen vorhanden
            </label>
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-600" htmlFor="netzsystem">
              Netzsystem (je Verteiler überschreibbar)
            </label>
            <select
              id="netzsystem"
              value={order.netzsystem}
              onChange={(e) => {
                const netz = e.target.value as InspectionOrderState['netzsystem'];
                onUpdateOrder((p) => ({
                  ...p,
                  netzsystem: netz,
                  hasLocalChanges: true,
                  nodes: p.nodes.map((n) =>
                    n.ebene === 'objekt'
                      ? { ...n, fields: { ...n.fields, 'objekt.netzsystem': netz } }
                      : n,
                  ),
                }));
              }}
              className="mt-1 w-full rounded-lg border border-slate-300 p-2 text-sm"
            >
              <option value="TN-S">TN-S</option>
              <option value="TN-C-S">TN-C-S</option>
              <option value="TN-C">TN-C</option>
              <option value="TT">TT</option>
              <option value="IT">IT (Out of Scope – Teilbaum ausschließen)</option>
            </select>
            {order.netzsystem === 'IT' && (
              <div className="mt-1 rounded bg-red-50 p-1.5 text-xs font-semibold text-red-700">
                IT-System: Teilbaum wird aus dem Prüfumfang ausgeschlossen!
              </div>
            )}
          </div>

          <div className="text-xs text-slate-700">
            <div className="font-semibold text-slate-600">Nennspannung / Frequenz</div>
            <div className="mt-1.5">
              {order.nennspannungGegenErde} V / {order.nennspannungAussenleiter} V ·{' '}
              {order.netzfrequenz} Hz
            </div>
          </div>
        </div>

        {/* Compact 2 Yes/No mandatory screening */}
        <div className="mt-4 space-y-3 border-t border-slate-200 pt-3">
          <div className="text-sm font-bold text-slate-800">Kompakte Pflichtabfrage</div>
          <div className="grid gap-3 sm:grid-cols-2">
            <div className="rounded-xl border border-slate-200 p-3">
              <div className="flex items-center justify-between">
                <span className="text-sm font-semibold">Medizinisch genutzte Bereiche?</span>
                <div className="flex gap-1">
                  <button
                    type="button"
                    onClick={() =>
                      onUpdateOrder((p) => ({
                        ...p,
                        hasLocalChanges: true,
                        pflichtabfrage: { ...p.pflichtabfrage, medizinischeBereicheVorhanden: false },
                      }))
                    }
                    className={`rounded-lg px-3 py-1 text-xs font-bold ${
                      !order.pflichtabfrage.medizinischeBereicheVorhanden
                        ? 'bg-slate-800 text-white'
                        : 'bg-slate-100 text-slate-700'
                    }`}
                  >
                    Nein
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      onUpdateOrder((p) => ({
                        ...p,
                        hasLocalChanges: true,
                        pflichtabfrage: { ...p.pflichtabfrage, medizinischeBereicheVorhanden: true },
                      }))
                    }
                    className={`rounded-lg px-3 py-1 text-xs font-bold ${
                      order.pflichtabfrage.medizinischeBereicheVorhanden
                        ? 'bg-brand-600 text-white'
                        : 'bg-slate-100 text-slate-700'
                    }`}
                  >
                    Ja
                  </button>
                </div>
              </div>
              {showMedGroups && (
                <div className="mt-2 rounded-lg bg-blue-50 p-2 text-xs text-blue-950">
                  Raumgruppen-Zuordnung (Gruppe 0 / Gruppe 1 / Gruppe 2) erfolgt je Bereich in
                  Phase 5 nach Betreiberangabe. <strong>Gruppe 2 wird automatisch ausgeschlossen.</strong>
                </div>
              )}
            </div>

            <div className="rounded-xl border border-slate-200 p-3">
              <div className="flex items-center justify-between gap-2">
                <span className="text-sm font-semibold">
                  Ausgewiesene Ex-Bereiche?{' '}
                  <button
                    type="button"
                    onClick={() => setShowExInfo((s) => !s)}
                    className="ml-1 inline-flex h-5 w-5 items-center justify-center rounded-full bg-slate-200 text-xs font-bold"
                    title="Praxis-Beispiele für Ex-Bereiche"
                  >
                    i
                  </button>
                </span>
                <div className="flex gap-1">
                  <button
                    type="button"
                    onClick={() =>
                      onUpdateOrder((p) => ({
                        ...p,
                        hasLocalChanges: true,
                        pflichtabfrage: { ...p.pflichtabfrage, exBereicheVorhanden: false },
                      }))
                    }
                    className={`rounded-lg px-3 py-1 text-xs font-bold ${
                      !order.pflichtabfrage.exBereicheVorhanden
                        ? 'bg-slate-800 text-white'
                        : 'bg-slate-100 text-slate-700'
                    }`}
                  >
                    Nein
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      onUpdateOrder((p) => ({
                        ...p,
                        hasLocalChanges: true,
                        pflichtabfrage: { ...p.pflichtabfrage, exBereicheVorhanden: true },
                      }))
                    }
                    className={`rounded-lg px-3 py-1 text-xs font-bold ${
                      order.pflichtabfrage.exBereicheVorhanden
                        ? 'bg-amber-600 text-white'
                        : 'bg-slate-100 text-slate-700'
                    }`}
                  >
                    Ja
                  </button>
                </div>
              </div>
              {showExInfo && (
                <div className="mt-2 rounded-lg bg-slate-100 p-2 text-xs text-slate-700">
                  Beispiele: Lackierkabinen, Tankstellen/Kraftstofflager, Mehl-/Holzstaubsilos,
                  Batterieladeräume mit Explosionsschutzdokument (Zone 0/1/2/20/21/22).
                </div>
              )}
            </div>
          </div>
        </div>
      </section>

      {/* Phase 2: Measuring Instruments (not for reports without measurements) */}
      {!isWithoutMeasurements(order) && (
        <section className="rounded-2xl bg-white p-4 shadow-sm">
          <h2 className="text-lg font-bold text-slate-900">Phase 2 – Messmittel</h2>
          <div className="mt-3 grid gap-2 sm:grid-cols-2">
            {instruments.map((inst) => {
              const expired = inst.calibrationValidUntil < todayIso;
              const selected = order.stickyDefaults.instrumentId === inst.instrumentId;
              return (
                <button
                  key={inst.instrumentId}
                  type="button"
                  onClick={() =>
                    onUpdateOrder((p) => ({
                      ...p,
                      hasLocalChanges: true,
                      stickyDefaults: { ...p.stickyDefaults, instrumentId: inst.instrumentId },
                    }))
                  }
                  className={`rounded-xl border-2 p-3 text-left ${
                    selected ? 'border-brand-600 bg-brand-50' : 'border-slate-200 bg-white'
                  }`}
                >
                  <div className="flex items-center justify-between">
                    <span className="font-bold text-slate-900">{inst.label}</span>
                    {selected && (
                      <span className="rounded bg-brand-600 px-2 py-0.5 text-xs font-bold text-white">
                        Standard aktiv
                      </span>
                    )}
                  </div>
                  <div className="text-xs text-slate-600">
                    {inst.manufacturer} {inst.model} · SN {inst.serialNumber}
                  </div>
                  <div
                    className={`mt-1 text-xs font-semibold ${
                      expired ? 'text-red-700' : 'text-emerald-700'
                    }`}
                  >
                    Kalibrierung gültig bis: {inst.calibrationValidUntil}
                    {expired ? ' — ABGELAUFEN!' : ''}
                  </div>
                </button>
              );
            })}
          </div>

          {isSelectedCalExpired && (
            <div className="mt-3 rounded-xl border border-red-300 bg-red-50 p-3 text-sm font-semibold text-red-800">
              Warnung: Kalibrierung des gewählten Messgeräts ist abgelaufen (
              {selectedInstrument?.calibrationValidUntil}). Die Finalisierung wird in yabs gesperrt,
              sofern keine dokumentierte Ausnahme freigegeben wird.
            </div>
          )}
        </section>
      )}
    </div>
  );
};
