/**
 * 1:1 TypeScript mirror of the openYabs Prüf-Plugin domain models and
 * Rule Package Format 1.2 / Variable Catalog 1.0 schemas.
 */

export type Level = 'objekt' | 'bereich' | 'verteiler' | 'rcd' | 'stromkreis';

export type Qualifier = '=' | '>' | '<';

export type TruthValue = 'wahr' | 'falsch' | 'unklar';

export type ChecklistStatus = 'offen' | 'io' | 'mangel' | 'nz' | 'np';

export type OldDefectStatus = 'neu' | 'behoben' | 'weiterhin_offen';

export type AttachmentKind = 'photo' | 'thermography' | 'signature' | 'vorab_pdf';

export type SignatureRole = 'pruefer' | 'betreiber' | 'gefahrenhinweis_betreiber';

export type OrderStatus =
  | 'lokal_vorbereitet'
  | 'bereitgestellt'
  | 'reserviert'
  | 'hochgeladen'
  | 'konflikt'
  | 'uebernommen'
  | 'in_bearbeitung'
  | 'final'
  | 'bridge_bereinigt';

export interface VariableDef {
  id: string;
  ebene: Level | 'wirksam';
  typ: 'zahl' | 'code' | 'code_liste' | 'bool' | 'text';
  einheit: string | null;
  qualifikatorErlaubt: boolean;
  werte?: string[];
  vererbung?: string[];
  beschreibung?: string;
}

export interface VariableCatalog {
  katalogVersion: string;
  variablen: VariableDef[];
}

export interface Provenance {
  quelleTyp: string;
  fundstelle: string;
  ausgabedatum: string | null;
  verifiziert: boolean;
  verifiziertVon?: string | null;
  verifiziertAm?: string | null;
}

export interface ConditionAtom {
  variable: string;
  operator: 'in' | 'nicht_in' | '==' | '!=' | '<' | '<=' | '>' | '>=' | 'vorhanden' | 'fehlt';
  werte?: (string | number | boolean)[];
  wert?: string | number | boolean;
  einheit?: string | null;
}

export interface Condition {
  alle?: ConditionAtom[];
  mindestensEins?: ConditionAtom[];
}

export interface FormulaVariable {
  name: string;
  quelle?: string;
  typ: 'zahl' | 'text' | 'bool';
  einheit?: string | null;
  qualifikatorErlaubt?: boolean;
}

export interface FormulaDef {
  id?: string;
  bezeichnung?: string;
  ergebnisTyp: 'zahl' | 'bedingung';
  ausdruck: string;
  einheit?: string | null;
  variablen: FormulaVariable[];
  nachweis?: Provenance;
}

export interface TableKeyDef {
  name: string;
  typ: 'code' | 'zahl';
  einheit?: string | null;
}

export interface TableColDef {
  name: string;
  einheit?: string | null;
}

export interface TableRow {
  schluessel: Record<string, string | number>;
  werte: Record<string, number>;
}

export interface RuleTable {
  id: string;
  bezeichnung?: string;
  schluessel: TableKeyDef[];
  spalten: TableColDef[];
  zeilen: TableRow[];
  nachweis?: Provenance;
}

export interface InspectionRule {
  id: string;
  bezeichnung: string;
  ebene: Level;
  messgroesse?: string;
  pflichtmessung?: boolean;
  ersatzverfahrenFuer?: string | null;
  anwendbarWenn?: Condition;
  grenzwertFormel?: FormulaDef;
  bewertungsFormel?: FormulaDef;
  formel?: FormulaDef;
  hinweisBeiBestandsschutz?: string | null;
  nachweis?: Provenance;
}

export interface ChecklistItemDef {
  id: string;
  nummer?: string;
  text: string;
  anwendbarWenn?: Condition;
  pflichtBegruendungBeiNp?: boolean;
}

export interface ChecklistGroupDef {
  id: string;
  phase: 'arbeitsvorbereitung' | 'besichtigen' | 'erproben';
  ebene: Level;
  titel: string;
  punkte: ChecklistItemDef[];
}

export interface IntervalProposalDef {
  id: string;
  bezeichnung?: string;
  fristMonate: number;
  anwendbarWenn: Condition;
  nachweis?: Provenance;
}

