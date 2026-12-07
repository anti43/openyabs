import React, { useEffect, useState } from 'react';
import type { DefectRecord, InspectionOrderState, MeasuringInstrument, RulePackage } from './model/types';
import { ChecklistPhase } from './components/ChecklistPhase';
import { DefectsSignaturesSync } from './components/DefectsSignaturesSync';
import { OnboardingUnlock } from './components/OnboardingUnlock';
import { Phase1And2OrderSetup } from './components/Phase1And2OrderSetup';
import { Phase5Measurement } from './components/Phase5Measurement';
import { createInitialOrder, DEMO_INSTRUMENTS, SYNTHETIC_RULE_PACKAGE } from './data/demoBootstrap';
import { SURVEY_NOTICE, surveyTitle } from './model/visualSurvey';

type TabKey = 'phase12' | 'phase3' | 'phase4' | 'phase5' | 'phase6' | 'finish';

export interface AppProps {
  initialConfigured?: boolean;
  initialLocked?: boolean;
  initialOrder?: InspectionOrderState;
  rulePackage?: RulePackage;
  instruments?: MeasuringInstrument[];
  todayIso?: string;
  /**
   * Real-app hooks (TabletRoot, Rust core). Without them the app runs on demo data with
   * in-memory state, as in the browser and the UI tests.
   */
  onOrderChange?: (order: InspectionOrderState) => void;
  onLock?: () => void;
  onBack?: () => void;
  onIntermediateSync?: (order: InspectionOrderState) => Promise<void>;
  /** @returns 'hochgeladen' or 'konflikt' */
  onFinalUpload?: (order: InspectionOrderState) => Promise<'hochgeladen' | 'konflikt'>;
}

