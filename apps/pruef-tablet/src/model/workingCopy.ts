import { orderFromBridgeSnapshot } from './bridgeSnapshot';
import type { InspectionOrderState, PlantNode } from './types';

/**
 * The tablet's encrypted working copy of an order. It is exactly what the final upload sends
 * to the bridge, so it is in the format the plugin reads back
 * (InspectionWorkflowService.applyUploadedPayload: rollen, pflichtabfrage, knoten with
 * daten, paMesspunkte, checklistenAntworten, maengel, unterschriften, anhaenge = links of the
 * encrypted photos / thermal images to node, defect and checklist item). The full app state is
 * kept under `appState` so the order can be reopened after an app restart; the plugin
 * ignores that key.
 */

function nodeDaten(n: PlantNode): Record<string, unknown> {
  const daten: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(n.fields)) {
    const meta = n.measurementMeta[key];
    const qualifier = n.qualifiers[key];
    if (meta || qualifier) {
      // measured value: same shape as the plugin stores and evaluates it
      daten[key] = {
        wert: value,
        qualifikator: qualifier ?? '=',
        ...(meta?.instrumentId ? { instrumentId: meta.instrumentId } : {}),
        ...(meta?.threePhase ? { l1l2l3: meta.threePhase } : {}),
        ...(meta?.noTrip !== undefined ? { noTrip: meta.noTrip } : {}),
        ...(meta?.pruefspannungV !== undefined ? { pruefspannungV: meta.pruefspannungV } : {}),
        ...(meta?.messart ? { messart: meta.messart } : {}),
        ...(meta?.ersatzBegruendung ? { ersatzBegruendung: meta.ersatzBegruendung } : {}),
        ...(meta?.messstelle ? { messstelle: meta.messstelle } : {}),
      };
    } else {
      daten[key] = value;
    }
  }
  return daten;
}

export function toWorkingCopy(order: InspectionOrderState): string {
  const r = order.rollen;
  return JSON.stringify({
    orderId: order.orderId,
    protokollTyp: order.protokollTyp,
    // only the fields the plugin's OrderRoles knows
    rollen: {
      anlagenbetreiber: r.anlagenbetreiber,
      prueferName: r.prueferName,
      prueferQualifikation: r.prueferQualifikation,
      arbeitsverantwortlicherIstPruefer: r.arbeitsverantwortlicherIstPruefer,
      arbeitsverantwortlicherName: r.arbeitsverantwortlicherName ?? '',
      anlagenverantwortungUebertragen: r.anlagenverantwortungUebertragen,
      anlagenverantwortlicherName: r.anlagenverantwortlicherName ?? '',
      anlagenverantwortlicherQualifikation: r.anlagenverantwortlicherQualifikation ?? '',
      vefkName: r.vefkName ?? '',
    },
    pflichtabfrage: order.pflichtabfrage,
    knoten: order.nodes.map((n) => ({
      nodeId: n.nodeId,
      parentNodeId: n.parentNodeId,
      sortOrder: n.sortOrder,
      ebene: n.ebene,
      bezeichnung: n.bezeichnung,
      nummer: n.nummer,
      istRcbo: n.istRcbo,
      ausgeschlossen: n.ausgeschlossen,
      ausschlussGrund: n.ausschlussGrund ?? null,
      zurueckgestellt: n.zurueckgestellt,
      zurueckgestelltNotiz: n.zurueckgestelltNotiz ?? null,
      daten: nodeDaten(n),
    })),
    paMesspunkte: order.paPoints.map((p) => ({
      pointId: p.pointId,
      nodeId: p.nodeId,
      art: p.art,
      bezeichnung: p.bezeichnung,
      messwertOhm: p.messwertOhm,
      qualifikator: p.qualifier,
      instrumentId: p.instrumentId || null,
      status: p.status,
      notiz: p.notiz ?? null,
    })),
    checklistenAntworten: order.checklistAnswers.map((a) => ({
      answerId: a.answerId,
      nodeId: a.nodeId,
      checklisteId: a.checklisteId,
      punktId: a.punktId,
      status: a.status,
      begruendung: a.begruendung ?? null,
      bemerkung: a.bemerkung ?? null,
    })),
    // carried-over defects of the prior protocol are already in yabs
    maengel: order.defects
      .filter((d) => !d.vorprotokollDefectId)
      .map((d) => ({
        defectId: d.defectId,
        nodeId: d.nodeId ?? null,
        checklistePunktId: d.checklistePunktId ?? null,
        titel: d.titel,
        beschreibung: d.beschreibung,
        ortText: d.ortText,
        klasseVorschlag: d.klasseVorschlagTablet,
        erzeugtGefahrenhinweis: d.erzeugtGefahrenhinweis,
      })),
    unterschriften: order.signatures.map((s) => ({
      signatureId: s.signatureId,
      rolle: s.rolle,
      signerName: s.signerName,
      signedAt: s.signedAt,
      ort: s.ort,
      abwesendOderVerweigert: s.abwesendOderVerweigert,
      grund: s.grund ?? null,
    })),
    // the image bytes travel as encrypted chunks with the manifest; here only their links
    anhaenge: order.attachments.map((a) => ({
      attachmentId: a.attachmentId,
      kind: a.kind,
      nodeId: a.nodeId ?? null,
      defectId: a.defectId ?? null,
      checklistePunktId: a.checklistePunktId ?? null,
      titel: a.titel ?? null,
      thermografieLastzustand: a.thermografieLastzustand ?? null,
    })),
    // previews are shown from the vault on demand, never stored in the working copy
    appState: { ...order, attachments: order.attachments.map(({ previewDataUrl: _preview, ...a }) => a) },
  });
}

/**
 * Opens a stored order: the saved app state if the order was worked on already, otherwise
 * the bridge snapshot it was reserved with.
 */
export function fromWorkingCopy(
  json: string,
  inspector: { name: string; qualifikation: string },
): InspectionOrderState {
  const parsed: unknown = JSON.parse(json);
  if (typeof parsed === 'object' && parsed !== null && 'appState' in parsed) {
    return (parsed as { appState: InspectionOrderState }).appState;
  }
  return orderFromBridgeSnapshot(json, inspector);
}
