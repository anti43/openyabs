/**
 * Plant tree ancestor resolver (wirksam.*, RCBO dual-level, upstream RCD above UV),
 * existential prueffristVorschlaege evaluator, and orienting on-site limit warning helper.
 * Exact parity with PlantTreeResolver.java and shared_test_vectors.json.
 */
import type {
  InspectionRule,
  IntervalProposalDef,
  Level,
  OrientingWarning,
  PlantNode,
  Qualifier,
  RulePackage,
  RuleTable,
  VariableCatalog,
} from '../model/types';
import { evaluateCondition, type FieldResolver, type ResolvedField } from './conditions';
import { type BoundValue, evaluateFormula } from './formulaEvaluator';
import { convertUnit } from './units';

export const ORIENTING_NOTICE_TEXT =
  'Orientierender Vor-Ort-Hinweis – verbindliche Bewertung erfolgt in yabs.';

const LEVEL_RANK: Record<Level, number> = {
  objekt: 0,
  bereich: 1,
  verteiler: 2,
  rcd: 3,
  stromkreis: 4,
};

export interface TreeNodeView {
  id: string;
  ebene: Level;
  istRcbo: boolean;
  fields: Record<string, unknown>;
  qualifiers?: Record<string, Qualifier>;
  children: TreeNodeView[];
  parent?: TreeNodeView;
}

export function linkTreeParents(root: TreeNodeView): TreeNodeView {
  for (const ch of root.children) {
    ch.parent = root;
    linkTreeParents(ch);
  }
  return root;
}

export function buildTreeFromFlatNodes(nodes: PlantNode[]): TreeNodeView | null {
  const byId = new Map<string, TreeNodeView>();
  for (const n of nodes) {
    byId.set(n.nodeId, {
      id: n.nodeId,
      ebene: n.ebene,
      istRcbo: n.istRcbo,
      fields: n.fields ?? {},
      qualifiers: n.qualifiers ?? {},
      children: [],
    });
  }
  let root: TreeNodeView | null = null;
  const sorted = [...nodes].sort((a, b) => a.sortOrder - b.sortOrder);
  for (const n of sorted) {
    const view = byId.get(n.nodeId)!;
    if (n.parentNodeId && byId.has(n.parentNodeId)) {
      const parent = byId.get(n.parentNodeId)!;
      view.parent = parent;
      parent.children.push(view);
    } else if (!root) {
      root = view;
    }
  }
  return root;
}

export function findTreeNode(root: TreeNodeView | null, id: string): TreeNodeView | null {
  if (!root) return null;
  if (root.id === id) return root;
  for (const ch of root.children) {
    const found = findTreeNode(ch, id);
    if (found) return found;
  }
  return null;
}

function providesLevel(node: TreeNodeView, targetLevel: Level): boolean {
  if (node.ebene === targetLevel) return true;
  return node.ebene === 'stromkreis' && node.istRcbo && targetLevel === 'rcd';
}

