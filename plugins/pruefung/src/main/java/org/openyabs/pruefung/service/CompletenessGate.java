/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.pruefung.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.openyabs.pruefung.engine.ConditionEvaluator.TruthValue;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.ChecklistAnswerRecord;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.MeasuringInstrument;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.PaPointRecord;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.model.VisualSurvey;
import org.openyabs.pruefung.service.RuleEvaluationService.EvalOutcome;
import org.openyabs.pruefung.service.RuleEvaluationService.OrderEvaluationReport;
import org.openyabs.pruefung.service.RuleEvaluationService.RuleEvalItem;

/**
 * Completeness Gate (Vollständigkeits-Gate, Section 5 of specification).
 * Finalization of an inspection protocol is strictly blocked unless every
 * requirement is satisfied.
 */
public final class CompletenessGate {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final class GateResult {

        public final boolean passed;
        public final List<String> blockers;

        public GateResult(List<String> blockers) {
            this.blockers = Collections.unmodifiableList(new ArrayList<String>(blockers));
            this.passed = this.blockers.isEmpty();
        }
    }

    private CompletenessGate() {
    }

    public static GateResult check(OrderAggregate agg, OrderEvaluationReport eval, LocalDate referenceDate) {
        return check(agg, eval, referenceDate, null);
    }

