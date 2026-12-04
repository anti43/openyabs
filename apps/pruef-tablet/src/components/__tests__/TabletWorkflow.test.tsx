import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { App } from '../../App';
import { createInitialOrder } from '../../data/demoBootstrap';
import { ORIENTING_NOTICE_TEXT } from '../../engine/treeResolver';
import { VORAB_HAZARD_BANNER } from '../DefectsSignaturesSync';
import { SURVEY_NOTICE, SURVEY_TITLES } from '../../model/visualSurvey';

describe('Tablet-App Baustellen-UI Workflow (Phasen 1-6)', () => {
  it('shows QR onboarding with lost-master-password warning and unlocks after setup', () => {
    render(<App initialConfigured={false} />);
    expect(screen.getByText(/Tablet-Einrichtung per QR-Code/i)).toBeTruthy();
    expect(screen.getByText(/Bei vergessenem Masterpasswort sind lokale Daten nicht wiederherstellbar/i)).toBeTruthy();

    fireEvent.change(screen.getByLabelText(/QR-Payload/i), {
      target: { value: 'YABSPRUEF1:eyJ2IjoxfQ' },
    });
    fireEvent.change(screen.getByLabelText(/^App-Masterpasswort/i), {
      target: { value: 'Baustelle#2026!' },
    });
    fireEvent.change(screen.getByLabelText(/Masterpasswort wiederholen/i), {
      target: { value: 'Baustelle#2026!' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Aktivieren/i }));

    expect(screen.getByText(/Phase 1 – Auftrag, Rollen/i)).toBeTruthy();
  });

  it('supports follow-up 1-tap confirmation, Anlagenverantwortung transfer toggle, and expired calibration warning', () => {
    render(<App initialOrder={createInitialOrder('folgepruefung')} />);

    // Follow-up 1-tap confirmation & prior defect
    expect(screen.getByText(/Folgeprüfung/i)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: /Stammdaten unverändert bestätigen/i }));
    expect(screen.getByText(/Stammdaten bestätigt/i)).toBeTruthy();

    // Uncheck Anlagenverantwortung transfer -> requires named EFK with qualification
    const transferCheckbox = screen.getByLabelText(/Anlagenverantwortung für die Dauer der Prüfung/i);
    fireEvent.click(transferCheckbox);
    expect(screen.getByPlaceholderText(/Name der Elektrofachkraft/i)).toBeTruthy();

    // Select expired measuring instrument -> calibration warning shown
    fireEvent.click(screen.getByRole('button', { name: /Altmessgerät \(abgelaufen\)/i }));
    expect(screen.getByText(/Kalibrierung des gewählten Messgeräts ist abgelaufen/i)).toBeTruthy();
  });

  it('supports Phase 4 bulk i.O., 1-tap n.p. justification, and 1-tap defect promotion', () => {
    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: /4 Besichtigen/i }));

    // Bulk mark group i.O.
    fireEvent.click(screen.getByRole('button', { name: /Alle offenen Punkte dieser Gruppe = i\.O\./i }));

    // Set first point to n.p. -> shows 1-tap standard reasons
    const npButtons = screen.getAllByRole('button', { name: 'n.p.' });
    fireEvent.click(npButtons[0]);
    expect(screen.getByText(/Laufender Betrieb \/ EDV\/Server nicht abschaltbar/i)).toBeTruthy();

    // Set second point to Mangel -> 1-tap promote
    const mangelButtons = screen.getAllByRole('button', { name: 'Mangel' });
    fireEvent.click(mangelButtons[1]);
    fireEvent.click(screen.getByRole('button', { name: /1-Tipp: Mangel in Mängelliste übernehmen/i }));

    fireEvent.click(screen.getByRole('button', { name: /Mängel & Upload/i }));
    expect(screen.getByText(/Stromkreislegende vollständig und lesbar/i)).toBeTruthy();
  });

  it('supports Phase 5 auto-increment duplicate, German comma keypad (> 500 MOhm shortcut), and orienting warnings', () => {
    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: /5 Messen/i }));

    expect(screen.getAllByText(ORIENTING_NOTICE_TEXT).length).toBeGreaterThan(0);

    // Duplicate F1 -> creates F2
    fireEvent.click(screen.getByRole('button', { name: /Duplizieren \(F2\)/i }));
    expect(screen.getByText('F2')).toBeTruthy();

    // Open R_iso keypad for F1 and tap 1-tap "> 500 MΩ" shortcut (auto-advances to Z_S!)
    const rIsoButtons = screen.getAllByRole('button', { name: /R_iso \(MΩ\)/i });
    fireEvent.click(rIsoButtons[0]);
    fireEvent.click(screen.getByRole('button', { name: /^> 500 MΩ$/i }));

    // Auto-advanced to Z_S -> enter 3,2 via German decimal comma to trigger orienting warning (> 2.5 Ohm)
    fireEvent.click(screen.getByRole('button', { name: '3' }));
    fireEvent.click(screen.getByRole('button', { name: ',' }));
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    fireEvent.click(screen.getByRole('button', { name: /Übernehmen & Weiter/i }));

    expect(screen.getAllByText(/> 500/).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/3,2/).length).toBeGreaterThan(0);
  });

  it.each(['bestandsaufnahme', 'kaufberatung'] as const)(
    '%s: shows its title and the fixed no-measurement notice on every tab, no measuring, testing or instruments',
    (typ) => {
      render(<App initialOrder={createInitialOrder(typ)} />);

      expect(screen.getByTestId('survey-notice').textContent).toContain(SURVEY_NOTICE);
      expect(screen.getByTestId('survey-notice').textContent).toContain(SURVEY_TITLES[typ]);
      expect(screen.queryByRole('button', { name: /5 Messen/i })).toBeNull();
      expect(screen.queryByRole('button', { name: /6 Erproben/i })).toBeNull();
      expect(screen.queryByText(/Phase 2 – Messmittel/i)).toBeNull();

      for (const tab of [/4 Besichtigen/i, /Feststellungen & Upload/i]) {
        fireEvent.click(screen.getByRole('button', { name: tab }));
        expect(screen.getByTestId('survey-notice').textContent).toContain(
          'keine Prüfung nach DIN VDE 0105-100',
        );
      }
    },
  );

  it('supports acute hazard Vorab-Gefahrenmeldung share banner and upload workflow', () => {
    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: /Mängel & Upload/i }));

    fireEvent.change(screen.getByPlaceholderText(/Mangel-Titel/i), {
      target: { value: 'Offene spannungsführende Klemme' },
    });
    fireEvent.click(screen.getByLabelText(/Akute Gefahr/i));
    fireEvent.click(screen.getByRole('button', { name: /\+ Mangel/i }));

    expect(screen.getByText(VORAB_HAZARD_BANNER)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: /Vorab-Gefahrenmeldung \(PDF\) teilen/i }));
    expect(screen.getByText(/Vorab-Gefahrenmeldung für „Offene spannungsführende Klemme“/i)).toBeTruthy();

    // Sign inspector and complete chunked upload
    fireEvent.click(screen.getByRole('button', { name: /Prüfer-Unterschrift erfassen/i }));
    fireEvent.click(screen.getByRole('button', { name: /Erfassung abschließen & hochladen/i }));
    expect(screen.getByText(/Fortsetzbarer Chunk-Upload & Manifest/i)).toBeTruthy();
  });
});