export function resolveField(
  node: TreeNodeView,
  catalogVarId: string,
  catalog?: VariableCatalog,
): ResolvedField {
  const def = catalog?.variablen.find((v) => v.id === catalogVarId);
  const unit = def?.einheit ?? null;

  if (catalogVarId.startsWith('wirksam.')) {
    const suffix = catalogVarId.slice('wirksam.'.length);
    let sawCandidate = false;
    let lastCandidateId: string | undefined;
    for (let cur: TreeNodeView | undefined = node; cur; cur = cur.parent) {
      if (cur.ebene === 'rcd') continue;
      const candidateKey = `${cur.ebene}.${suffix}`;
      const knownInCatalog = !catalog || catalog.variablen.some((v) => v.id === candidateKey);
      if (knownInCatalog) {
        sawCandidate = true;
        lastCandidateId = cur.id;
        const val = cur.fields[candidateKey];
        if (val !== null && val !== undefined) {
          return { present: true, structurallyAbsent: false, value: val, unit, sourceNodeId: cur.id };
        }
      }
    }
    return sawCandidate
      ? { present: false, structurallyAbsent: false, value: null, unit, sourceNodeId: lastCandidateId }
      : { present: false, structurallyAbsent: true, value: null, unit: null };
  }

  const dot = catalogVarId.indexOf('.');
  const targetLevel = dot > 0 ? (catalogVarId.slice(0, dot) as Level) : null;
  if (!targetLevel || !(targetLevel in LEVEL_RANK)) {
    const v = node.fields[catalogVarId];
    return v !== null && v !== undefined
      ? { present: true, structurallyAbsent: false, value: v, unit, sourceNodeId: node.id }
      : { present: false, structurallyAbsent: false, value: null, unit, sourceNodeId: node.id };
  }

  for (let cur: TreeNodeView | undefined = node; cur; cur = cur.parent) {
    if (providesLevel(cur, targetLevel)) {
      const val = cur.fields[catalogVarId];
      if (val !== null && val !== undefined) {
        return { present: true, structurallyAbsent: false, value: val, unit, sourceNodeId: cur.id };
      }
      return { present: false, structurallyAbsent: false, value: null, unit, sourceNodeId: cur.id };
    }
  }
  return { present: false, structurallyAbsent: true, value: null, unit: null };
}

export function resolveQualifier(node: TreeNodeView, catalogVarId: string): Qualifier {
  if (catalogVarId.startsWith('wirksam.')) {
    const suffix = catalogVarId.slice('wirksam.'.length);
    for (let cur: TreeNodeView | undefined = node; cur; cur = cur.parent) {
      if (cur.ebene === 'rcd') continue;
      const candidateKey = `${cur.ebene}.${suffix}`;
      if (cur.fields[candidateKey] !== null && cur.fields[candidateKey] !== undefined) {
        return cur.qualifiers?.[candidateKey] ?? '=';
      }
    }
    return '=';
  }
  const dot = catalogVarId.indexOf('.');
  const targetLevel = dot > 0 ? (catalogVarId.slice(0, dot) as Level) : null;
  for (let cur: TreeNodeView | undefined = node; cur; cur = cur.parent) {
    if (!targetLevel || providesLevel(cur, targetLevel)) {
      return cur.qualifiers?.[catalogVarId] ?? '=';
    }
  }
  return '=';
}

export function createNodeResolver(node: TreeNodeView, catalog?: VariableCatalog): FieldResolver {
  return (varId: string) => resolveField(node, varId, catalog);
}

export interface OpenUnklarInterval {
  vorschlagId: string;
  knotenId: string;
}

export interface IntervalRecommendation {
  status: 'vorschlag' | 'unklar_offen' | 'standard';
  empfohleneFristMonate: number | null;
  ausloeserVorschlagId: string | null;
  ausloeserKnotenId: string | null;
  offeneUnklar: OpenUnklarInterval[];
}

/**
 * Existential evaluation of prueffristVorschlaege across all areas/distributions.
 */
export function evaluateIntervalProposals(
  standardFristMonate: number | null,
  vorschlaege: IntervalProposalDef[],
  teilbereiche: { knotenId: string; resolver: FieldResolver }[],
  catalog?: VariableCatalog,
): IntervalRecommendation {
  let bestMonths: number | null = null;
  let bestProposalId: string | null = null;
  let bestNodeId: string | null = null;

  const unklarCandidates: { proposal: IntervalProposalDef; knotenId: string }[] = [];

  for (const prop of vorschlaege) {
    for (const tb of teilbereiche) {
      const cond = evaluateCondition(prop.anwendbarWenn, tb.resolver, catalog);
      if (cond.truthValue === 'wahr') {
        if (bestMonths === null || prop.fristMonate < bestMonths) {
          bestMonths = prop.fristMonate;
          bestProposalId = prop.id;
          bestNodeId = tb.knotenId;
        }
      } else if (cond.truthValue === 'unklar') {
        unklarCandidates.push({ proposal: prop, knotenId: tb.knotenId });
      }
    }
  }

  const baseline = bestMonths ?? standardFristMonate ?? Number.POSITIVE_INFINITY;
  const blockingUnklar: OpenUnklarInterval[] = [];
  for (const u of unklarCandidates) {
    if (u.proposal.fristMonate < baseline - 1e-12) {
      blockingUnklar.push({ vorschlagId: u.proposal.id, knotenId: u.knotenId });
    }
  }

  if (blockingUnklar.length > 0) {
    return {
      status: 'unklar_offen',
      empfohleneFristMonate: null,
      ausloeserVorschlagId: null,
      ausloeserKnotenId: null,
      offeneUnklar: blockingUnklar,
    };
  }
  if (bestMonths !== null) {
    return {
      status: 'vorschlag',
      empfohleneFristMonate: bestMonths,
      ausloeserVorschlagId: bestProposalId,
      ausloeserKnotenId: bestNodeId,
      offeneUnklar: [],
    };
  }
  return {
    status: 'standard',
    empfohleneFristMonate: standardFristMonate,
    ausloeserVorschlagId: null,
    ausloeserKnotenId: null,
    offeneUnklar: [],
  };
}

