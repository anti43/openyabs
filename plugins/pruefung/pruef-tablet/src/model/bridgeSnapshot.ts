import type {
  DefectRecord,
  InspectionOrderState,
  Level,
  MandatoryScreening,
  PlantNode,
  Qualifier,
  RoleAssignments,
} from './types';

/**
 * Order snapshot the plugin puts on the bridge (bridge_orders.order_snapshot_json) and the
 * tablet receives when it reserves the order. Contract: BridgeOrderSnapshot.java in the plugin;
 * example: plugins/pruefung/specs/bridge_order_snapshot_example.json (both tested against it).
 */
export const BRIDGE_SNAPSHOT_VERSION = 1;

type ProtocolType = InspectionOrderState['protokollTyp'];
type NetSystem = InspectionOrderState['netzsystem'];

const PROTOCOL_TYPES: ProtocolType[] = [
  'hauptpruefung',
  'folgepruefung',
  'nachpruefung',
  'bestandsaufnahme',
  'kaufberatung',
];
const LEVELS: Level[] = ['objekt', 'bereich', 'verteiler', 'rcd', 'stromkreis'];
const NET_SYSTEMS: NetSystem[] = ['TN-S', 'TN-C-S', 'TN-C', 'TT', 'IT'];

export class BridgeSnapshotError extends Error {}

type Json = Record<string, unknown>;

const isObj = (v: unknown): v is Json => typeof v === 'object' && v !== null && !Array.isArray(v);
const str = (v: unknown, fallback = ''): string => (typeof v === 'string' ? v : fallback);
const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/** Measured values are stored as {wert, qualifikator}; master data as plain values. */
function splitValue(v: unknown): { value: unknown; qualifier?: Qualifier } {
  if (isObj(v) && 'wert' in v) {
    const q = v.qualifikator;
    return { value: v.wert, qualifier: q === '>' || q === '<' || q === '=' ? q : undefined };
  }
  return { value: v };
}

function toNode(k: Json): PlantNode {
  const ebene = str(k.ebene) as Level;
  if (!LEVELS.includes(ebene)) {
    throw new BridgeSnapshotError(`Unbekannte Ebene im Anlagenbaum: ${String(k.ebene)}`);
  }
  const fields: Record<string, unknown> = {};
  const qualifiers: Record<string, Qualifier> = {};
  for (const [key, raw] of Object.entries(isObj(k.daten) ? k.daten : {})) {
    const { value, qualifier } = splitValue(raw);
    fields[key] = value;
    if (qualifier) {
      qualifiers[key] = qualifier;
    }
  }
  const vorjahr: NonNullable<PlantNode['vorjahr']> = {};
  for (const [key, raw] of Object.entries(isObj(k.vorjahr) ? k.vorjahr : {})) {
    const { value, qualifier } = splitValue(raw);
    const n = num(value);
    if (n !== null) {
      vorjahr[key] = { value: n, qualifier };
    }
  }
  return {
    nodeId: str(k.nodeId),
    parentNodeId: typeof k.parentNodeId === 'string' ? k.parentNodeId : null,
    sortOrder: num(k.sortOrder) ?? 0,
    ebene,
    bezeichnung: str(k.bezeichnung),
    nummer: str(k.nummer),
    istRcbo: k.istRcbo === true,
    ausgeschlossen: k.ausgeschlossen === true,
    ausschlussGrund: typeof k.ausschlussGrund === 'string' ? k.ausschlussGrund : undefined,
    zurueckgestellt: false,
    fields,
    qualifiers,
    measurementMeta: {},
    vorjahr: Object.keys(vorjahr).length > 0 ? vorjahr : undefined,
  };
}

function toOldDefect(m: Json, createdAt: string): DefectRecord {
  const status = m.altmangelStatus;
  return {
    defectId: str(m.defectId),
    nodeId: typeof m.nodeId === 'string' ? m.nodeId : undefined,
    vorprotokollDefectId: str(m.vorprotokollDefectId),
    altmangelStatus: status === 'behoben' || status === 'neu' ? status : 'weiterhin_offen',
    titel: str(m.titel),
    beschreibung: str(m.beschreibung),
    ortText: str(m.ortText),
    klasseVorschlagTablet: str(m.klasse),
    erzeugtGefahrenhinweis: false,
    attachmentIds: [],
    createdAt,
  };
}