    /**
     * @param catalog variable catalog (to recognize measured values); null = bundled catalog
     */
    public static GateResult check(OrderAggregate agg, OrderEvaluationReport eval, LocalDate referenceDate,
            VariableCatalog catalog) {
        if (agg.order.protokollTyp.ohneMessungen()) {
            return checkVisualSurvey(agg, catalog == null ? VariableCatalog.loadBundled() : catalog);
        }
        List<String> blockers = new ArrayList<String>();
        LocalDate ref = referenceDate == null ? LocalDate.now() : referenceDate;

        // 1. Released, fully verified rule package (no draft mode)
        if (agg.rulePackage == null) {
            blockers.add("Kein Regelpaket zugeordnet.");
        } else {
            if (!"freigegeben".equals(agg.rulePackage.status) || agg.rulePackage.unverifiedCount > 0) {
                blockers.add("Regelpaket '" + agg.rulePackage.paketId + " " + agg.rulePackage.rulesVersion
                        + "' ist im Entwurfsmodus oder nicht freigegeben (unverifiziert: " + agg.rulePackage.unverifiedCount + ").");
            }
        }

        // 2. Calibration check across all instruments referenced by nodes / PA points
        Set<String> usedInstrumentIds = collectUsedInstrumentIds(agg);
        boolean hasExpiredCalibration = false;
        for (String instId : usedInstrumentIds) {
            MeasuringInstrument inst = agg.instrumentsById.get(instId);
            if (inst != null && inst.isCalibrationExpired(ref)) {
                hasExpiredCalibration = true;
                if (isBlank(agg.order.kalibrierungAusnahmeGrund)) {
                    blockers.add("Messmittel '" + inst.label + "' hat abgelaufene Kalibrierung ("
                            + inst.calibrationValidUntil + ") – Freigabe-Begründung erforderlich.");
                }
            }
        }
        if (hasExpiredCalibration && isBlank(agg.order.kalibrierungAusnahmeGrund)) {
            // already reported per instrument
        }

        // 3. Exclusions must be justified, deferred circuits must be cleared, medical Group 0/1 must have operator classification
        for (PlantNodeRecord n : agg.nodes) {
            if (n.ausgeschlossen && isBlank(n.ausschlussGrund)) {
                blockers.add("Ausschluss ohne Begründung am Knoten '" + n.bezeichnung + "'.");
            }
            if (!n.ausgeschlossen && n.zurueckgestellt) {
                blockers.add("Knoten '" + n.bezeichnung + "' ist noch zurückgestellt (später messen).");
            }
            if (!n.ausgeschlossen && "bereich".equals(n.ebene)) {
                JsonNode d = parseJson(n.datenJson);
                if (d != null) {
                    String medGroup = d.path("bereich.medizinische_raumgruppe").asText("");
                    if ("gruppe_0".equals(medGroup) || "gruppe_1".equals(medGroup)) {
                        boolean hasClass = d.path("bereich.betreiber_raumklassifizierung_vorhanden").asBoolean(false);
                        String nachweis = d.path("bereich.betreiber_raumklassifizierung_nachweis").asText("");
                        if (!hasClass || isBlank(nachweis)) {
                            blockers.add("Medizinisch genutzter Bereich '" + n.bezeichnung + "' (" + medGroup
                                    + "): dokumentierte Betreiber-Raumklassifizierung fehlt.");
                        }
                    }
                }
            }
        }

        // 4. Checklist n.p. answers must have justification
        for (ChecklistAnswerRecord a : agg.checklistAnswers) {
            if ("np".equalsIgnoreCase(a.status) && isBlank(a.begruendung)) {
                blockers.add("Checklistenpunkt '" + a.punktId + "' mit Status n.p. hat keine Begründung.");
            }
        }

        // 5. Open UNKLAR conditions & mandatory measurements (with ersatzverfahrenFuer coverage)
        if (eval != null) {
            for (String u : eval.openUnklarItems) {
                blockers.add("Unklare Anwendbarkeitsbedingung (fehlende Angabe): " + u);
            }

            // Index evaluated replacement rules by (nodeId, replacedRuleId)
            Map<String, Boolean> coveredByReplacement = new HashMap<String, Boolean>();
            for (RuleEvalItem item : eval.items) {
                if (item.ersatzverfahrenFuer != null && item.applicability == TruthValue.WAHR
                        && item.measurementPresent && item.outcome != EvalOutcome.NICHT_BEWERTBAR) {
                    coveredByReplacement.put(item.nodeId + "::" + item.ersatzverfahrenFuer, Boolean.TRUE);
                }
            }
            for (RuleEvalItem item : eval.items) {
                if (item.applicability != TruthValue.WAHR || !item.pflichtmessung) {
                    continue;
                }
                if (item.measurementPresent || item.hasNpJustification) {
                    continue;
                }
                if (Boolean.TRUE.equals(coveredByReplacement.get(item.nodeId + "::" + item.ruleId))) {
                    continue;
                }
                blockers.add("Pflichtmessung fehlt ohne n.p.-Begründung oder Ersatzverfahren: "
                        + item.nodeLabel + " / " + item.ruleTitle);
            }

            // 6. Open UNKLAR interval proposals (unless inspector explicitly set & justified interval)
            if (eval.intervalRecommendation != null
                    && "unklar_offen".equals(eval.intervalRecommendation.status)
                    && (agg.order.empfohleneFristMonate == null || isBlank(agg.order.fristBegruendung))) {
                blockers.add("Offener unklarer Prüffristvorschlag (" + eval.intervalRecommendation.openUnklar
                        + ") – fehlende Raumart erfassen oder Prüffrist begründet festlegen.");
            }
        }

        // 7. All defects must be classified
        for (DefectRecord d : agg.defects) {
            if ("behoben".equalsIgnoreCase(d.altmangelStatus)) {
                continue;
            }
            if (isBlank(d.klasseFinal)) {
                blockers.add("Mangel '" + d.titel + "' ist noch nicht abschließend klassifiziert.");
            }
        }

        // 8. Recommended inspection interval & justification
        if (agg.order.empfohleneFristMonate == null || agg.order.empfohleneFristMonate <= 0) {
            blockers.add("Empfohlene Prüffrist fehlt.");
        }
        if (isBlank(agg.order.fristBegruendung)) {
            blockers.add("Begründung der empfohlenen Prüffrist fehlt.");
        }

        // 9. Overall result confirmed by inspector
        if (isBlank(agg.order.gesamtergebnis) || !agg.order.gesamtergebnisBestaetigt) {
            blockers.add("Gesamtergebnis wurde vom Prüfer noch nicht bestätigt.");
        }

        // 10. Inspector signature mandatory; operator signature optional if absence/refusal documented
        boolean hasInspectorSig = false;
        for (SignatureRecord s : agg.signatures) {
            if ("pruefer".equalsIgnoreCase(s.rolle) && !isBlank(s.signerName) && !s.abwesendOderVerweigert) {
                hasInspectorSig = true;
            }
        }
        if (!hasInspectorSig) {
            blockers.add("Unterschrift des Prüfers fehlt.");
        }

        return new GateResult(blockers);
    }

