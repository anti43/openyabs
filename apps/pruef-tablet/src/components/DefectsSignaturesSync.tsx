import React, { useState } from 'react';
import { useMedia } from '../media/MediaContext';
import type { AttachmentMeta, DefectRecord, InspectionOrderState, RulePackage } from '../model/types';

export const VORAB_HAZARD_BANNER =
  'Vorab-Gefahrenmeldung – archiviertes Original folgt als PDF/A aus dem Prüfberichtssystem';

export interface DefectsSignaturesSyncProps {
  order: InspectionOrderState;
  rulePackage: RulePackage;
  unuploadedCount: number;
  onUpdateOrder: (updater: (prev: InspectionOrderState) => InspectionOrderState) => void;
  onIntermediateSync: () => void;
  onFinalChunkedUpload: () => void;
  onShareVorabHazardPdf: (defect: DefectRecord) => void;
}

export const DefectsSignaturesSync: React.FC<DefectsSignaturesSyncProps> = ({
  order,
  rulePackage,
  unuploadedCount,
  onUpdateOrder,
  onIntermediateSync,
  onFinalChunkedUpload,
  onShareVorabHazardPdf,
}) => {
  const [newTitle, setNewTitle] = useState('');
  const [newLocation, setNewLocation] = useState('');
  const [newHazard, setNewHazard] = useState(false);
  const [operatorAbsentReason, setOperatorAbsentReason] = useState(
    'Betreiber nicht vor Ort – elektronische Übermittlung vereinbart',
  );
  const [syncMessage, setSyncMessage] = useState<string | null>(null);
  const media = useMedia();
  const [photoError, setPhotoError] = useState<string | null>(null);

  /** photo of a defect: stored encrypted by the Rust core and embedded in the report */
  const addDefectPhoto = (d: DefectRecord, action: (titel: string) => Promise<AttachmentMeta>) => {
    setPhotoError(null);
    action(`Foto zum Mangel: ${d.titel}`)
      .then((meta) =>
        onUpdateOrder((p) => ({
          ...p,
          hasLocalChanges: true,
          attachments: [...p.attachments, meta],
          defects: p.defects.map((x) =>
            x.defectId === d.defectId ? { ...x, attachmentIds: [...x.attachmentIds, meta.attachmentId] } : x,
          ),
        })),
      )
      .catch((e) => setPhotoError(String(e)));
  };

  const addDefect = () => {
    if (!newTitle.trim()) return;
    const def: DefectRecord = {
      defectId: `def-${Date.now()}`,
      altmangelStatus: 'neu',
      titel: newTitle.trim(),
      beschreibung: newTitle.trim(),
      ortText: newLocation.trim() || order.objektBezeichnung,
      klasseVorschlagTablet: newHazard ? 'gefahr' : 'erheblich',
      erzeugtGefahrenhinweis: newHazard,
      gefahrenhinweis: newHazard
        ? {
            sofortmassnahme: 'Betroffenen Anlagenteil unverzüglich freischalten und gegen Wiedereinschalten sichern.',
            betreiberInformiertArt: 'unterschrift_vor_ort',
            zeitpunkt: new Date().toISOString(),
          }
        : undefined,
      attachmentIds: [],
      createdAt: new Date().toISOString(),
    };
    onUpdateOrder((p) => ({
      ...p,
      hasLocalChanges: true,
      defects: [...p.defects, def],
    }));
    setNewTitle('');
    setNewLocation('');
    setNewHazard(false);
  };

  const signRole = (rolle: 'pruefer' | 'betreiber', absent: boolean) => {
    const now = new Date().toISOString();
    onUpdateOrder((p) => ({
      ...p,
      hasLocalChanges: true,
      signatures: [
        ...p.signatures.filter((s) => s.rolle !== rolle),
        {
          signatureId: `sig-${rolle}-${Date.now()}`,
          rolle,
          signerName:
            rolle === 'pruefer' ? p.rollen.prueferName : p.rollen.anlagenbetreiber,
          signedAt: now,
          ort: p.standortAdresse,
          abwesendOderVerweigert: absent,
          grund: absent ? operatorAbsentReason : undefined,
          contentSha256: 'tablet-preview-hash',
        },
      ],
    }));
  };

  const prueferSigned = order.signatures.some((s) => s.rolle === 'pruefer');
  const betreiberSig = order.signatures.find((s) => s.rolle === 'betreiber');

  return (
    <div className="space-y-5">
      {/* Defects & Gefahrenhinweis vor Ort */}
      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <h2 className="text-lg font-bold text-slate-900">Mängel &amp; Gefahrenhinweis vor Ort</h2>
        <div className="mt-3 grid gap-2 sm:grid-cols-3">
          <input
            type="text"
            value={newTitle}
            onChange={(e) => setNewTitle(e.target.value)}
            placeholder="Mangel-Titel / Beschreibung"
            className="rounded-xl border border-slate-300 p-2.5 text-sm"
          />
          <input
            type="text"
            value={newLocation}
            onChange={(e) => setNewLocation(e.target.value)}
            placeholder="Ort / Anlagenknoten"
            className="rounded-xl border border-slate-300 p-2.5 text-sm"
          />
          <div className="flex items-center justify-between gap-2">
            <label className="flex items-center gap-1.5 text-xs font-bold text-red-700">
              <input
                type="checkbox"
                checked={newHazard}
                onChange={(e) => setNewHazard(e.target.checked)}
              />
              Akute Gefahr
            </label>
            <button
              type="button"
              onClick={addDefect}
              className="rounded-xl bg-brand-600 px-4 py-2.5 text-xs font-bold text-white"
            >
              + Mangel
            </button>
          </div>
        </div>

        {photoError && (
          <div role="alert" className="mt-2 text-xs font-semibold text-red-700">
            {photoError}
          </div>
        )}
        <div className="mt-3 space-y-3">
          {order.defects.map((d) => (
            <div
              key={d.defectId}
              className={`rounded-xl border p-3 ${
                d.erzeugtGefahrenhinweis
                  ? 'border-red-400 bg-red-50'
                  : 'border-slate-200 bg-slate-50'
              }`}
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <div className="font-bold text-slate-900">{d.titel}</div>
                  <div className="text-xs text-slate-600">
                    Ort: {d.ortText} · Vorschlag Klasse: <strong>{d.klasseVorschlagTablet}</strong>{' '}
                    (endgültige Klassifizierung erfolgt in yabs)
                  </div>
                </div>
                {media && (
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-slate-600">Fotos: {d.attachmentIds.length}</span>
                    {media.native ? (
                      <button
                        type="button"
                        onClick={() =>
                          addDefectPhoto(d, (titel) => media.capturePhoto({ defectId: d.defectId, nodeId: d.nodeId, titel }))
                        }
                        className="rounded-lg bg-slate-800 px-3 py-1.5 text-xs font-bold text-white"
                      >
                        Foto zum Mangel
                      </button>
                    ) : (
                      <label className="cursor-pointer rounded-lg bg-slate-800 px-3 py-1.5 text-xs font-bold text-white">
                        Foto zum Mangel
                        <input
                          type="file"
                          accept="image/*"
                          aria-label={`Foto zum Mangel ${d.titel}`}
                          className="hidden"
                          onChange={(e) => {
                            const file = e.target.files?.[0];
                            if (file) {
                              addDefectPhoto(d, (titel) =>
                                media.importFile(file, 'photo', { defectId: d.defectId, nodeId: d.nodeId, titel }),
                              );
                            }
                          }}
                        />
                      </label>
                    )}
                  </div>
                )}
              </div>

              {d.erzeugtGefahrenhinweis && (
                <div className="mt-2 space-y-2 rounded-xl border border-red-300 bg-white p-3">
                  <div className="text-xs font-bold text-red-800">{VORAB_HAZARD_BANNER}</div>
                  {rulePackage.gefahrenhinweis_blatt && (
                    <div className="text-xs text-slate-700">
                      {rulePackage.gefahrenhinweis_blatt.einleitung}
                    </div>
                  )}
                  <div className="flex flex-wrap items-center gap-2">
                    <select
                      aria-label="Kenntnisnahme Betreiber"
                      value={d.gefahrenhinweis?.betreiberInformiertArt ?? 'unterschrift_vor_ort'}
                      onChange={(e) => {
                        const mode = e.target.value as
                          | 'unterschrift_vor_ort'
                          | 'abwesend_telefon_email'
                          | 'verweigert_telefon_email';
                        onUpdateOrder((p) => ({
                          ...p,
                          hasLocalChanges: true,
                          defects: p.defects.map((x) =>
                            x.defectId === d.defectId
                              ? {
                                  ...x,
                                  gefahrenhinweis: {
                                    sofortmassnahme:
                                      x.gefahrenhinweis?.sofortmassnahme ?? 'Freischalten',
                                    ...x.gefahrenhinweis,
                                    betreiberInformiertArt: mode,
                                  },
                                }
                              : x,
                          ),
                        }));
                      }}
                      className="rounded-lg border border-red-300 px-2.5 py-1.5 text-xs"
                    >
                      <option value="unterschrift_vor_ort">Betreiber zeichnet vor Ort gegen</option>
                      <option value="abwesend_telefon_email">
                        Betreiber nicht vor Ort – Information telefonisch/per E-Mail dokumentiert
                      </option>
                      <option value="verweigert_telefon_email">
                        Unterschrift verweigert – Information telefonisch/per E-Mail dokumentiert
                      </option>
                    </select>
                    <button
                      type="button"
                      onClick={() => onShareVorabHazardPdf(d)}
                      className="rounded-lg bg-red-700 px-3 py-1.5 text-xs font-bold text-white"
                    >
                      Vorab-Gefahrenmeldung (PDF) teilen
                    </button>
                  </div>
                </div>
              )}
            </div>
          ))}
        </div>
      </section>

      {/* Signatures */}
      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <h2 className="text-lg font-bold text-slate-900">Unterschriften</h2>
        <p className="mt-1 text-xs text-slate-600">
          Hinweis: Es handelt sich um eine einfache elektronische Signatur zur Dokumentation der
          Prüfung bzw. Kenntnisnahme. Die verbindliche Protokoll-Finalisierung erfolgt lokal in openYabs.
        </p>

        <div className="mt-3 grid gap-3 sm:grid-cols-2">
          <div className="rounded-xl border border-slate-200 p-3">
            <div className="font-bold text-slate-900">Prüfer (Pflicht)</div>
            <div className="text-xs text-slate-600">{order.rollen.prueferName}</div>
            <button
              type="button"
              onClick={() => signRole('pruefer', false)}
              className={`mt-2 w-full rounded-xl py-2.5 text-sm font-bold ${
                prueferSigned ? 'bg-emerald-600 text-white' : 'bg-brand-600 text-white'
              }`}
            >
              {prueferSigned ? '✓ Prüfer unterschrieben' : 'Prüfer-Unterschrift erfassen'}
            </button>
          </div>

          <div className="rounded-xl border border-slate-200 p-3">
            <div className="font-bold text-slate-900">Kenntnisnahme Betreiber (Optional)</div>
            <div className="text-xs text-slate-600">{order.rollen.anlagenbetreiber}</div>
            <div className="mt-2 flex gap-2">
              <button
                type="button"
                onClick={() => signRole('betreiber', false)}
                className="flex-1 rounded-xl bg-slate-800 py-2 text-xs font-bold text-white"
              >
                Vor Ort unterschrieben
              </button>
              <button
                type="button"
                onClick={() => signRole('betreiber', true)}
                className="flex-1 rounded-xl bg-amber-100 py-2 text-xs font-bold text-amber-950"
              >
                Nicht vor Ort / Verweigert
              </button>
            </div>
            <input
              type="text"
              value={operatorAbsentReason}
              onChange={(e) => setOperatorAbsentReason(e.target.value)}
              className="mt-2 w-full rounded-lg border border-slate-300 px-2 py-1 text-xs"
            />
            {betreiberSig && (
              <div className="mt-1 text-xs font-semibold text-emerald-700">
                Dokumentiert:{' '}
                {betreiberSig.abwesendOderVerweigert
                  ? betreiberSig.grund
                  : `Unterschrieben am ${betreiberSig.signedAt.slice(0, 16)}`}
              </div>
            )}
          </div>
        </div>
      </section>

      {/* Sync & Resumable Chunked Upload */}
      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <h2 className="text-lg font-bold text-slate-900">Synchronisation &amp; Upload zur Bridge</h2>
        <div className="mt-1 text-xs text-slate-600">
          Noch nicht final hochgeladene Aufträge auf diesem Tablet: <strong>{unuploadedCount}</strong>
          {order.lastIntermediateSyncAt
            ? ` · Letzter Zwischen-Sync: ${order.lastIntermediateSyncAt.slice(0, 19)}`
            : ''}
        </div>
        <div className="mt-3 flex flex-wrap gap-3">
          <button
            type="button"
            onClick={() => {
              onIntermediateSync();
              setSyncMessage('Zwischen-Sync (idempotent) erfolgreich gespeichert – Auftrag bleibt reserviert.');
            }}
            className="rounded-xl bg-slate-800 px-4 py-3 text-sm font-bold text-white"
          >
            Zwischen-Sync (Sicherung bei mehrtägiger Prüfung)
          </button>
          <button
            type="button"
            disabled={!prueferSigned}
            onClick={() => {
              onFinalChunkedUpload();
              setSyncMessage('Fortsetzbarer Chunk-Upload & Manifest an Remote-Bridge übermittelt.');
            }}
            className="rounded-xl bg-emerald-600 px-4 py-3 text-sm font-bold text-white disabled:opacity-50"
          >
            Erfassung abschließen &amp; hochladen (Chunk-Upload)
          </button>
        </div>
        {syncMessage && (
          <div className="mt-3 rounded-xl bg-emerald-50 p-3 text-xs font-semibold text-emerald-900">
            {syncMessage}
          </div>
        )}
      </section>
    </div>
  );
};