/**
 * Builds the tablet's order state from a reserved order's bridge snapshot.
 *
 * @param inspector name and qualification of the inspector from the tablet profile
 * @throws BridgeSnapshotError for another snapshot version or an unknown protocol type, so a
 *   tablet never captures an order with the wrong rules (e.g. measuring in a Kaufberatung)
 */
export function orderFromBridgeSnapshot(
  snapshotJson: string,
  inspector: { name: string; qualifikation: string },
): InspectionOrderState {
  let s: unknown;
  try {
    s = JSON.parse(snapshotJson);
  } catch {
    throw new BridgeSnapshotError('Auftrags-Snapshot ist kein gültiges JSON.');
  }
  if (!isObj(s)) {
    throw new BridgeSnapshotError('Auftrags-Snapshot ist kein Objekt.');
  }
  if (s.snapshotVersion !== BRIDGE_SNAPSHOT_VERSION) {
    throw new BridgeSnapshotError(
      `Auftrags-Snapshot Version ${String(s.snapshotVersion)} wird nicht unterstützt ` +
        `(erwartet ${BRIDGE_SNAPSHOT_VERSION}) – bitte App aktualisieren.`,
    );
  }
  const protokollTyp = str(s.protokollTyp) as ProtocolType;
  if (!PROTOCOL_TYPES.includes(protokollTyp)) {
    throw new BridgeSnapshotError(`Unbekannter Protokolltyp: ${String(s.protokollTyp)}`);
  }
  const orderId = str(s.orderId);
  if (!orderId) {
    throw new BridgeSnapshotError('Auftrags-Snapshot ohne orderId.');
  }

  const obj = isObj(s.objekt) ? s.objekt : {};
  const netz = str(obj.netzsystem) as NetSystem;
  const today = new Date().toISOString().slice(0, 10);
  const pruefbeginn = str(s.pruefbeginn, today);

  const rollen: RoleAssignments = {
    anlagenbetreiber: '',
    prueferName: inspector.name,
    prueferQualifikation: inspector.qualifikation,
    arbeitsverantwortlicherIstPruefer: true,
    anlagenverantwortungUebertragen: true,
    ...(isObj(s.rollen) ? (s.rollen as Partial<RoleAssignments>) : {}),
  };
  if (!rollen.prueferName) {
    rollen.prueferName = inspector.name;
    rollen.prueferQualifikation = inspector.qualifikation;
  }
  const pflichtabfrage: MandatoryScreening = {
    medizinischeBereicheVorhanden: false,
    medizinischeRaumgruppenDokumentiert: false,
    exBereicheVorhanden: false,
    ...(isObj(s.pflichtabfrage) ? (s.pflichtabfrage as Partial<MandatoryScreening>) : {}),
  };

  return {
    orderId,
    objektId: str(s.objektId),
    objektBezeichnung: str(obj.bezeichnung),
    standortAdresse: str(obj.standortAdresse),
    ansprechpartner: typeof obj.ansprechpartner === 'string' ? obj.ansprechpartner : undefined,
    gebaeudetyp: typeof obj.gebaeudetyp === 'string' ? obj.gebaeudetyp : undefined,
    paketUuid: str(s.paketUuid),
    rechtsrahmenId: str(s.rechtsrahmenId),
    protokollTyp,
    vorprotokollId: typeof s.vorprotokollId === 'string' ? s.vorprotokollId : undefined,
    status: 'reserviert',
    pruefbeginn,
    pruefende: pruefbeginn,
    errichtungsjahr: num(obj.errichtungsjahr),
    errichtungsjahrGeschaetzt: obj.errichtungsjahrGeschaetzt === true,
    netzsystem: NET_SYSTEMS.includes(netz) ? netz : 'TN-C-S',
    nennspannungGegenErde: num(obj.nennspannungGegenErde) ?? 230,
    nennspannungAussenleiter: num(obj.nennspannungAussenleiter) ?? 400,
    netzfrequenz: num(obj.netzfrequenz) ?? 50,
    rollen,
    pflichtabfrage,
    stickyDefaults: { instrumentId: '', pruefspannungV: 500, rIsoMessart: 'aktiv_gegen_pe', zsNoTrip: false },
    nodes: (Array.isArray(s.knoten) ? s.knoten : []).filter(isObj).map(toNode),
    paPoints: [],
    checklistAnswers: [],
    defects: (Array.isArray(s.altmaengel) ? s.altmaengel : []).filter(isObj).map((m) => toOldDefect(m, pruefbeginn)),
    attachments: [],
    signatures: [],
    hasLocalChanges: false,
  };
}