export interface LegalFrameworkDef {
  id: string;
  bezeichnung: string;
  standardFristMonate?: number;
  maengelKlassen: { code: string; bezeichnung: string; gefahr?: boolean }[];
  pdfHinweisTextbausteinIds?: string[];
  prueffristVorschlaege?: IntervalProposalDef[];
}

export interface RulePackage {
  formatVersion: string;
  paketId: string;
  rulesVersion: string;
  katalogVersion: string;
  titel?: string;
  vorgaengerPaketId?: string | null;
  auswahllisten?: Record<string, { code: string; bezeichnung: string; hinweis?: string }[]>;
  tabellen?: RuleTable[];
  pruefregeln?: InspectionRule[];
  checklisten?: ChecklistGroupDef[];
  rechtsrahmen?: LegalFrameworkDef[];
  textbausteine?: Record<string, string>;
  gefahrenhinweis_blatt?: {
    titel: string;
    einleitung: string;
    hinweistext: string;
  };
}

export interface MeasuringInstrument {
  instrumentId: string;
  label: string;
  manufacturer: string;
  model: string;
  serialNumber: string;
  calibrationValidUntil: string; // ISO date YYYY-MM-DD
  uncertaintyPercent?: number;
  isDefault?: boolean;
  active?: boolean;
}

export interface ThreePhaseValues {
  l1?: number | null;
  l2?: number | null;
  l3?: number | null;
}

export interface MeasurementEntry {
  value: number | null;
  unit: string;
  qualifier: Qualifier;
  instrumentId: string;
  threePhase?: ThreePhaseValues;
  messstelle?: string;
  noTrip?: boolean;
  pruefspannungV?: number;
  messart?: 'aktiv_gegen_pe' | 'l_plus_n_gegen_pe' | 'ersatzverfahren';
  ersatzBegruendung?: string;
}

export interface PlantNode {
  nodeId: string;
  parentNodeId: string | null;
  sortOrder: number;
  ebene: Level;
  bezeichnung: string;
  nummer: string;
  istRcbo: boolean;
  ausgeschlossen: boolean;
  ausschlussGrund?: string;
  zurueckgestellt: boolean;
  zurueckgestelltNotiz?: string;
  /** Catalog-keyed values (e.g. stromkreis.r_iso, stromkreis.schutzeinrichtung.nennstrom, rcd.typ, ...) */
  fields: Record<string, unknown>;
  /** Measurement qualifiers keyed by catalog variable ID */
  qualifiers: Record<string, Qualifier>;
  /** Per-field instrument IDs and extra metadata (e.g. L1/L2/L3, No-Trip, 250V) */
  measurementMeta: Record<
    string,
    {
      instrumentId?: string;
      threePhase?: ThreePhaseValues;
      noTrip?: boolean;
      pruefspannungV?: number;
      messart?: string;
      ersatzBegruendung?: string;
      messstelle?: string;
    }
  >;
  /** Optional prior-year measurement values for trend display */
  vorjahr?: Record<string, { value: number; qualifier?: Qualifier; unit?: string }>;
}

export interface PaPoint {
  pointId: string;
  nodeId: string;
  art: 'HPA' | 'ZPA';
  bezeichnung: string;
  messwertOhm: number | null;
  qualifier: Qualifier;
  instrumentId: string;
  status: 'io' | 'mangel' | 'np';
  notiz?: string;
}

export interface ChecklistAnswer {
  answerId: string;
  nodeId: string;
  checklisteId: string;
  punktId: string;
  status: ChecklistStatus;
  begruendung?: string;
  bemerkung?: string;
  updatedAt: string;
}

export interface DefectRecord {
  defectId: string;
  nodeId?: string;
  checklistePunktId?: string;
  vorprotokollDefectId?: string;
  altmangelStatus: OldDefectStatus;
  titel: string;
  beschreibung: string;
  ortText: string;
  klasseVorschlagTablet: string;
  erzeugtGefahrenhinweis: boolean;
  gefahrenhinweis?: {
    sofortmassnahme: string;
    betreiberInformiertArt?: 'unterschrift_vor_ort' | 'abwesend_telefon_email' | 'verweigert_telefon_email';
    betreiberName?: string;
    ort?: string;
    zeitpunkt?: string;
    inhaltsPruefwert?: string;
    notiz?: string;
    vorabPdfErzeugt?: boolean;
  };
  attachmentIds: string[];
  createdAt: string;
}

