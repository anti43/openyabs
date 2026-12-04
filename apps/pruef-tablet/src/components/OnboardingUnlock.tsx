import React, { useState } from 'react';

export interface OnboardingUnlockProps {
  isConfigured: boolean;
  isLocked: boolean;
  biometricAllowed: boolean;
  unuploadedCount: number;
  siteTimeoutMinutes: number;
  onCompleteOnboarding: (qrCode: string, masterPassword: string, siteTimeoutMin: number) => void;
  onUnlockMaster: (password: string) => void;
  onUnlockBiometric: () => void;
  onChangeSiteTimeout: (minutes: number) => void;
}

export const OnboardingUnlock: React.FC<OnboardingUnlockProps> = ({
  isConfigured,
  isLocked,
  biometricAllowed,
  unuploadedCount,
  siteTimeoutMinutes,
  onCompleteOnboarding,
  onUnlockMaster,
  onUnlockBiometric,
  onChangeSiteTimeout,
}) => {
  const [qrInput, setQrInput] = useState('');
  const [password, setPassword] = useState('');
  const [passwordRepeat, setPasswordRepeat] = useState('');
  const [error, setError] = useState<string | null>(null);

  if (!isConfigured) {
    const handleSetup = (e: React.FormEvent) => {
      e.preventDefault();
      if (!qrInput.trim().startsWith('YABSPRUEF1:')) {
        setError('Bitte gültigen Einrichtungs-QR-Code (Präfix YABSPRUEF1:) scannen oder einfügen.');
        return;
      }
      if (password.length < 10) {
        setError('Das App-Masterpasswort muss mindestens 10 Zeichen lang sein.');
        return;
      }
      if (password !== passwordRepeat) {
        setError('Passwörter stimmen nicht überein.');
        return;
      }
      setError(null);
      onCompleteOnboarding(qrInput.trim(), password, siteTimeoutMinutes);
    };

    return (
      <div className="mx-auto max-w-xl p-6">
        <div className="rounded-2xl bg-white p-6 shadow-lg">
          <h1 className="text-2xl font-bold text-slate-900">Tablet-Einrichtung per QR-Code</h1>
          <p className="mt-1 text-sm text-slate-600">
            Verbindet das Tablet einmalig über TLS (verify-full / CA-Pin) mit der flüchtigen
            openYabs Remote-Bridge und aktiviert ein gerätespezifisches 256-Bit-Token.
          </p>

          <div className="mt-4 rounded-xl border border-amber-300 bg-amber-50 p-3 text-sm text-amber-950">
            <strong>Wichtiger Hinweis (Passwort vergessen):</strong> Alle lokalen Prüfdaten und Fotos
            werden mit Argon2id + AES-256-GCM verschlüsselt. Bei vergessenem Masterpasswort sind lokale
            Daten nicht wiederherstellbar; noch nicht hochgeladene Aufträge gehen verloren und das Tablet
            muss per neuem QR-Code eingerichtet werden.
          </div>

          <form onSubmit={handleSetup} className="mt-4 space-y-4">
            <div>
              <label className="block text-sm font-semibold text-slate-700" htmlFor="qr-input">
                QR-Payload (aus openYabs Prüf-Plugin)
              </label>
              <textarea
                id="qr-input"
                rows={3}
                value={qrInput}
                onChange={(e) => setQrInput(e.target.value)}
                placeholder="YABSPRUEF1:..."
                className="mt-1 w-full rounded-xl border border-slate-300 p-3 font-mono text-xs"
              />
            </div>

            <div>
              <label className="block text-sm font-semibold text-slate-700" htmlFor="master-pw">
                App-Masterpasswort (mind. 10 Zeichen)
              </label>
              <input
                id="master-pw"
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 p-3"
              />
            </div>

            <div>
              <label className="block text-sm font-semibold text-slate-700" htmlFor="master-pw2">
                Masterpasswort wiederholen
              </label>
              <input
                id="master-pw2"
                type="password"
                value={passwordRepeat}
                onChange={(e) => setPasswordRepeat(e.target.value)}
                className="mt-1 w-full rounded-xl border border-slate-300 p-3"
              />
            </div>

            <div>
              <label className="block text-sm font-semibold text-slate-700" htmlFor="site-timeout">
                Baustellen-Timeout für Biometrie-Schnellentsperrung
              </label>
              <select
                id="site-timeout"
                value={siteTimeoutMinutes}
                onChange={(e) => onChangeSiteTimeout(Number(e.target.value))}
                className="mt-1 w-full rounded-xl border border-slate-300 p-3"
              >
                <option value={15}>15 Minuten (Biometrie danach, Masterpasswort nach 8 h)</option>
                <option value={30}>30 Minuten (Empfohlen)</option>
                <option value={60}>60 Minuten</option>
              </select>
            </div>

            {error && <div className="rounded-lg bg-red-50 p-3 text-sm text-red-700">{error}</div>}

            <button
              type="submit"
              className="w-full rounded-xl bg-brand-600 py-3.5 text-base font-bold text-white"
            >
              Aktivieren &amp; Erstdialog (Regelpaket &amp; Messmittel) laden
            </button>
          </form>
        </div>
      </div>
    );
  }

  if (isLocked) {
    return (
      <div className="mx-auto max-w-md p-6">
        <div className="rounded-2xl bg-white p-6 shadow-lg">
          <h2 className="text-xl font-bold text-slate-900">Prüf-Tablet gesperrt</h2>
          {unuploadedCount > 0 && (
            <div className="mt-2 rounded-lg bg-amber-100 px-3 py-2 text-sm font-semibold text-amber-900">
              Offene, noch nicht hochgeladene Aufträge: {unuploadedCount}
            </div>
          )}

          {biometricAllowed && (
            <button
              type="button"
              onClick={onUnlockBiometric}
              className="mt-4 w-full rounded-xl bg-emerald-600 py-4 text-base font-bold text-white"
            >
              Per Android-Biometrie entsperren (Baustellen-Modus)
            </button>
          )}

          <div className="mt-4">
            <label className="block text-sm font-semibold text-slate-700" htmlFor="unlock-pw">
              Masterpasswort
            </label>
            <input
              id="unlock-pw"
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="mt-1 w-full rounded-xl border border-slate-300 p-3"
            />
            <button
              type="button"
              onClick={() => onUnlockMaster(password)}
              className="mt-3 w-full rounded-xl bg-brand-600 py-3 font-bold text-white"
            >
              Mit Masterpasswort entsperren
            </button>
          </div>
        </div>
      </div>
    );
  }

  return null;
};