/**
 * Evaluates applicable rules from a RulePackage on a single PlantNode purely for
 * ORIENTING on-site feedback (never binding — binding evaluation happens in yabs).
 */
export function evaluateOrientingWarningsForNode(
  node: TreeNodeView,
  rulePackage: RulePackage | null | undefined,
  catalog?: VariableCatalog,
): OrientingWarning[] {
  const warnings: OrientingWarning[] = [];
  const resolver = createNodeResolver(node, catalog);

  // Plausibility checks per network system (orienting only, no norm thresholds invented)
  const netz = resolveField(node, 'wirksam.netzsystem', catalog).value as string | undefined;
  const zs = node.fields['stromkreis.z_s'];
  const ra = resolveField(node, 'wirksam.erdungswiderstand_RA', catalog).value;
  if (netz === 'TT' && node.ebene === 'stromkreis' && zs !== undefined && zs !== null && (ra === null || ra === undefined)) {
    warnings.push({
      ruleId: 'plausibilitaet-tt-ra',
      ruleTitle: 'TT-Netz Plausibilitätshinweis',
      nodeId: node.id,
      status: 'unklar',
      sollText: 'Erdungswiderstand R_A erfassen',
      istText: 'R_A nicht erfasst',
      hinweis: `TT-Netz aktiv – bitte R_A am Objekt/Verteiler prüfen. ${ORIENTING_NOTICE_TEXT}`,
      isPlausibility: true,
    });
  }
  if (netz === 'IT') {
    warnings.push({
      ruleId: 'plausibilitaet-it-ausschluss',
      ruleTitle: 'IT-System (Out of Scope)',
      nodeId: node.id,
      status: 'warnung',
      sollText: 'Teilbaum ausschließen',
      istText: 'Netzsystem IT',
      hinweis: `IT-Systeme sind nicht Bestandteil dieses Prüfumfangs (Ausschluss dokumentieren). ${ORIENTING_NOTICE_TEXT}`,
      isPlausibility: true,
    });
  }

  if (!rulePackage?.pruefregeln) return warnings;

  const tablesMap: Record<string, RuleTable> = {};
  for (const t of rulePackage.tabellen ?? []) {
    tablesMap[t.id] = t;
  }

  const applicableLevels: Level[] =
    node.ebene === 'stromkreis' && node.istRcbo ? ['stromkreis', 'rcd'] : [node.ebene];

  for (const rule of rulePackage.pruefregeln) {
    if (!applicableLevels.includes(rule.ebene)) continue;
    const cond = evaluateCondition(rule.anwendbarWenn, resolver, catalog);
    if (cond.truthValue === 'falsch') continue;
    if (cond.truthValue === 'unklar') {
      warnings.push({
        ruleId: rule.id,
        ruleTitle: rule.bezeichnung,
        nodeId: node.id,
        status: 'unklar',
        sollText: 'Bedingung unklar',
        istText: `Offene Felder: ${cond.unklarVariables.join(', ')}`,
        hinweis: ORIENTING_NOTICE_TEXT,
      });
      continue;
    }

    const formula = rule.bewertungsFormel ?? rule.formel;
    if (!formula) continue;

    // Bind variables from tree
    const bindings: Record<string, BoundValue> = {};
    for (const v of formula.variablen) {
      const src = v.quelle ?? v.name;
      const rf = resolveField(node, src, catalog);
      const q = resolveQualifier(node, src);
      let val = rf.present ? (rf.value as number | string | boolean | null) : null;
      if (typeof val === 'number' && rf.unit && v.einheit && rf.unit !== v.einheit) {
        val = convertUnit(val, rf.unit, v.einheit);
      }
      bindings[v.name] = { value: val, qualifier: q, unit: v.einheit ?? rf.unit };
    }

    // Optional limit value display
    let sollText = formula.ausdruck;
    if (rule.grenzwertFormel) {
      const gBindings: Record<string, BoundValue> = {};
      for (const v of rule.grenzwertFormel.variablen) {
        const src = v.quelle ?? v.name;
        const rf = resolveField(node, src, catalog);
        let val = rf.present ? (rf.value as number | string | boolean | null) : null;
        if (typeof val === 'number' && rf.unit && v.einheit && rf.unit !== v.einheit) {
          val = convertUnit(val, rf.unit, v.einheit);
        }
        gBindings[v.name] = { value: val, qualifier: '=', unit: v.einheit ?? rf.unit };
      }
      const gRes = evaluateFormula(
        rule.grenzwertFormel.ausdruck,
        'zahl',
        rule.grenzwertFormel.variablen,
        gBindings,
        tablesMap,
      );
      if (gRes.status === 'ok' && gRes.numberValue !== undefined) {
        sollText = `Soll: ${gRes.numberValue.toFixed(2).replace('.', ',')} ${rule.grenzwertFormel.einheit ?? ''}`.trim();
        bindings['grenzwert'] = { value: gRes.numberValue, qualifier: '=', unit: rule.grenzwertFormel.einheit };
      }
    }

    const res = evaluateFormula(
      formula.ausdruck,
      formula.ergebnisTyp,
      formula.variablen,
      bindings,
      tablesMap,
    );

    const measuredVar = formula.variablen[0];
    const measuredBind = measuredVar ? bindings[measuredVar.name] : undefined;
    const istText =
      measuredBind && measuredBind.value !== null && measuredBind.value !== undefined
        ? `${measuredBind.qualifier !== '=' ? measuredBind.qualifier + ' ' : ''}${String(measuredBind.value).replace('.', ',')} ${measuredBind.unit ?? ''}`.trim()
        : '—';

    if (res.status === 'nicht_bewertbar') {
      warnings.push({
        ruleId: rule.id,
        ruleTitle: rule.bezeichnung,
        nodeId: node.id,
        status: 'nicht_bewertbar',
        sollText,
        istText,
        hinweis: `${res.reason ?? 'Wert fehlt / nicht eindeutig'}. ${ORIENTING_NOTICE_TEXT}`,
      });
    } else if (formula.ergebnisTyp === 'bedingung') {
      warnings.push({
        ruleId: rule.id,
        ruleTitle: rule.bezeichnung,
        nodeId: node.id,
        status: res.boolValue ? 'ok' : 'warnung',
        sollText,
        istText,
        hinweis: ORIENTING_NOTICE_TEXT,
      });
    }
  }

  return warnings;
}

/**
 * Computes worst-case value across 3-phase L1/L2/L3 measurements:
 * max for Z_S / R_LO / Z_I; min for R_iso / I_K.
 */
export function computeThreePhaseWorstCase(
  metric: 'max' | 'min',
  l1?: number | null,
  l2?: number | null,
  l3?: number | null,
): number | null {
  const vals = [l1, l2, l3].filter((v): v is number => typeof v === 'number' && Number.isFinite(v));
  if (vals.length === 0) return null;
  return metric === 'max' ? Math.max(...vals) : Math.min(...vals);
}
