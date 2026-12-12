import React, { useCallback, useEffect, useRef, useState } from 'react';
import { App } from './App';
import { OnboardingUnlock } from './components/OnboardingUnlock';
import { MediaContext, type MediaCapture, type MediaLink } from './media/MediaContext';
import {
  errorText,
  isAndroid,
  type AttachmentInfo,
  type BiometricStatus,
  type BridgeInstrumentDto,
  type BridgeOrderEntry,
  type LocalOrderEntry,
  type TabletBackend,
  type TabletStatus,
} from './backend/tabletBackend';
import { emptyRulePackage, rulePackageFromFormat12 } from './model/rulePackageAdapter';
import type { AttachmentMeta, InspectionOrderState, MeasuringInstrument, RulePackage } from './model/types';
import { SURVEY_TITLES } from './model/visualSurvey';
import { fromWorkingCopy, toWorkingCopy } from './model/workingCopy';

const INSPECTOR_KEY = 'pruef.inspector';
const SITE_TIMEOUT_KEY = 'pruef.siteTimeoutMinutes';

function fileToBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).replace(/^data:[^,]*,/, ''));
    reader.onerror = () => reject(reader.error ?? new Error('Datei konnte nicht gelesen werden'));
    reader.readAsDataURL(file);
  });
}

const TYPE_LABELS: Record<string, string> = {
  hauptpruefung: 'Prüfung',
  folgepruefung: 'Folgeprüfung',
  nachpruefung: 'Nachprüfung',
  ...SURVEY_TITLES,
};

function toInstrument(d: BridgeInstrumentDto): MeasuringInstrument {
  return {
    instrumentId: d.instrument_id,
    label: d.label,
    manufacturer: d.manufacturer ?? '',
    model: d.model ?? '',
    serialNumber: d.serial_number ?? '',
    calibrationValidUntil: d.calibration_valid_until ?? '',
    uncertaintyPercent: d.uncertainty_percent ?? undefined,
    active: true,
  };
}

function loadInspector(): { name: string; qualifikation: string } {
  try {
    const raw = window.localStorage.getItem(INSPECTOR_KEY);
    if (raw) return JSON.parse(raw);
  } catch {
    // ignore: no profile yet
  }
  return { name: '', qualifikation: '' };
}

/**
 * The real tablet app (inside Tauri): setup / unlock, order list from the bridge and local
 * working copies, then capture with every change saved encrypted by the Rust core.
 */
