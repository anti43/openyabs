import React, { useState } from 'react';
import { useMedia, type MediaLink } from '../media/MediaContext';
import type { AttachmentMeta } from '../model/types';
import type {
  ChecklistGroupDef,
  ChecklistStatus,
  InspectionOrderState,
  RulePackage,
} from '../model/types';

const NP_STANDARD_REASONS = [
  'Laufender Betrieb / EDV/Server nicht abschaltbar',
  'SPD / Elektronik fest angeschlossen',
  'Nicht zugänglich',
  'Verplombter VNB-Bereich',
];

export interface ChecklistPhaseProps {
  phase: 'arbeitsvorbereitung' | 'besichtigen' | 'erproben';
  title: string;
  order: InspectionOrderState;
  rulePackage: RulePackage;
  onUpdateOrder: (updater: (prev: InspectionOrderState) => InspectionOrderState) => void;
}

export const ChecklistPhase: React.FC<ChecklistPhaseProps> = ({
  phase,
  title,
  order,
  rulePackage,
  onUpdateOrder,
}) => {
  const [selectedNodeId, setSelectedNodeId] = useState<string>(order.nodes[0]?.nodeId ?? '');
  const [thermoLoadNote, setThermoLoadNote] = useState('');

  const groups: ChecklistGroupDef[] = (rulePackage.checklisten ?? []).filter(
    (g) => g.phase === phase,
  );
  const selectedNode = order.nodes.find((n) => n.nodeId === selectedNodeId) ?? order.nodes[0];

  const getAnswer = (nodeId: string, checklisteId: string, punktId: string) =>
    order.checklistAnswers.find(
      (a) => a.nodeId === nodeId && a.checklisteId === checklisteId && a.punktId === punktId,
    );

  const setStatus = (
    nodeId: string,
    checklisteId: string,
    punktId: string,
    status: ChecklistStatus,
    begruendung?: string,
  ) => {
    const now = new Date().toISOString();
    onUpdateOrder((prev) => {
      const idx = prev.checklistAnswers.findIndex(
        (a) => a.nodeId === nodeId && a.checklisteId === checklisteId && a.punktId === punktId,
      );
      const next = [...prev.checklistAnswers];
      if (idx >= 0) {
        next[idx] = {
          ...next[idx],
          status,
          begruendung: begruendung !== undefined ? begruendung : next[idx].begruendung,
          updatedAt: now,
        };
      } else {
        next.push({
          answerId: `ans-${nodeId}-${punktId}`,
          nodeId,
          checklisteId,
          punktId,
          status,
          begruendung,
          updatedAt: now,
        });
      }
      return { ...prev, checklistAnswers: next, hasLocalChanges: true };
    });
  };

  const markGroupAllIo = (nodeId: string, group: ChecklistGroupDef) => {
    const now = new Date().toISOString();
    onUpdateOrder((prev) => {
      const next = [...prev.checklistAnswers];
      for (const p of group.punkte) {
        const idx = next.findIndex(
          (a) => a.nodeId === nodeId && a.checklisteId === group.id && a.punktId === p.id,
        );
        if (idx < 0) {
          next.push({
            answerId: `ans-${nodeId}-${p.id}`,
            nodeId,
            checklisteId: group.id,
            punktId: p.id,
            status: 'io',
            updatedAt: now,
          });
        } else if (next[idx].status === 'offen') {
          next[idx] = { ...next[idx], status: 'io', updatedAt: now };
        }
      }
      return { ...prev, checklistAnswers: next, hasLocalChanges: true };
    });
  };

  const promoteToDefect = (nodeId: string, punktId: string, punktText: string) => {
    const node = order.nodes.find((n) => n.nodeId === nodeId);
    const ort = node ? `${node.ebene.toUpperCase()} ${node.nummer} ${node.bezeichnung}`.trim() : '';
    const relatedAtts = order.attachments
      .filter((a) => a.checklistePunktId === punktId && a.nodeId === nodeId)
      .map((a) => a.attachmentId);

    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      defects: [
        ...prev.defects,
        {
          defectId: `def-${Date.now()}`,
          nodeId,
          checklistePunktId: punktId,
          altmangelStatus: 'neu',
          titel: punktText,
          beschreibung: `Festgestellt bei Besichtigung/Erprobung (${punktText})`,
          ortText: ort,
          klasseVorschlagTablet: 'erheblich',
          erzeugtGefahrenhinweis: false,
          attachmentIds: relatedAtts,
          createdAt: new Date().toISOString(),
        },
      ],
    }));
  };

  const media = useMedia();
  const [mediaError, setMediaError] = useState<string | null>(null);

  const addAttachment = (meta: AttachmentMeta) =>
    onUpdateOrder((prev) => ({ ...prev, hasLocalChanges: true, attachments: [...prev.attachments, meta] }));

  const mediaLink = (isThermography: boolean, punktId?: string): MediaLink | null =>
    selectedNode
      ? {
          nodeId: selectedNode.nodeId,
          checklistePunktId: punktId,
          titel: isThermography ? `Thermografie (${selectedNode.bezeichnung})` : `Foto (${selectedNode.bezeichnung})`,
          thermografieLastzustand: isThermography ? thermoLoadNote || 'Normalbetrieb' : undefined,
        }
      : null;

  /** real app: stored encrypted by the Rust core; errors (e.g. cancelled) are shown */
  const viaMedia = (action: Promise<AttachmentMeta>) => {
    setMediaError(null);
    action.then(addAttachment).catch((e) => setMediaError(String(e)));
  };

  const handlePhotoAttach = (
    file: File | null,
    isThermography: boolean,
    punktId?: string,
  ) => {
    if (!file || !selectedNode) return;
    if (media) {
      viaMedia(media.importFile(file, isThermography ? 'thermography' : 'photo', mediaLink(isThermography, punktId)!));
      return;
    }
    const attId = `att-${Date.now()}-${Math.random().toString(16).slice(2, 6)}`;
    onUpdateOrder((prev) => ({
      ...prev,
      hasLocalChanges: true,
      attachments: [
        ...prev.attachments,
        {
          attachmentId: attId,
          orderId: prev.orderId,
          nodeId: selectedNode.nodeId,
          checklistePunktId: punktId,
          kind: isThermography ? 'thermography' : 'photo',
          fileName: file.name,
          mimeType: file.type || 'image/jpeg',
          sizeBytes: file.size,
          sha256: 'pending-rust-vault',
          titel: isThermography ? `Thermografie (${selectedNode.bezeichnung})` : `Foto (${selectedNode.bezeichnung})`,
          thermografieLastzustand: isThermography ? thermoLoadNote || 'Normalbetrieb' : undefined,
          createdAt: new Date().toISOString(),
        },
      ],
    }));
  };

  // Phase 6 summary of RCD/RCBO/AFDD test buttons from plant tree
  const rcdTestSummary =
    phase === 'erproben'
      ? order.nodes.filter((n) => n.ebene === 'rcd' || n.istRcbo || Boolean(n.fields['stromkreis.hat_afdd']))
      : [];

  return (
    <div className="space-y-4">
      <div className="rounded-2xl bg-white p-4 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-lg font-bold text-slate-900">{title}</h2>
          <select
            aria-label="Anlagenknoten auswählen"
            value={selectedNode?.nodeId ?? ''}
            onChange={(e) => setSelectedNodeId(e.target.value)}
            className="rounded-xl border border-slate-300 px-3 py-2 text-sm font-medium"
          >
            {order.nodes
              .filter((n) => n.ebene === 'objekt' || n.ebene === 'bereich' || n.ebene === 'verteiler')
              .map((n) => (
                <option key={n.nodeId} value={n.nodeId}>
                  [{n.ebene.toUpperCase()}] {n.nummer} {n.bezeichnung}
                </option>
              ))}
          </select>
        </div>

        {/* Photo & Thermography attachment directly on Objekt / Bereich / Verteiler */}
        {phase === 'besichtigen' && selectedNode && (
          <div className="mt-3 flex flex-wrap items-center gap-2 rounded-xl bg-slate-50 p-3">
            {media?.native && (
              <>
                <button
                  type="button"
                  onClick={() => viaMedia(media.capturePhoto(mediaLink(false)!))}
                  className="rounded-lg bg-brand-600 px-3 py-2 text-xs font-bold text-white"
                >
                  Foto aufnehmen
                </button>
                <button
                  type="button"
                  onClick={() => viaMedia(media.importImage(true, mediaLink(true)!))}
                  className="rounded-lg bg-orange-600 px-3 py-2 text-xs font-bold text-white"
                >
                  Thermografie aus Galerie
                </button>
              </>
            )}
            <label className="cursor-pointer rounded-lg bg-brand-600 px-3 py-2 text-xs font-bold text-white">
              Kamera / Foto an {selectedNode.bezeichnung}
              <input
                type="file"
                accept="image/*"
                className="hidden"
                onChange={(e) => handlePhotoAttach(e.target.files?.[0] ?? null, false)}
              />
            </label>
            <input
              type="text"
              value={thermoLoadNote}
              onChange={(e) => setThermoLoadNote(e.target.value)}
              placeholder="Thermografie Lastzustand (z. B. 80 % Last)"
              className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs"
            />
            <label className="cursor-pointer rounded-lg bg-orange-600 px-3 py-2 text-xs font-bold text-white">
              Thermografie / Galerie importieren
              <input
                type="file"
                accept="image/*"
                className="hidden"
                onChange={(e) => handlePhotoAttach(e.target.files?.[0] ?? null, true)}
              />
            </label>
            {mediaError && (
              <span role="alert" className="text-xs font-semibold text-red-700">
                {mediaError}
              </span>
            )}
            <span className="text-xs text-slate-600">
              Anhänge an diesem Knoten:{' '}
              <strong>
                {order.attachments.filter((a) => a.nodeId === selectedNode.nodeId).length}
              </strong>
            </span>
          </div>
        )}
      </div>

      {groups.map((group) => (
        <div key={group.id} className="rounded-2xl bg-white p-4 shadow-sm">
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
            <div>
              <h3 className="font-bold text-slate-900">{group.titel}</h3>
              <div className="text-xs text-slate-500">Ebene: {group.ebene}</div>
            </div>
            {selectedNode && (
              <button
                type="button"
                onClick={() => markGroupAllIo(selectedNode.nodeId, group)}
                className="rounded-xl bg-emerald-100 px-3 py-2 text-xs font-bold text-emerald-900 hover:bg-emerald-200"
              >
                Alle offenen Punkte dieser Gruppe = i.O.
              </button>
            )}
          </div>

          <div className="divide-y divide-slate-100">
            {group.punkte.map((p) => {
              const nodeId = selectedNode?.nodeId ?? 'obj-1';
              const ans = getAnswer(nodeId, group.id, p.id);
              const st = ans?.status ?? 'offen';
              return (
                <div key={p.id} className="py-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="text-sm font-medium text-slate-900">
                      {p.nummer ? <span className="mr-1.5 font-mono text-xs text-slate-500">{p.nummer}</span> : null}
                      {p.text}
                    </div>
                    <div className="flex gap-1.5">
                      {(
                        [
                          ['io', 'i.O.', 'bg-emerald-600'],
                          ['mangel', 'Mangel', 'bg-red-600'],
                          ['nz', 'n.z.', 'bg-slate-600'],
                          ['np', 'n.p.', 'bg-amber-600'],
                        ] as [ChecklistStatus, string, string][]
                      ).map(([code, lbl, activeCls]) => (
                        <button
                          key={code}
                          type="button"
                          onClick={() => setStatus(nodeId, group.id, p.id, code)}
                          className={`rounded-lg px-3 py-1.5 text-xs font-bold ${
                            st === code ? `${activeCls} text-white` : 'bg-slate-100 text-slate-700'
                          }`}
                        >
                          {lbl}
                        </button>
                      ))}
                    </div>
                  </div>

                  {st === 'np' && (
                    <div className="mt-2 rounded-xl bg-amber-50 p-2.5">
                      <div className="mb-1.5 text-xs font-semibold text-amber-950">
                        Pflichtbegründung für n.p. (1-Tipp-Standardbegründungen):
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {NP_STANDARD_REASONS.map((r) => (
                          <button
                            key={r}
                            type="button"
                            onClick={() => setStatus(nodeId, group.id, p.id, 'np', r)}
                            className={`rounded-lg px-2.5 py-1 text-xs ${
                              ans?.begruendung === r
                                ? 'bg-amber-600 font-bold text-white'
                                : 'bg-white text-amber-950 border border-amber-300'
                            }`}
                          >
                            {r}
                          </button>
                        ))}
                      </div>
                      <input
                        type="text"
                        value={ans?.begruendung ?? ''}
                        onChange={(e) => setStatus(nodeId, group.id, p.id, 'np', e.target.value)}
                        placeholder="Individuelle Begründung …"
                        className="mt-2 w-full rounded-lg border border-amber-300 bg-white px-2.5 py-1.5 text-xs"
                      />
                    </div>
                  )}

                  {st === 'mangel' && (
                    <div className="mt-2 flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => promoteToDefect(nodeId, p.id, p.text)}
                        className="rounded-lg bg-red-100 px-3 py-1.5 text-xs font-bold text-red-900 hover:bg-red-200"
                      >
                        1-Tipp: Mangel in Mängelliste übernehmen
                      </button>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </div>
      ))}

      {phase === 'erproben' && rcdTestSummary.length > 0 && (
        <div className="rounded-2xl bg-white p-4 shadow-sm">
          <h3 className="font-bold text-slate-900">
            Übersicht Prüftasten-Tests (RCD / RCBO / AFDD)
          </h3>
          <div className="mt-2 divide-y divide-slate-100 text-sm">
            {rcdTestSummary.map((n) => {
              const ok = Boolean(n.fields['rcd.prueftaste_io']);
              return (
                <div key={n.nodeId} className="flex items-center justify-between py-2">
                  <span>
                    <strong>{n.nummer}</strong> {n.bezeichnung}{' '}
                    <span className="text-xs text-slate-500">
                      ({n.istRcbo ? 'RCBO' : n.ebene.toUpperCase()})
                    </span>
                  </span>
                  <span
                    className={`rounded-lg px-2.5 py-1 text-xs font-bold ${
                      ok ? 'bg-emerald-100 text-emerald-800' : 'bg-amber-100 text-amber-800'
                    }`}
                  >
                    {ok ? 'Prüftaste i.O.' : 'Noch offen'}
                  </span>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
};
