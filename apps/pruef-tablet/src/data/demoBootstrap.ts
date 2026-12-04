import type { InspectionOrderState, MeasuringInstrument, RulePackage } from '../model/types';

/**
 * Strictly synthetic rule package for offline UI development and Vitest UI tests.
 * Contains NO real normative limits or clauses.
 */
export const SYNTHETIC_RULE_PACKAGE: RulePackage = {
  formatVersion: '1.2',
  paketId: 'synth-ui-demo',
  rulesVersion: '1.0.0',
  katalogVersion: '1.0',
  titel: 'Synthetisches Demo-Regelpaket (keine echten Normwerte)',
  pruefregeln: [
    {
      id: 'synth-riso-check',
      bezeichnung: 'Synthetischer Isolationswiderstand (Demo)',
      ebene: 'stromkreis',
      messgroesse: 'stromkreis.r_iso',
      pflichtmessung: true,
      bewertungsFormel: {
        ergebnisTyp: 'bedingung',
        ausdruck: 'R_iso >= 10',
        variablen: [
          {
            name: 'R_iso',
            quelle: 'stromkreis.r_iso',
            typ: 'zahl',
            einheit: 'MOhm',
            qualifikatorErlaubt: true,
          },
        ],
      },
    },
    {
      id: 'synth-zs-check',
      bezeichnung: 'Synthetische Schleifenimpedanz (Demo)',
      ebene: 'stromkreis',
      messgroesse: 'stromkreis.z_s',
      pflichtmessung: true,
      bewertungsFormel: {
        ergebnisTyp: 'bedingung',
        ausdruck: 'Z_S <= 2.5',
        variablen: [
          {
            name: 'Z_S',
            quelle: 'stromkreis.z_s',
            typ: 'zahl',
            einheit: 'Ohm',
            qualifikatorErlaubt: true,
          },
        ],
      },
    },
  ],
  checklisten: [
    {
      id: 'chk-vorb',
      phase: 'arbeitsvorbereitung',
      ebene: 'objekt',
      titel: 'Arbeitsvorbereitung & Sicherheit',
      punkte: [
        { id: 'v1', nummer: '1.1', text: 'Anlagenbetreiber eingewiesen und Prüfbereich abgestimmt' },
        { id: 'v2', nummer: '1.2', text: 'Spannungsfreiheit / PSA gemäß Arbeitsauftrag geprüft' },
      ],
    },
    {
      id: 'chk-besicht',
      phase: 'besichtigen',
      ebene: 'verteiler',
      titel: 'Besichtigen Verteiler & Schutzmaßnahmen',
      punkte: [
        { id: 'b1', nummer: '2.1', text: 'Basisschutz / Abdeckungen unbeschädigt' },
        { id: 'b2', nummer: '2.2', text: 'Stromkreislegende vollständig und lesbar' },
      ],
    },
    {
      id: 'chk-erprob',
      phase: 'erproben',
      ebene: 'verteiler',
      titel: 'Erproben Schalteinrichtungen & Schutzeinrichtungen',
      punkte: [
        { id: 'e1', nummer: '3.1', text: 'Mechanische Funktion Hauptschalter und Schaltgeräte' },
      ],
    },
  ],
  gefahrenhinweis_blatt: {
    titel: 'Gefahrenhinweis bei akuter Gefahr',
    einleitung:
      'Bei der Prüfung wurde ein Mangel mit unmittelbarer Gefährdung für Personen oder Sachen festgestellt.',
    hinweistext: 'Betroffenen Anlagenteil bis zur fachgerechten Instandsetzung nicht betreiben.',
  },
};

export const DEMO_INSTRUMENTS: MeasuringInstrument[] = [
  {
    instrumentId: 'inst-1',
    label: 'PROFITEST MXTRA #1',
    manufacturer: 'Gossen Metrawatt',
    model: 'PROFITEST MXTRA',
    serialNumber: 'SN-1001',
    calibrationValidUntil: '2028-12-31',
    uncertaintyPercent: 2.0,
    isDefault: true,
    active: true,
  },
  {
    instrumentId: 'inst-expired',
    label: 'Altmessgerät (abgelaufen)',
    manufacturer: 'Benning',
    model: 'IT 130',
    serialNumber: 'SN-0099',
    calibrationValidUntil: '2024-01-01',
    uncertaintyPercent: 3.0,
    isDefault: false,
    active: true,
  },
];