export const TabletRoot: React.FC<{ backend: TabletBackend; todayIso?: string }> = ({
  backend,
  todayIso = new Date().toISOString().slice(0, 10),
}) => {
  const [status, setStatus] = useState<TabletStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [siteTimeout, setSiteTimeoutState] = useState(() =>
    Number(window.localStorage.getItem(SITE_TIMEOUT_KEY) ?? 30) || 30,
  );
  const setSiteTimeout = (minutes: number) => {
    setSiteTimeoutState(minutes);
    window.localStorage.setItem(SITE_TIMEOUT_KEY, String(minutes));
  };
  const [biometric, setBiometric] = useState<BiometricStatus | null>(null);
  const lastActivity = useRef(Date.now());
  const [inspector, setInspector] = useState(loadInspector);
  const [bridgeOrders, setBridgeOrders] = useState<BridgeOrderEntry[]>([]);
  const [localOrders, setLocalOrders] = useState<LocalOrderEntry[]>([]);
  const [instruments, setInstruments] = useState<MeasuringInstrument[]>([]);
  const [current, setCurrent] = useState<{ order: InspectionOrderState; rulePackage: RulePackage } | null>(null);
  const lastSaved = useRef<string | null>(null);

  const run = useCallback(async <T,>(action: () => Promise<T>): Promise<T | undefined> => {
    setBusy(true);
    setError(null);
    try {
      return await action();
    } catch (e) {
      setError(errorText(e));
      return undefined;
    } finally {
      setBusy(false);
    }
  }, []);

  useEffect(() => {
    void run(async () => setStatus(await backend.status()));
  }, [backend, run]);

  // fingerprint state whenever the lock state changes; the log line tells the Android smoke
  // test (scripts/android-smoke-test.sh) that the UI, the Rust core and the native plugin answer
  useEffect(() => {
    if (!status) return;
    backend
      .biometricStatus()
      .then((b) => {
        setBiometric(b);
        console.info(`pruef-tablet: bereit (eingerichtet: ${status.configured}, Fingerabdruck verfügbar: ${b.available})`);
      })
      .catch((e) => {
        setBiometric(null);
        console.error(`pruef-tablet: Fingerabdruck-Status nicht abrufbar: ${errorText(e)}`);
      });
  }, [backend, status]);

  // lock after the site timeout without any touch or key press (Spec 4.2)
  useEffect(() => {
    if (!status?.unlocked) return;
    const touch = () => {
      lastActivity.current = Date.now();
    };
    touch();
    window.addEventListener('pointerdown', touch);
    window.addEventListener('keydown', touch);
    const timer = window.setInterval(() => {
      if (Date.now() - lastActivity.current > siteTimeout * 60_000) {
        void backend.lock().then(async () => setStatus(await backend.status()));
      }
    }, 15_000);
    return () => {
      window.removeEventListener('pointerdown', touch);
      window.removeEventListener('keydown', touch);
      window.clearInterval(timer);
    };
  }, [backend, status?.unlocked, siteTimeout]);

  const refreshLocal = useCallback(async () => {
    setLocalOrders(await backend.listLocalOrders());
  }, [backend]);

  useEffect(() => {
    if (status?.unlocked) {
      void run(refreshLocal);
    }
  }, [status?.unlocked, refreshLocal, run]);

  const saveInspector = (next: { name: string; qualifikation: string }) => {
    setInspector(next);
    window.localStorage.setItem(INSPECTOR_KEY, JSON.stringify(next));
  };

  const loadFromBridge = () =>
    run(async () => {
      // reference data first: rule package (stored for offline work) and instruments
      const ref = await backend.downloadReferenceData();
      setInstruments(ref.instruments.map(toInstrument));
      setBridgeOrders(await backend.listBridgeOrders());
      await refreshLocal();
    });

  const openOrder = async (order: InspectionOrderState) => {
    let rulePackage = emptyRulePackage();
    if (order.paketUuid) {
      const json = await backend.loadRulePackage(order.paketUuid);
      if (json) {
        rulePackage = rulePackageFromFormat12(json);
      } else {
        setError('Regelpaket dieses Auftrags ist noch nicht auf dem Tablet – bitte „Aufträge laden“ mit Verbindung.');
      }
    }
    lastSaved.current = toWorkingCopy(order);
    setCurrent({ order, rulePackage });
  };

  const takeOver = (orderId: string) =>
    run(async () => {
      if (!inspector.name.trim()) {
        throw new Error('Bitte zuerst Name und Qualifikation der Elektrofachkraft eintragen.');
      }
      const snapshot = await backend.reserveOrder(orderId);
      const order = fromWorkingCopy(snapshot, inspector);
      await backend.saveOrder(order.orderId, toWorkingCopy(order));
      await openOrder(order);
    });

  const continueLocal = (orderId: string) =>
    run(async () => {
      const json = await backend.loadOrder(orderId);
      if (!json) throw new Error('Auftrag nicht gefunden.');
      await openOrder(fromWorkingCopy(json, inspector));
    });

  const persist = useCallback(
    (order: InspectionOrderState) => {
      if (order.status === 'hochgeladen') return; // read-only after upload
      const json = toWorkingCopy(order);
      if (json === lastSaved.current) return;
      lastSaved.current = json;
      backend.saveOrder(order.orderId, json).catch((e) => setError(`Speichern fehlgeschlagen: ${errorText(e)}`));
    },
    [backend],
  );

  const mediaFor = useCallback(
    (orderId: string): MediaCapture => {
      const toMeta = async (pending: Promise<AttachmentInfo>, link: MediaLink): Promise<AttachmentMeta> => {
        const info = await pending;
        const preview = await backend.attachmentDataUrl(info.orderId, info.attachmentId).catch(() => undefined);
        return {
          attachmentId: info.attachmentId,
          orderId: info.orderId,
          nodeId: link.nodeId,
          defectId: link.defectId,
          checklistePunktId: link.checklistePunktId,
          kind: info.kind,
          fileName: info.fileName,
          mimeType: info.mimeType,
          sizeBytes: info.sizeBytes,
          sha256: info.sha256,
          titel: link.titel,
          thermografieLastzustand: link.thermografieLastzustand,
          previewDataUrl: preview,
          createdAt: info.createdAt,
        };
      };
      return {
        native: isAndroid(),
        capturePhoto: (link) => toMeta(backend.capturePhoto(orderId), link),
        importImage: (thermography, link) => toMeta(backend.importImage(orderId, thermography), link),
        importFile: async (file, kind, link) =>
          toMeta(
            backend.addAttachment(orderId, kind, file.name, file.type || 'image/jpeg', await fileToBase64(file)),
            link,
          ),
      };
    },
    [backend],
  );

  const lock = () =>
    run(async () => {
      await backend.lock();
      setStatus(await backend.status());
    });

  if (!status) {
    return (
      <div className="p-6 text-sm text-slate-600">
        {error ? <div className="rounded-lg bg-red-50 p-3 text-red-800">{error}</div> : 'Lade …'}
      </div>
    );
  }

  if (!status.configured || !status.unlocked) {
    return (
      <div>
        {error && (
          <div role="alert" className="mx-auto mt-4 max-w-xl rounded-xl bg-red-50 p-3 text-sm font-semibold text-red-800">
            {error}
          </div>
        )}
        <OnboardingUnlock
          isConfigured={status.configured}
          isLocked={!status.unlocked}
          biometricAllowed={Boolean(biometric?.available && biometric.allowedNow)}
          unuploadedCount={status.unuploadedOrderCount}
          siteTimeoutMinutes={siteTimeout}
          onChangeSiteTimeout={setSiteTimeout}
          onCompleteOnboarding={(qr, pw) => void run(async () => setStatus(await backend.setup(qr, pw)))}
          onUnlockMaster={(pw) => void run(async () => setStatus(await backend.unlock(pw)))}
          onUnlockBiometric={() => void run(async () => setStatus(await backend.unlockBiometric()))}
        />
      </div>
    );
  }

  if (current) {
    return (
      <>
        {error && (
          <div role="alert" className="bg-red-50 p-2 text-center text-xs font-semibold text-red-800">
            {error}
          </div>
        )}
        <MediaContext.Provider value={mediaFor(current.order.orderId)}>
        <App
          key={current.order.orderId}
          initialConfigured
          initialLocked={false}
          initialOrder={current.order}
          rulePackage={current.rulePackage}
          instruments={instruments}
          todayIso={todayIso}
          onOrderChange={persist}
          onLock={() => void lock()}
          onBack={() => {
            setCurrent(null);
            void run(refreshLocal);
          }}
          onIntermediateSync={async (order) => {
            await backend.saveOrder(order.orderId, toWorkingCopy(order));
            await backend.syncOrder(order.orderId);
          }}
          onFinalUpload={async (order) => {
            await backend.saveOrder(order.orderId, toWorkingCopy(order));
            return (await backend.uploadOrder(order.orderId)).outcome;
          }}
        />
        </MediaContext.Provider>
      </>
    );
  }

  return (
    <div className="mx-auto max-w-3xl space-y-4 p-4">
      <header className="flex items-center justify-between">
        <div>
          <h1 className="text-xl font-bold text-slate-900">Aufträge</h1>
          <div className="text-xs text-slate-500">
            Tablet {status.deviceId ?? '–'} · Bridge {status.bridgeHost ?? '–'}
          </div>
        </div>
        <button type="button" onClick={() => void lock()} className="rounded-lg bg-slate-200 px-3 py-1.5 text-xs font-bold">
          Sperren
        </button>
      </header>

      {error && (
        <div role="alert" className="rounded-xl bg-red-50 p-3 text-sm font-semibold text-red-800">
          {error}
        </div>
      )}

      {biometric?.available && (
        <section className="rounded-2xl bg-white p-4 shadow-sm">
          <h2 className="font-bold text-slate-900">Entsperren per Fingerabdruck</h2>
          <p className="mt-1 text-xs text-slate-600">
            Während einer Prüfsitzung entsperrt der Fingerabdruck die App. Nach einem App-Neustart oder
            mehr als 8 Stunden ist wieder das Masterpasswort nötig. Der Schlüssel liegt im Android-Keystore.
          </p>
          <button
            type="button"
            disabled={busy}
            onClick={() =>
              void run(async () => {
                const next = biometric.enabled ? await backend.disableBiometric() : await backend.enableBiometric();
                setBiometric({ ...biometric, ...next });
              })
            }
            className="mt-2 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-bold text-white disabled:opacity-50"
          >
            {biometric.enabled ? 'Fingerabdruck-Entsperren ausschalten' : 'Fingerabdruck-Entsperren einrichten'}
          </button>
        </section>
      )}

      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <h2 className="font-bold text-slate-900">Elektrofachkraft (dieses Tablet)</h2>
        <div className="mt-2 grid gap-2 sm:grid-cols-2">
          <label className="text-sm">
            Name
            <input
              aria-label="Name der Elektrofachkraft"
              value={inspector.name}
              onChange={(e) => saveInspector({ ...inspector, name: e.target.value })}
              className="mt-1 w-full rounded-lg border border-slate-300 p-2"
            />
          </label>
          <label className="text-sm">
            Qualifikation
            <input
              aria-label="Qualifikation"
              value={inspector.qualifikation}
              onChange={(e) => saveInspector({ ...inspector, qualifikation: e.target.value })}
              className="mt-1 w-full rounded-lg border border-slate-300 p-2"
            />
          </label>
        </div>
      </section>

      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <div className="flex items-center justify-between">
          <h2 className="font-bold text-slate-900">Angebotene Aufträge (Bridge)</h2>
          <button
            type="button"
            disabled={busy}
            onClick={() => void loadFromBridge()}
            className="rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-bold text-white disabled:opacity-50"
          >
            Aufträge laden
          </button>
        </div>
        {bridgeOrders.length === 0 ? (
          <p className="mt-2 text-sm text-slate-500">Keine Aufträge geladen.</p>
        ) : (
          <ul className="mt-2 divide-y">
            {bridgeOrders.map((o) => (
              <li key={o.orderId} className="flex items-center justify-between gap-2 py-2">
                <div>
                  <div className="font-semibold text-slate-900">
                    {o.titel ?? TYPE_LABELS[o.protokollTyp ?? ''] ?? o.protokollTyp ?? 'Auftrag'}
                  </div>
                  <div className="text-xs text-slate-500">{o.objektBezeichnung ?? o.orderId}</div>
                </div>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void takeOver(o.orderId)}
                  className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-bold text-white disabled:opacity-50"
                >
                  Übernehmen
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="rounded-2xl bg-white p-4 shadow-sm">
        <h2 className="font-bold text-slate-900">Auf diesem Tablet</h2>
        {localOrders.length === 0 ? (
          <p className="mt-2 text-sm text-slate-500">Keine Aufträge auf dem Tablet.</p>
        ) : (
          <ul className="mt-2 divide-y">
            {localOrders.map((o) => (
              <li key={o.order_id} className="flex items-center justify-between gap-2 py-2">
                <div className="text-sm">
                  <div className="font-mono text-xs">{o.order_id}</div>
                  <div className="text-xs text-slate-500">
                    {o.uploaded_at ? 'hochgeladen' : o.has_local_changes ? 'in Arbeit, nicht hochgeladen' : o.status}
                  </div>
                </div>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void continueLocal(o.order_id)}
                  className="rounded-lg bg-slate-700 px-3 py-1.5 text-xs font-bold text-white disabled:opacity-50"
                >
                  {o.uploaded_at ? 'Ansehen' : 'Weiterarbeiten'}
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
};
