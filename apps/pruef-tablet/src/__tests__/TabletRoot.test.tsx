import React from 'react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { TabletRoot } from '../TabletRoot';
import type { TabletBackend, TabletStatus } from '../backend/tabletBackend';
import { SURVEY_NOTICE } from '../model/visualSurvey';

const SNAPSHOT = readFileSync(
  resolve(__dirname, '../../../../specs/pruef-system/bridge_order_snapshot_example.json'),
  'utf-8',
);
const ORDER_ID = JSON.parse(SNAPSHOT).orderId as string;

/** In-memory stand-in for the Rust core (src-tauri/src/service.rs). */
class FakeBackend implements TabletBackend {
  configured = false;
  unlocked = false;
  saved = new Map<string, string>();
  uploaded: string[] = [];
  password = '';

  private st(): TabletStatus {
    return {
      configured: this.configured,
      unlocked: this.unlocked,
      unuploadedOrderCount: [...this.saved.keys()].filter((k) => !this.uploaded.includes(k)).length,
      deviceId: this.configured ? 'dev-1' : null,
      bridgeHost: this.configured ? 'bridge.internal' : null,
    };
  }
  async status() { return this.st(); }
  async setup(_qr: string, pw: string) { this.configured = true; this.unlocked = true; this.password = pw; return this.st(); }
  async unlock(pw: string) {
    if (pw !== this.password) throw 'Ungültiges Masterpasswort oder beschädigter Chiffretext';
    this.unlocked = true;
    return this.st();
  }
  async lock() { this.unlocked = false; }
  async listBridgeOrders() {
    return [{ orderId: ORDER_ID, status: 'bereitgestellt', protokollTyp: 'kaufberatung', titel: 'Technische Kaufberatung', objektBezeichnung: 'Einfamilienhaus (Kaufobjekt)' }];
  }
  async reserveOrder(orderId: string) { this.saved.set(orderId, SNAPSHOT); return SNAPSHOT; }
  async downloadReferenceData() { return { rulePackageJson: null, rulePackageIsDraft: false, instruments: [] }; }
  async loadRulePackage() { return null; }
  async listLocalOrders() {
    return [...this.saved.keys()].map((id) => ({ order_id: id, status: 'reserviert', has_local_changes: true, uploaded_at: this.uploaded.includes(id) ? '2026-12-07T10:00:00Z' : null, updated_at: '2026-12-07T09:00:00Z' }));
  }
  async loadOrder(id: string) { return this.saved.get(id) ?? null; }
  async saveOrder(id: string, json: string) { this.saved.set(id, json); }
  async syncOrder() { return 0; }
  async uploadOrder(id: string) {
    this.uploaded.push(id);
    return { orderId: id, totalChunks: 1, resumedSkippedChunks: 0, syncedAuditEvents: 0, outcome: 'hochgeladen' as const };
  }
}

describe('TabletRoot: echte Abläufe über den Rust-Kern', () => {
  beforeEach(() => window.localStorage.clear());

  it('sets up the tablet, takes over a Kaufberatung from the bridge, saves and uploads it', async () => {
    const backend = new FakeBackend();
    render(<TabletRoot backend={backend} todayIso="2026-12-07" />);

    await screen.findByText(/Tablet-Einrichtung per QR-Code/i);
    fireEvent.change(screen.getByLabelText(/QR-Payload/i), { target: { value: 'YABSPRUEF1:eyJ2IjoxfQ' } });
    fireEvent.change(screen.getByLabelText(/^App-Masterpasswort/i), { target: { value: 'Baustelle#2026!' } });
    fireEvent.change(screen.getByLabelText(/Masterpasswort wiederholen/i), { target: { value: 'Baustelle#2026!' } });
    fireEvent.click(screen.getByRole('button', { name: /Aktivieren/i }));

    await screen.findByRole('heading', { name: 'Aufträge' });
    fireEvent.click(screen.getByRole('button', { name: /Aufträge laden/i }));
    await screen.findByText('Technische Kaufberatung');

    // taking over needs the inspector's name first
    fireEvent.click(screen.getByRole('button', { name: /Übernehmen/i }));
    await screen.findByText(/Name und Qualifikation der Elektrofachkraft/i);
    fireEvent.change(screen.getByLabelText('Name der Elektrofachkraft'), { target: { value: 'Erika Elektro' } });
    fireEvent.change(screen.getByLabelText('Qualifikation'), { target: { value: 'Elektromeisterin' } });
    fireEvent.click(screen.getByRole('button', { name: /Übernehmen/i }));

    // capture view of a report without measurements
    await screen.findByTestId('survey-notice');
    expect(screen.getByTestId('survey-notice').textContent).toContain(SURVEY_NOTICE);
    expect(screen.queryByRole('button', { name: /5 Messen/i })).toBeNull();

    // the working copy is the upload payload plus the app state
    const saved = JSON.parse(backend.saved.get(ORDER_ID)!);
    expect(saved.protokollTyp).toBe('kaufberatung');
    expect(saved.appState.rollen.prueferName).toBe('Erika Elektro');
    expect(saved.knoten[0].ebene).toBe('objekt');

    fireEvent.click(screen.getByRole('button', { name: /Feststellungen & Upload/i }));
    fireEvent.click(screen.getByRole('button', { name: /Prüfer-Unterschrift erfassen/i }));
    fireEvent.click(screen.getByRole('button', { name: /Erfassung abschließen & hochladen/i }));
    await waitFor(() => expect(backend.uploaded).toEqual([ORDER_ID]));
    expect((await screen.findAllByText(/vollständig hochgeladen/i)).length).toBeGreaterThan(0);
    expect(JSON.parse(backend.saved.get(ORDER_ID)!).unterschriften.length).toBe(1);
  });

  it('locks and shows the backend error on a wrong master password', async () => {
    const backend = new FakeBackend();
    backend.configured = true;
    backend.password = 'Baustelle#2026!';
    render(<TabletRoot backend={backend} />);

    await screen.findByText(/Prüf-Tablet gesperrt/i);
    fireEvent.change(screen.getByLabelText('Masterpasswort'), { target: { value: 'falsch-falsch' } });
    fireEvent.click(screen.getByRole('button', { name: /Mit Masterpasswort entsperren/i }));
    await screen.findByRole('alert');
    expect(screen.getByRole('alert').textContent).toContain('Ungültiges Masterpasswort');

    fireEvent.change(screen.getByLabelText('Masterpasswort'), { target: { value: 'Baustelle#2026!' } });
    fireEvent.click(screen.getByRole('button', { name: /Mit Masterpasswort entsperren/i }));
    await screen.findByRole('heading', { name: 'Aufträge' });
  });
});