    /**
     * Gate for a report without measurements (visual survey or technical purchase consultation): no rule evaluation, no
     * instruments, no recommended inspection interval, no defect classes of a legal framework,
     * but it must not contain any measured value at all, so the report can never suggest
     * that measurements were made.
     */
    static GateResult checkVisualSurvey(OrderAggregate agg, VariableCatalog catalog) {
        List<String> blockers = new ArrayList<String>();
        String titel = VisualSurvey.titel(agg.order.protokollTyp);
        String andersAnlegen = " – Messwerte entfernen oder den Auftrag als Prüfung (Hauptprüfung) anlegen.";

        // a rule package is optional (checklists for visual inspection); if used it must be released
        if (agg.rulePackage != null
                && (!"freigegeben".equals(agg.rulePackage.status) || agg.rulePackage.unverifiedCount > 0)) {
            blockers.add("Regelpaket '" + agg.rulePackage.paketId + " " + agg.rulePackage.rulesVersion
                    + "' ist im Entwurfsmodus oder nicht freigegeben (unverifiziert: " + agg.rulePackage.unverifiedCount + ").");
        }

        // no measured values of any kind
        if (!collectUsedInstrumentIds(agg).isEmpty()) {
            blockers.add(titel + " enthält Messgeräte-Zuordnungen" + andersAnlegen);
        }
        for (PaPointRecord p : agg.paPoints) {
            if (p.messwertOhm != null) {
                blockers.add(titel + " enthält einen Potentialausgleich-Messwert ('"
                        + p.bezeichnung + "')" + andersAnlegen);
            }
        }
        for (PlantNodeRecord n : agg.nodes) {
            JsonNode d = parseJson(n.datenJson);
            if (d == null || !d.isObject()) {
                continue;
            }
            d.fields().forEachRemaining(e -> {
                VariableCatalog.VariableDef def = catalog.get(e.getKey());
                if (def != null && "messwert".equals(def.rolle) && hasValue(e.getValue())) {
                    blockers.add(titel + " enthält den Messwert '" + e.getKey() + "' am Knoten '"
                            + n.bezeichnung + "'" + andersAnlegen);
                }
            });
        }

        for (PlantNodeRecord n : agg.nodes) {
            if (n.ausgeschlossen && isBlank(n.ausschlussGrund)) {
                blockers.add("Ausschluss ohne Begründung am Knoten '" + n.bezeichnung + "'.");
            }
        }
        for (ChecklistAnswerRecord a : agg.checklistAnswers) {
            if ("np".equalsIgnoreCase(a.status) && isBlank(a.begruendung)) {
                blockers.add("Checklistenpunkt '" + a.punktId + "' mit Status n.p. hat keine Begründung.");
            }
        }
        for (DefectRecord d : agg.defects) {
            if (isBlank(d.titel) || isBlank(d.beschreibung)) {
                blockers.add("Feststellung '" + (isBlank(d.titel) ? d.defectId : d.titel)
                        + "' braucht Titel und Beschreibung.");
            }
        }
        if (isBlank(agg.order.gesamtergebnis) || !agg.order.gesamtergebnisBestaetigt) {
            blockers.add("Zusammenfassung / Gesamteindruck wurde noch nicht bestätigt.");
        }
        boolean hasSig = false;
        for (SignatureRecord s : agg.signatures) {
            if ("pruefer".equalsIgnoreCase(s.rolle) && !isBlank(s.signerName) && !s.abwesendOderVerweigert) {
                hasSig = true;
            }
        }
        if (!hasSig) {
            blockers.add("Unterschrift der Elektrofachkraft fehlt.");
        }
        return new GateResult(blockers);
    }

    private static boolean hasValue(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            return false;
        }
        if (v.isObject()) {
            JsonNode w = v.get("wert");
            return w != null && !w.isNull() && !(w.isTextual() && w.asText().trim().isEmpty());
        }
        return !(v.isTextual() && v.asText().trim().isEmpty());
    }

    private static Set<String> collectUsedInstrumentIds(OrderAggregate agg) {
        Set<String> ids = new HashSet<String>();
        for (PlantNodeRecord n : agg.nodes) {
            JsonNode d = parseJson(n.datenJson);
            if (d != null && d.isObject()) {
                if (d.path("_instrumentId").isTextual()) {
                    ids.add(d.get("_instrumentId").textValue());
                }
                d.fields().forEachRemaining(e -> {
                    if (e.getValue().isObject() && e.getValue().path("instrumentId").isTextual()) {
                        ids.add(e.getValue().get("instrumentId").textValue());
                    }
                });
            }
        }
        agg.paPoints.forEach(p -> {
            if (!isBlank(p.instrumentId)) {
                ids.add(p.instrumentId);
            }
        });
        return ids;
    }

    private static JsonNode parseJson(String s) {
        if (isBlank(s)) {
            return null;
        }
        try {
            return MAPPER.readTree(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
