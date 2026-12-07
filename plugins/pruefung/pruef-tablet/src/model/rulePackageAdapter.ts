import type {
  ChecklistGroupDef,
  Condition,
  FormulaDef,
  FormulaVariable,
  InspectionRule,
  Level,
  RulePackage,
  RuleTable,
} from './types';

/**
 * Converts a released rule package in Format 1.2 (as the bridge delivers it, see
 * plugins/pruefung/specs/regelpaket-1.2.schema.json) into the app's RulePackage view.
 *
 * Only what the tablet uses is mapped: checklists, rules for the orienting on-site warning,
 * tables and the danger-notice text. Rule formulas are made self-contained for the tablet:
 * parameters become number literals (only with the same unit) and referenced formulas are
 * inlined, so the orienting evaluation only needs values from the plant tree. Whatever
 * cannot be resolved stays a variable and evaluates as "nicht bewertbar". The binding
 * evaluation is always done by the plugin.
 */

type Json = Record<string, unknown>;
const isObj = (v: unknown): v is Json => typeof v === 'object' && v !== null && !Array.isArray(v);
const arr = (v: unknown): Json[] => (Array.isArray(v) ? v.filter(isObj) : []);
const str = (v: unknown): string => (typeof v === 'string' ? v : '');

const LEVELS: Level[] = ['objekt', 'bereich', 'verteiler', 'rcd', 'stromkreis'];
const PHASES = ['arbeitsvorbereitung', 'besichtigen', 'erproben'] as const;

export class RulePackageFormatError extends Error {}

function condition(v: unknown): Condition | undefined {
  return isObj(v) && Array.isArray(v.alle) ? (v as Condition) : undefined;
}

/** Replaces the identifier `name` in an expression (outside of "text" literals). */
function replaceName(expr: string, name: string, replacement: string): string {
  return expr
    .split(/("[^"]*")/)
    .map((part, i) =>
      i % 2 === 1 ? part : part.replace(new RegExp(`(?<![A-Za-z0-9_])${name}(?![A-Za-z0-9_(])`, 'g'), replacement),
    )
    .join('');
}

function selfContained(
  formelId: string,
  formeln: Map<string, Json>,
  parameter: Map<string, Json>,
  seen: Set<string> = new Set(),
): FormulaDef | null {
  const f = formeln.get(formelId);
  if (!f || seen.has(formelId)) return null;
  const nextSeen = new Set(seen).add(formelId);
  const berechnung = isObj(f.berechnung) ? f.berechnung : {};
  let ausdruck = str(berechnung.ausdruck);
  const variablen: FormulaVariable[] = [];
  for (const v of arr(berechnung.variablen)) {
    const name = str(v.name);
    const einheit = typeof v.einheit === 'string' ? v.einheit : null;
    const herkunft = str(v.herkunft);
    const ref = str(v.ref);
    if (herkunft === 'parameter') {
      const p = parameter.get(ref);
      if (p && typeof p.wert === 'number' && (p.einheit ?? null) === einheit) {
        ausdruck = replaceName(ausdruck, name, `(${p.wert})`);
        continue;
      }
    } else if (herkunft === 'formel') {
      const sub = selfContained(ref, formeln, parameter, nextSeen);
      const subEinheit = formeln.get(ref)?.ergebnisEinheit ?? null;
      if (sub && subEinheit === einheit) {
        ausdruck = replaceName(ausdruck, name, `(${sub.ausdruck})`);
        for (const sv of sub.variablen) {
          if (!variablen.some((x) => x.name === sv.name)) variablen.push(sv);
        }
        continue;
      }
    }
    variablen.push({
      name,
      // katalog values come from the plant tree; unresolved parameters stay unbound
      quelle: herkunft === 'katalog' ? ref : `__unaufgeloest__.${ref}`,
      typ: einheit ? 'zahl' : 'text',
      einheit,
      qualifikatorErlaubt: herkunft === 'katalog',
    });
  }
  return {
    id: formelId,
    bezeichnung: str(f.bezeichnung),
    ergebnisTyp: f.ergebnisTyp === 'zahl' ? 'zahl' : 'bedingung',
    ausdruck,
    einheit: typeof f.ergebnisEinheit === 'string' ? f.ergebnisEinheit : null,
    variablen,
  };
}

export function rulePackageFromFormat12(canonicalJson: string): RulePackage {
  let root: unknown;
  try {
    root = JSON.parse(canonicalJson);
  } catch {
    throw new RulePackageFormatError('Regelpaket ist kein gültiges JSON.');
  }
  if (!isObj(root) || root.formatVersion !== '1.2' || !isObj(root.paket)) {
    throw new RulePackageFormatError('Regelpaket ist nicht im Format 1.2.');
  }
  const paket = root.paket;
  const formeln = new Map(arr(root.formeln).map((f) => [str(f.id), f]));
  const parameter = new Map(arr(root.parameter).map((p) => [str(p.id), p]));

  const pruefregeln: InspectionRule[] = arr(root.pruefregeln)
    .filter((r) => LEVELS.includes(str(r.ebene) as Level))
    .map((r) => ({
      id: str(r.id),
      bezeichnung: str(r.bezeichnung),
      ebene: str(r.ebene) as Level,
      messgroesse: typeof r.messgroesse === 'string' ? r.messgroesse : undefined,
      pflichtmessung: r.pflichtmessung === true,
      ersatzverfahrenFuer: typeof r.ersatzverfahrenFuer === 'string' ? r.ersatzverfahrenFuer : null,
      anwendbarWenn: condition(r.anwendbarWenn),
      bewertungsFormel: selfContained(str(r.formelId), formeln, parameter) ?? undefined,
    }));

  const checklisten: ChecklistGroupDef[] = [];
  for (const cl of arr(root.checklisten)) {
    const phase = str(cl.phase) as (typeof PHASES)[number];
    const ebene = str(cl.ebene) as Level;
    if (!PHASES.includes(phase) || !LEVELS.includes(ebene)) continue;
    for (const g of arr(cl.gruppen)) {
      checklisten.push({
        id: `${str(cl.id)}/${str(g.id)}`,
        phase,
        ebene,
        titel: `${str(cl.bezeichnung)} – ${str(g.titel)}`,
        punkte: arr(g.punkte).map((p) => ({
          id: str(p.id),
          text: str(p.text),
          anwendbarWenn: condition(p.anwendbarWenn),
          pflichtBegruendungBeiNp: true,
        })),
      });
    }
  }

  const tabellen = arr(root.tabellen) as unknown as RuleTable[];
  const hazardText = arr(root.textbausteine).find((t) => t.verwendung === 'gefahrenhinweis_blatt');

  return {
    formatVersion: '1.2',
    paketId: str(paket.id),
    rulesVersion: str(paket.rulesVersion),
    katalogVersion: str(paket.benoetigtKatalogVersion),
    titel: str(paket.titel),
    vorgaengerPaketId: typeof paket.vorgaengerPaketId === 'string' ? paket.vorgaengerPaketId : null,
    pruefregeln,
    checklisten,
    tabellen,
    gefahrenhinweis_blatt: hazardText
      ? { titel: 'Gefahrenhinweis bei akuter Gefahr', einleitung: '', hinweistext: str(hazardText.text) }
      : undefined,
  };
}

/** Rule package for orders without one (e.g. Bestandsaufnahme without checklists). */
export function emptyRulePackage(): RulePackage {
  return { formatVersion: '1.2', paketId: '–', rulesVersion: '–', katalogVersion: '1.0', pruefregeln: [], checklisten: [] };
}