export interface AttachmentMeta {
  attachmentId: string;
  orderId: string;
  nodeId?: string;
  defectId?: string;
  checklistePunktId?: string;
  kind: AttachmentKind;
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  sha256: string;
  titel?: string;
  thermografieLastzustand?: string;
  markierungenJson?: string;
  /** Preview data URL (in-memory only; encrypted on disk in Rust vault) */
  previewDataUrl?: string;
  createdAt: string;
}

export interface SignatureRecord {
  signatureId: string;
  rolle: SignatureRole;
  signerName: string;
  signedAt: string;
  ort: string;
  abwesendOderVerweigert: boolean;
  grund?: string;
  contentSha256: string;
  dataUrl?: string;
}

export interface RoleAssignments {
  anlagenbetreiber: string;
  prueferName: string;
  prueferQualifikation: string;
  arbeitsverantwortlicherIstPruefer: boolean;
  arbeitsverantwortlicherName?: string;
  arbeitsverantwortlicherQualifikation?: string;
  /** Default true: transferred from operator to inspector for the duration of inspection */
  anlagenverantwortungUebertragen: boolean;
  anlagenverantwortlicherName?: string;
  anlagenverantwortlicherQualifikation?: string;
  vefkName?: string;
  vefkQualifikation?: string;
}

export interface MandatoryScreening {
  medizinischeBereicheVorhanden: boolean;
  /** Per-area operator classification: gruppe_0 | gruppe_1 | gruppe_2 */
  medizinischeRaumgruppenDokumentiert: boolean;
  exBereicheVorhanden: boolean;
  exBereicheNotiz?: string;
  pruefumfangNotiz?: string;
}

export interface StickyDefaults {
  instrumentId: string;
  pruefspannungV: 250 | 500;
  rIsoMessart: 'aktiv_gegen_pe' | 'l_plus_n_gegen_pe';
  zsNoTrip: boolean;
}

export interface InspectionOrderState {
  orderId: string;
  objektId: string;
  objektBezeichnung: string;
  standortAdresse: string;
  ansprechpartner?: string;
  gebaeudetyp?: string;
  paketUuid: string;
  rechtsrahmenId: string;
  /** 'bestandsaufnahme' = visuelle Bestandsaufnahme / technische Kaufberatung (keine Messungen, siehe visualSurvey.ts) */
  protokollTyp: 'hauptpruefung' | 'folgepruefung' | 'nachpruefung' | 'bestandsaufnahme';
  vorprotokollId?: string;
  stammdatenBestaetigt?: boolean;
  status: OrderStatus;
  pruefbeginn: string;
  pruefende: string;
  errichtungsjahr: number | null;
  errichtungsjahrGeschaetzt: boolean;
  netzsystem: 'TN-S' | 'TN-C-S' | 'TN-C' | 'TT' | 'IT';
  nennspannungGegenErde: number;
  nennspannungAussenleiter: number;
  netzfrequenz: number;
  hauptabsicherungArt?: string;
  hauptabsicherungNennstrom?: number;
  rollen: RoleAssignments;
  pflichtabfrage: MandatoryScreening;
  stickyDefaults: StickyDefaults;
  nodes: PlantNode[];
  paPoints: PaPoint[];
  checklistAnswers: ChecklistAnswer[];
  defects: DefectRecord[];
  attachments: AttachmentMeta[];
  signatures: SignatureRecord[];
  lastIntermediateSyncAt?: string;
  uploadedAt?: string;
  hasLocalChanges: boolean;
}

export interface AuditEvent {
  auditId: string;
  orderId: string;
  occurredAt: string;
  actor: string;
  entityType: string;
  entityId: string;
  action: string;
  fieldName?: string;
  oldValue?: string;
  newValue?: string;
  reason?: string;
}

export interface OrientingWarning {
  ruleId: string;
  ruleTitle: string;
  nodeId: string;
  status: 'ok' | 'warnung' | 'unklar' | 'nicht_bewertbar';
  sollText: string;
  istText: string;
  hinweis: string;
  isPlausibility?: boolean;
}
