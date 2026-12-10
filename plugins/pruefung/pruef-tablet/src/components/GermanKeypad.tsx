import React, { useState } from 'react';
import type { Qualifier } from '../model/types';

export interface GermanKeypadProps {
  label: string;
  unit: string;
  initialValue: number | null;
  initialQualifier?: Qualifier;
  allowQualifier?: boolean;
  showRIsoShortcuts?: boolean;
  onConfirm: (value: number | null, qualifier: Qualifier, autoAdvance: boolean) => void;
  onCancel: () => void;
}

export function formatGermanNumber(val: number | null | undefined, qualifier: Qualifier = '='): string {
  if (val === null || val === undefined || Number.isNaN(val)) return '';
  const numStr = String(val).replace('.', ',');
  return qualifier !== '=' ? `${qualifier} ${numStr}` : numStr;
}

export function parseGermanNumber(raw: string): number | null {
  const cleaned = raw.trim().replace(',', '.');
  if (!cleaned) return null;
  const n = Number(cleaned);
  return Number.isFinite(n) ? n : null;
}

export const GermanKeypad: React.FC<GermanKeypadProps> = ({
  label,
  unit,
  initialValue,
  initialQualifier = '=',
  allowQualifier = true,
  showRIsoShortcuts = false,
  onConfirm,
  onCancel,
}) => {
  const [text, setText] = useState<string>(
    initialValue !== null && initialValue !== undefined ? String(initialValue).replace('.', ',') : '',
  );
  const [qualifier, setQualifier] = useState<Qualifier>(initialQualifier);

  const append = (ch: string) => {
    if (ch === ',' && text.includes(',')) return;
    setText((prev) => (prev === '' && ch === ',' ? '0,' : prev + ch));
  };

  const applyRIsoShortcut = (val: number) => {
    onConfirm(val, '>', true);
  };

  const keys = ['7', '8', '9', '4', '5', '6', '1', '2', '3', ',', '0', '⌫'];

  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/50 p-3 sm:items-center"
      role="dialog"
      aria-label={`Ziffernfeld ${label}`}
    >
      <div className="w-full max-w-md rounded-2xl bg-white p-4 shadow-2xl">
        <div className="mb-2 flex items-center justify-between">
          <div>
            <div className="text-sm font-semibold text-slate-500">{label}</div>
            <div className="text-2xl font-bold tracking-tight text-slate-900" data-testid="keypad-display">
              {qualifier !== '=' ? `${qualifier} ` : ''}
              {text || '—'} <span className="text-base font-normal text-slate-500">{unit}</span>
            </div>
          </div>
          <button
            type="button"
            onClick={onCancel}
            className="rounded-lg bg-slate-100 px-3 py-2 text-sm font-medium text-slate-700"
          >
            Abbrechen
          </button>
        </div>

        {allowQualifier && (
          <div className="mb-3 grid grid-cols-3 gap-2">
            {(['=', '>', '<'] as Qualifier[]).map((q) => (
              <button
                key={q}
                type="button"
                onClick={() => setQualifier(q)}
                className={`rounded-xl py-2.5 text-lg font-bold ${
                  qualifier === q
                    ? 'bg-brand-600 text-white'
                    : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                }`}
              >
                {q === '=' ? '= exakt' : q === '>' ? '> Endwert' : '< Auflösung'}
              </button>
            ))}
          </div>
        )}

        {showRIsoShortcuts && (
          <div className="mb-3 grid grid-cols-3 gap-2">
            {[200, 500, 999].map((v) => (
              <button
                key={v}
                type="button"
                onClick={() => applyRIsoShortcut(v)}
                className="rounded-xl bg-emerald-100 py-3 text-sm font-bold text-emerald-900 hover:bg-emerald-200"
              >
                &gt; {v} MΩ
              </button>
            ))}
          </div>
        )}

        <div className="grid grid-cols-3 gap-2">
          {keys.map((k) => (
            <button
              key={k}
              type="button"
              onClick={() => (k === '⌫' ? setText((p) => p.slice(0, -1)) : append(k))}
              className="rounded-xl bg-slate-100 py-4 text-2xl font-semibold text-slate-900 active:bg-slate-300"
            >
              {k}
            </button>
          ))}
        </div>

        <div className="mt-3 grid grid-cols-2 gap-2">
          <button
            type="button"
            onClick={() => setText('')}
            className="rounded-xl bg-amber-100 py-3 font-semibold text-amber-900"
          >
            Leeren
          </button>
          <button
            type="button"
            onClick={() => onConfirm(parseGermanNumber(text), qualifier, true)}
            className="rounded-xl bg-brand-600 py-3 font-bold text-white"
          >
            Übernehmen &amp; Weiter
          </button>
        </div>
      </div>
    </div>
  );
};