export function createInitialOrder(
  protokollTyp: 'hauptpruefung' | 'folgepruefung' | 'bestandsaufnahme' | 'kaufberatung' = 'hauptpruefung',
): InspectionOrderState {
  return {
    orderId: 'ord-demo-1',
    objektId: 'obj-1',
    objektBezeichnung: 'Gewerbeobjekt Musterhalle',
    standortAdresse: 'Industriestraße 12, 12345 Musterstadt',
    gebaeudetyp: 'Gewerbe / Werkstatt',
    paketUuid: 'synth-ui-demo',
    // reports without measurements have no legal framework (they are no inspection)
    rechtsrahmenId:
      protokollTyp === 'bestandsaufnahme' || protokollTyp === 'kaufberatung' ? '' : 'gewerblich',
    protokollTyp,
    vorprotokollId: protokollTyp === 'folgepruefung' ? 'PR-2022-0042' : undefined,
    status: 'reserviert',
    pruefbeginn: '2026-12-04',
    pruefende: '2026-12-04',
    errichtungsjahr: 2008,
    errichtungsjahrGeschaetzt: false,
    netzsystem: 'TN-C-S',
    nennspannungGegenErde: 230,
    nennspannungAussenleiter: 400,
    netzfrequenz: 50,
    rollen: {
      anlagenbetreiber: 'Musterbetrieb GmbH',
      prueferName: 'Max Prüfer',
      prueferQualifikation: 'Elektromeister / befähigte Person',
      arbeitsverantwortlicherIstPruefer: true,
      anlagenverantwortungUebertragen: true,
    },
    pflichtabfrage: {
      medizinischeBereicheVorhanden: false,
      medizinischeRaumgruppenDokumentiert: false,
      exBereicheVorhanden: false,
    },
    stickyDefaults: {
      instrumentId: 'inst-1',
      pruefspannungV: 500,
      rIsoMessart: 'aktiv_gegen_pe',
      zsNoTrip: false,
    },
    nodes: [
      {
        nodeId: 'obj-1',
        parentNodeId: null,
        sortOrder: 1,
        ebene: 'objekt',
        bezeichnung: 'Gewerbeobjekt Musterhalle',
        nummer: 'OBJ',
        istRcbo: false,
        ausgeschlossen: false,
        zurueckgestellt: false,
        fields: {
          'objekt.netzsystem': 'TN-C-S',
          'objekt.errichtungsjahr': 2008,
        },
        qualifiers: {},
        measurementMeta: {},
      },
      {
        nodeId: 'ber-1',
        parentNodeId: 'obj-1',
        sortOrder: 2,
        ebene: 'bereich',
        bezeichnung: 'Werkstatt EG',
        nummer: 'B1',
        istRcbo: false,
        ausgeschlossen: false,
        zurueckgestellt: false,
        fields: { 'bereich.raumart': ['werkstatt'], 'bereich.medizinische_raumgruppe': 'keine' },
        qualifiers: {},
        measurementMeta: {},
      },
      {
        nodeId: 'hv-1',
        parentNodeId: 'ber-1',
        sortOrder: 3,
        ebene: 'verteiler',
        bezeichnung: 'Hauptverteilung HV1',
        nummer: 'HV1',
        istRcbo: false,
        ausgeschlossen: false,
        zurueckgestellt: false,
        fields: {},
        qualifiers: {},
        measurementMeta: {},
      },
      {
        nodeId: 'sk-1',
        parentNodeId: 'hv-1',
        sortOrder: 4,
        ebene: 'stromkreis',
        bezeichnung: 'Steckdosen Werkstatt Nord',
        nummer: 'F1',
        istRcbo: false,
        ausgeschlossen: false,
        zurueckgestellt: false,
        fields: {
          'stromkreis.polzahl': '1~',
          'stromkreis.schutzeinrichtung.art': 'LS',
          'stromkreis.schutzeinrichtung.nennstrom': 16,
        },
        qualifiers: {},
        measurementMeta: {},
        vorjahr: {
          'stromkreis.r_iso': { value: 500, qualifier: '>', unit: 'MOhm' },
          'stromkreis.z_s': { value: 0.44, qualifier: '=', unit: 'Ohm' },
        },
      },
    ],
    paPoints: [
      {
        pointId: 'pa-1',
        nodeId: 'obj-1',
        art: 'HPA',
        bezeichnung: 'HES an Wasserleitung',
        messwertOhm: 0.08,
        qualifier: '=',
        instrumentId: 'inst-1',
        status: 'io',
      },
    ],
    checklistAnswers: [],
    defects:
      protokollTyp === 'folgepruefung'
        ? [
            {
              defectId: 'old-def-1',
              vorprotokollDefectId: 'old-def-1',
              altmangelStatus: 'weiterhin_offen',
              titel: 'Fehlende Stromkreisbeschriftung in UV1',
              beschreibung: 'Aus Vorprotokoll PR-2022-0042',
              ortText: 'UV1 Werkstatt',
              klasseVorschlagTablet: 'gering',
              erzeugtGefahrenhinweis: false,
              attachmentIds: [],
              createdAt: '2022-11-10T10:00:00Z',
            },
          ]
        : [],
    attachments: [],
    signatures: [],
    hasLocalChanges: true,
  };
}
