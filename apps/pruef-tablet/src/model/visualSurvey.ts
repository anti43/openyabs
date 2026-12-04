import type { InspectionOrderState } from './types';

/**
 * Visuelle Bestandsaufnahme / technische Kaufberatung: only visual inspection, no
 * measurements, no testing. Same wording as the plugin
 * (plugins/pruefung/.../model/VisualSurvey.java); the notice is fixed and cannot be hidden.
 */
export const SURVEY_TITLE = 'Visuelle Bestandsaufnahme / technische Kaufberatung';

export const SURVEY_NOTICE =
  'Wichtiger Hinweis: Dieser Bericht beruht ausschließlich auf einer visuellen Bestandsaufnahme ' +
  '(Besichtigen). Es sind keine Messungen und keine Erprobungen erfolgt. Der Bericht ist keine Prüfung ' +
  'nach DIN VDE 0105-100 und ersetzt keine Sicherheitsprüfung der elektrischen Anlage (auch keine ' +
  'wiederkehrende Prüfung nach DGUV Vorschrift 3 bzw. BetrSichV). Ohne Messungen sind insbesondere ' +
  'keine Aussagen zur Wirksamkeit der Schutzmaßnahmen möglich (z. B. Abschaltbedingungen, ' +
  'Isolationszustand, Schutzleiterverbindungen, Auslösung von Fehlerstrom-Schutzeinrichtungen).';

export function isVisualSurvey(order: Pick<InspectionOrderState, 'protokollTyp'>): boolean {
  return order.protokollTyp === 'bestandsaufnahme';
}
