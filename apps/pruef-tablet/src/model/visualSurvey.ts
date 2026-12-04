import type { InspectionOrderState } from './types';

/**
 * Report types without measurements: 'bestandsaufnahme' (visuelle Bestandsaufnahme) and
 * 'kaufberatung' (technische Kaufberatung). Only visual inspection, no measurements, no
 * testing. Same wording as the plugin (plugins/pruefung/.../model/VisualSurvey.java); the
 * notice is fixed and cannot be hidden.
 */
export type ReportTypeWithoutMeasurements = 'bestandsaufnahme' | 'kaufberatung';

export const SURVEY_TITLES: Record<ReportTypeWithoutMeasurements, string> = {
  bestandsaufnahme: 'Visuelle Bestandsaufnahme',
  kaufberatung: 'Technische Kaufberatung',
};

export const SURVEY_NOTICE =
  'Wichtiger Hinweis: Dieser Bericht beruht ausschließlich auf einer Besichtigung der elektrischen ' +
  'Anlage. Es sind keine Messungen und keine Erprobungen erfolgt. Der Bericht ist keine Prüfung ' +
  'nach DIN VDE 0105-100 und ersetzt keine Sicherheitsprüfung der elektrischen Anlage (auch keine ' +
  'wiederkehrende Prüfung nach DGUV Vorschrift 3 bzw. BetrSichV). Ohne Messungen sind insbesondere ' +
  'keine Aussagen zur Wirksamkeit der Schutzmaßnahmen möglich (z. B. Abschaltbedingungen, ' +
  'Isolationszustand, Schutzleiterverbindungen, Auslösung von Fehlerstrom-Schutzeinrichtungen).';

export function isWithoutMeasurements(
  order: Pick<InspectionOrderState, 'protokollTyp'>,
): order is Pick<InspectionOrderState, 'protokollTyp'> & { protokollTyp: ReportTypeWithoutMeasurements } {
  return order.protokollTyp === 'bestandsaufnahme' || order.protokollTyp === 'kaufberatung';
}

/** @return the report title for a type without measurements, otherwise null */
export function surveyTitle(order: Pick<InspectionOrderState, 'protokollTyp'>): string | null {
  return isWithoutMeasurements(order) ? SURVEY_TITLES[order.protokollTyp] : null;
}