export const App: React.FC<AppProps> = ({
  initialConfigured = true,
  initialLocked = false,
  initialOrder,
  rulePackage = SYNTHETIC_RULE_PACKAGE,
  instruments = DEMO_INSTRUMENTS,
  todayIso = '2026-12-04',
  onOrderChange,
  onLock,
  onBack,
  onIntermediateSync,
  onFinalUpload,
}) => {
  const [configured, setConfigured] = useState(initialConfigured);
  const [locked, setLocked] = useState(initialLocked);
  const [siteTimeoutMinutes, setSiteTimeoutMinutes] = useState(30);
  const [activeTab, setActiveTab] = useState<TabKey>('phase12');
  const [order, setOrder] = useState<InspectionOrderState>(() => initialOrder ?? createInitialOrder());
  const [sharedVorabBanner, setSharedVorabBanner] = useState<string | null>(null);
  const [backendMessage, setBackendMessage] = useState<string | null>(null);

  // persist every change of the order (encrypted working copy in the Rust core)
  useEffect(() => {
    onOrderChange?.(order);
  }, [order, onOrderChange]);

  const unuploadedCount = order.hasLocalChanges || !order.uploadedAt ? 1 : 0;

  if (!configured || locked) {
    return (
      <OnboardingUnlock
        isConfigured={configured}
        isLocked={locked}
        biometricAllowed={true}
        unuploadedCount={unuploadedCount}
        siteTimeoutMinutes={siteTimeoutMinutes}
        onChangeSiteTimeout={setSiteTimeoutMinutes}
        onCompleteOnboarding={() => {
          setConfigured(true);
          setLocked(false);
        }}
        onUnlockMaster={() => setLocked(false)}
        onUnlockBiometric={() => setLocked(false)}
      />
    );
  }

  // reports without measurements: no measuring instruments, no measuring and no testing phase
  const survey = surveyTitle(order);
  const tabs: { key: TabKey; label: string }[] = survey
    ? [
        { key: 'phase12', label: '1 Auftrag' },
        { key: 'phase3', label: '3 Vorbereitung' },
        { key: 'phase4', label: '4 Besichtigen' },
        { key: 'finish', label: 'Feststellungen & Upload' },
      ]
    : [
        { key: 'phase12', label: '1–2 Auftrag & Gerät' },
        { key: 'phase3', label: '3 Vorbereitung' },
        { key: 'phase4', label: '4 Besichtigen' },
        { key: 'phase5', label: '5 Messen' },
        { key: 'phase6', label: '6 Erproben' },
        { key: 'finish', label: 'Mängel & Upload' },
      ];

  const handleShareVorab = (defect: DefectRecord) => {
    setSharedVorabBanner(
      `Vorab-Gefahrenmeldung für „${defect.titel}“ bereitgestellt (Vorab-Gefahrenmeldung – archiviertes Original folgt als PDF/A aus dem Prüfberichtssystem).`,
    );
  };

  return (
    <div className="min-h-screen bg-slate-100 pb-10">
      <header className="sticky top-0 z-30 border-b border-slate-200 bg-white shadow-sm">
        <div className="mx-auto flex max-w-5xl flex-wrap items-center justify-between gap-2 px-4 py-3">
          <div>
            <div className="text-base font-bold text-slate-900">
              openYabs Prüf-Tablet · {order.objektBezeichnung}
            </div>
            <div className="text-xs text-slate-500">
              {survey ? `${survey} · ` : ''}Offline-Modus aktiv · Regelpaket {rulePackage.paketId} v
              {rulePackage.rulesVersion}
            </div>
          </div>

          <div className="flex items-center gap-2">
            {unuploadedCount > 0 && (
              <span className="rounded-full bg-amber-100 px-3 py-1 text-xs font-bold text-amber-950">
                Nicht hochgeladen: {unuploadedCount}
              </span>
            )}
            {onBack && (
              <button
                type="button"
                onClick={onBack}
                className="rounded-lg bg-slate-200 px-3 py-1.5 text-xs font-bold text-slate-800"
              >
                Auftragsliste
              </button>
            )}
            <button
              type="button"
              onClick={() => (onLock ? onLock() : setLocked(true))}
              className="rounded-lg bg-slate-200 px-3 py-1.5 text-xs font-bold text-slate-800"
            >
              Sperren
            </button>
          </div>
        </div>

        <nav className="mx-auto flex max-w-5xl gap-1 overflow-x-auto px-4 pb-2">
          {tabs.map((t) => (
            <button
              key={t.key}
              type="button"
              onClick={() => setActiveTab(t.key)}
              className={`whitespace-nowrap rounded-xl px-3.5 py-2 text-xs font-bold ${
                activeTab === t.key
                  ? 'bg-brand-600 text-white'
                  : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
              }`}
            >
              {t.label}
            </button>
          ))}
        </nav>
      </header>

      <main className="mx-auto max-w-5xl p-4">
        {survey && (
          <div
            role="note"
            data-testid="survey-notice"
            className="mb-4 rounded-xl border-2 border-red-300 bg-red-50 p-3 text-xs font-semibold text-red-900"
          >
            <div className="mb-1 text-sm font-bold">{survey}</div>
            {SURVEY_NOTICE}
          </div>
        )}
        {backendMessage && (
          <div role="status" className="mb-4 rounded-xl border border-slate-300 bg-white p-3 text-xs font-bold text-slate-900">
            {backendMessage}
          </div>
        )}
        {sharedVorabBanner && (
          <div className="mb-4 rounded-xl border border-red-300 bg-red-50 p-3 text-xs font-bold text-red-900">
            {sharedVorabBanner}
          </div>
        )}

        {activeTab === 'phase12' && (
          <Phase1And2OrderSetup
            order={order}
            instruments={instruments}
            todayIso={todayIso}
            onUpdateOrder={setOrder}
          />
        )}
        {activeTab === 'phase3' && (
          <ChecklistPhase
            phase="arbeitsvorbereitung"
            title="Phase 3 – Arbeitsvorbereitung & Sicherheit"
            order={order}
            rulePackage={rulePackage}
            onUpdateOrder={setOrder}
          />
        )}
        {activeTab === 'phase4' && (
          <ChecklistPhase
            phase="besichtigen"
            title="Phase 4 – Besichtigen & Fotos / Thermografie"
            order={order}
            rulePackage={rulePackage}
            onUpdateOrder={setOrder}
          />
        )}
        {!survey && activeTab === 'phase5' && (
          <Phase5Measurement
            order={order}
            rulePackage={rulePackage}
            onUpdateOrder={setOrder}
          />
        )}
        {!survey && activeTab === 'phase6' && (
          <ChecklistPhase
            phase="erproben"
            title="Phase 6 – Erproben & Prüftasten-Übersicht"
            order={order}
            rulePackage={rulePackage}
            onUpdateOrder={setOrder}
          />
        )}
        {activeTab === 'finish' && (
          <DefectsSignaturesSync
            order={order}
            rulePackage={rulePackage}
            unuploadedCount={unuploadedCount}
            onUpdateOrder={setOrder}
            onIntermediateSync={() => {
              const markSynced = () =>
                setOrder((p) => ({ ...p, lastIntermediateSyncAt: new Date().toISOString() }));
              if (!onIntermediateSync) {
                markSynced();
                return;
              }
              onIntermediateSync(order)
                .then(() => {
                  markSynced();
                  setBackendMessage('Zwischenstand auf die Bridge gesichert.');
                })
                .catch((e) => setBackendMessage(`Zwischen-Sync fehlgeschlagen: ${String(e)}`));
            }}
            onFinalChunkedUpload={() => {
              const markUploaded = () =>
                setOrder((p) => ({
                  ...p,
                  status: 'hochgeladen',
                  uploadedAt: new Date().toISOString(),
                  hasLocalChanges: false,
                }));
              if (!onFinalUpload) {
                markUploaded();
                return;
              }
              onFinalUpload(order)
                .then((outcome) => {
                  if (outcome === 'konflikt') {
                    setBackendMessage(
                      'Upload abgelehnt: Die Reservierung wurde in yabs aufgehoben. Der Auftrag bleibt auf dem Tablet; bitte Rücksprache mit dem Büro.',
                    );
                    return;
                  }
                  markUploaded();
                  setBackendMessage('Erfassung vollständig hochgeladen und auf dem Tablet schreibgeschützt.');
                })
                .catch((e) => setBackendMessage(`Upload fehlgeschlagen (wird beim nächsten Versuch fortgesetzt): ${String(e)}`));
            }}
            onShareVorabHazardPdf={handleShareVorab}
          />
        )}
      </main>
    </div>
  );
};
