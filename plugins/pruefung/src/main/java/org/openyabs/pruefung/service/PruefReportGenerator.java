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
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.openyabs.pruefung.archive.ArchiveEntry;
import org.openyabs.pruefung.archive.ArchiveService;
import org.openyabs.pruefung.pdfa.PdfADocument;
import org.openyabs.pruefung.pdfa.PdfAException;
import org.openyabs.pruefung.pdfa.PdfAService;
import org.openyabs.pruefung.pdfa.PdfAValidationResult;
import org.openyabs.pruefung.model.DomainModels.AttachmentRecord;
import org.openyabs.pruefung.model.DomainModels.ChecklistAnswerRecord;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.MeasuringInstrument;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.OrderRoles;
import org.openyabs.pruefung.model.DomainModels.PaPointRecord;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.VisualSurvey;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.service.RuleEvaluationService.OrderEvaluationReport;
import org.openyabs.pruefung.service.RuleEvaluationService.RuleEvalItem;

/**
 * Generates DIN A4 PDF/A-3b inspection reports (with embedded canonical JSON
 * snapshot and {@code CompanyInfo} letterhead) and 1-page PDF/A-3b hazard
 * notices ({@code Gefahrenhinweis}), automatically validating every output with
 * veraPDF via Teil A {@link PdfAService}.
 */
public final class PruefReportGenerator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    public static final String DRAFT_WATERMARK = "UNVERIFIZIERTES REGELWERK – NICHT PRODUKTIV VERWENDEN";

    private final PdfAService pdfAService;
    private final ArchiveService archiveService;

    public PruefReportGenerator(PdfAService pdfAService, ArchiveService archiveService) {
        this.pdfAService = pdfAService;
        this.archiveService = archiveService;
    }

    /**
     * Generates and veraPDF-validates the complete DIN A4 PDF/A-3b inspection
     * report (or compact reinspection report for {@code NACHPRUEFUNG}).
     */
    public PdfAValidationResult generateInspectionReportPdfA3b(
            OrderAggregate agg,
            OrderEvaluationReport eval,
            String canonicalSnapshotJson,
            String snapshotSha256,
            File targetPdf) {

        if (agg.order.protokollTyp.ohneMessungen()) {
            return generateVisualSurveyReportPdfA3b(agg, canonicalSnapshotJson, snapshotSha256, targetPdf);
        }
        boolean draft = agg.rulePackage == null
                || !"freigegeben".equals(agg.rulePackage.status)
                || agg.rulePackage.unverifiedCount > 0;
        JsonNode pkg = parseJson(agg.rulePackage == null ? null : agg.rulePackage.canonicalJson);
        OrderRoles roles = parseRoles(agg.order.rollenJson);

        String title = agg.order.protokollTyp == ProtocolType.NACHPRUEFUNG
                ? "Nachprüfungsprotokoll (Mängelbeseitigung)"
                : "Prüfbericht – Wiederkehrende Prüfung ortsfester elektrischer Anlagen";
        String protoRef = (agg.order.protokollnummer != null ? agg.order.protokollnummer : "ENTWURF")
                + " (v" + agg.order.versionNr + ")";

        PdfADocument.Builder b = PdfADocument.builder(title)
                .withCompanyLetterhead(protoRef)
                .subject("Wiederkehrende Prüfung ortsfester elektrischer Anlagen")
                .footerLeft("Regelpaket: "
                        + (agg.rulePackage != null ? agg.rulePackage.paketId + " " + agg.rulePackage.rulesVersion
                        + " (" + shortHash(agg.rulePackage.sha256) + ")" : "–")
                        + " | Datei-Integritätsprüfsumme: " + shortHash(snapshotSha256));

        if (draft) {
            b.watermark(DRAFT_WATERMARK);
        }

        // 1. Cover & Master Data
        b.heading(1, title);
        if (agg.order.protokollTyp == ProtocolType.NACHPRUEFUNG && agg.order.hauptprotokollId != null) {
            b.callout("Nachprüfung zum Hauptprotokoll-ID: " + agg.order.hauptprotokollId
                    + (agg.order.versionGrund != null ? " (" + agg.order.versionGrund + ")" : ""),
                    "#1A2332", "#EEF4FA");
        } else if (agg.order.versionNr > 1 && agg.order.versionGrund != null) {
            b.callout("Korrekturversion v" + agg.order.versionNr + " – Begründung: " + agg.order.versionGrund,
                    "#1A2332", "#EEF4FA");
        }

        String period = (agg.order.pruefbeginn != null ? agg.order.pruefbeginn.toString() : "–")
                + (agg.order.pruefende != null && !agg.order.pruefende.equals(agg.order.pruefbeginn)
                ? " bis " + agg.order.pruefende : "");
        String siteAddr = agg.object == null ? "–" : joinNonEmpty(", ",
                agg.object.standortStrasse,
                joinNonEmpty(" ", agg.object.standortPlz, agg.object.standortOrt));
        String errichtungsjahrText = "–";
        if (agg.object != null && agg.object.errichtungsjahr != null) {
            errichtungsjahrText = agg.object.errichtungsjahr
                    + (agg.object.errichtungsjahrGeschaetzt ? " (geschätzt – keine Bestandsunterlagen vorhanden)" : "")
                    + (agg.object.errichtungsnorm != null && !agg.object.errichtungsnorm.isEmpty()
                    ? ", " + agg.object.errichtungsnorm : "");
        }

        b.keyValues("Objekt & Auftragsdaten",
                "Protokollnummer", protoRef,
                "Prüfzeitraum", period,
                "Objekt / Anlage", agg.object != null ? safe(agg.object.bezeichnung) : "–",
                "Standortadresse", siteAddr.isEmpty() ? "–" : siteAddr,
                "Ansprechpartner vor Ort", agg.object != null
                        ? joinNonEmpty(" / ", agg.object.ansprechpartnerName, agg.object.ansprechpartnerTelefon) : "–",
                "Errichtungsjahr (Objekt)", errichtungsjahrText,
                "Netzsystem (Objekt)", agg.object != null ? safe(agg.object.netzsystem) : "–",
                "Rechtsrahmen", resolveLegalFrameworkLabel(pkg, agg.order.rechtsrahmenId));

        // Roles
        String avText = roles.anlagenverantwortungUebertragen
                ? "Für die Dauer der Prüfung vom Betreiber an den Prüfer übertragen (" + safe(roles.prueferName) + ")"
                : joinNonEmpty(" – ", roles.anlagenverantwortlicherName, roles.anlagenverantwortlicherQualifikation);
        String arbvText = roles.arbeitsverantwortlicherIstPruefer
                ? safe(roles.prueferName) + " (identisch mit Prüfer)"
                : safe(roles.arbeitsverantwortlicherName);
        List<Map.Entry<String, String>> roleRows = new ArrayList<Map.Entry<String, String>>();
        roleRows.add(Map.entry("Anlagenbetreiber", safe(roles.anlagenbetreiber)));
        roleRows.add(Map.entry("Prüfer / Qualifikation", joinNonEmpty(" – ", roles.prueferName, roles.prueferQualifikation)));
        roleRows.add(Map.entry("Arbeitsverantwortlicher", arbvText));
        roleRows.add(Map.entry("Anlagenverantwortlicher", avText));
        if (roles.vefkName != null && !roles.vefkName.trim().isEmpty()) {
            roleRows.add(Map.entry("vEFK", roles.vefkName));
        }
        b.keyValues("Verantwortlichkeiten & Rollen", roleRows);

        // Rule-package legal framework text blocks (never hardcoded in PDF template!)
        for (String tbText : resolveLegalFrameworkTexts(pkg, agg.order.rechtsrahmenId)) {
            b.mutedParagraph(tbText);
        }

        // 2. Measuring Instruments (red highlight if expired calibration exception)
        b.heading(2, "Eingesetzte Mess- und Prüfmittel");
        if (agg.order.kalibrierungAusnahmeGrund != null && !agg.order.kalibrierungAusnahmeGrund.trim().isEmpty()) {
            b.callout("ACHTUNG – Kalibrierungsausnahme dokumentiert: " + agg.order.kalibrierungAusnahmeGrund,
                    "#B3261E", "#FCE8E6");
        }
        List<List<String>> instRows = new ArrayList<List<String>>();
        for (MeasuringInstrument inst : agg.instrumentsById.values()) {
            boolean expired = inst.isCalibrationExpired(agg.order.pruefende != null ? agg.order.pruefende : agg.order.pruefbeginn);
            instRows.add(List.of(
                    safe(inst.label),
                    joinNonEmpty(" ", inst.manufacturer, inst.model),
                    safe(inst.serialNumber),
                    (inst.calibrationValidUntil != null ? inst.calibrationValidUntil.toString() : "–")
                    + (expired ? " [ABGELAUFEN]" : "")));
        }
        b.table(null, List.of("Bezeichnung", "Hersteller / Typ", "Seriennummer", "Kalibrierung gültig bis"),
                List.of(28, 28, 22, 22), instRows, true);

        // 3. Potential Equalization (HPA/HES & ZPA)
        if (!agg.paPoints.isEmpty()) {
            b.heading(2, "Potentialausgleich (HPA / HES & ZPA)");
            List<List<String>> paRows = new ArrayList<List<String>>();
            for (PaPointRecord p : agg.paPoints) {
                String val = p.messwertOhm == null ? "–"
                        : ((p.qualifikator != null && !"=".equals(p.qualifikator) ? p.qualifikator + " " : "")
                        + formatNum(p.messwertOhm) + " Ohm");
                paRows.add(List.of(safe(p.art), safe(p.bezeichnung), val, safe(p.status), safe(p.notiz)));
            }
            b.table(null, List.of("Art", "Messstelle / Leiter", "Messwert", "Status", "Bemerkung"),
                    List.of(10, 32, 16, 14, 28), paRows, true);
        }

        // 4. Visual inspection & testing checklists
        if (!agg.checklistAnswers.isEmpty()) {
            b.heading(2, "Sichtprüfung & Erprobung (Checklisten)");
            List<List<String>> clRows = new ArrayList<List<String>>();
            for (ChecklistAnswerRecord a : agg.checklistAnswers) {
                clRows.add(List.of(safe(a.checklisteId), safe(a.punktId), safe(a.status),
                        joinNonEmpty(" / ", a.begruendung, a.bemerkung)));
            }
            b.table(null, List.of("Checkliste", "Prüfpunkt", "Status", "Begründung / Bemerkung"),
                    List.of(22, 26, 12, 40), clRows, true);
        }

        // 5. Measurement table with true page breaks and repeating headers
        b.heading(2, "Messwerte & Anlagenstromkreise");
        Map<String, List<RuleEvalItem>> evalsByNode = new LinkedHashMap<String, List<RuleEvalItem>>();
        if (eval != null) {
            for (RuleEvalItem item : eval.items) {
                evalsByNode.computeIfAbsent(item.nodeId, k -> new ArrayList<RuleEvalItem>()).add(item);
            }
        }
        List<List<String>> measRows = new ArrayList<List<String>>();
        for (PlantNodeRecord n : agg.nodes) {
            if (!"stromkreis".equals(n.ebene) && !"rcd".equals(n.ebene)) {
                continue;
            }
            JsonNode d = parseJson(n.datenJson);
            String nr = safe(n.nummer);
            String bez = safe(n.bezeichnung) + (n.istRcbo ? " [RCBO]" : "");
            String leitung = d == null ? "–" : joinNonEmpty(" ",
                    d.path("stromkreis.leitungstyp").asText(""),
                    d.path("stromkreis.querschnitt").isNumber() ? formatNum(d.get("stromkreis.querschnitt").doubleValue()) + " mm2" : "");
            String schutz = d == null ? "–" : joinNonEmpty(" ",
                    d.path("stromkreis.schutzeinrichtung.art").asText(""),
                    d.path("stromkreis.schutzeinrichtung.charakteristik").asText(""),
                    d.path("stromkreis.schutzeinrichtung.nennstrom").isNumber()
                            ? formatNum(d.get("stromkreis.schutzeinrichtung.nennstrom").doubleValue()) + " A" : "");
            String riso = formatMeasuredField(d, "stromkreis.isolationswiderstand_Riso", "MOhm");
            String zs = formatMeasuredField(d, "stromkreis.schleifenimpedanz_ZS", "Ohm");
            String rlo = formatMeasuredField(d, "stromkreis.schutzleiter_RLO", "Ohm");
            String rcdTa = formatMeasuredField(d, "rcd.ausloesezeit_tA", "ms");
            String statusText = n.ausgeschlossen ? "Ausgeschlossen" : summarizeNodeEval(evalsByNode.get(n.nodeId));
            measRows.add(List.of(nr, bez, leitung.isEmpty() ? "–" : leitung, schutz.isEmpty() ? "–" : schutz,
                    rlo, riso, zs, rcdTa, statusText));
        }
        b.table("Messtabelle (Qualifikatoren > / < werden stets mit ausgewiesen)",
                List.of("Nr.", "Stromkreis / RCD", "Leitung", "Schutz", "R_LO", "R_iso", "Z_S", "t_A", "Ergebnis"),
                List.of(7, 21, 13, 12, 9, 10, 9, 8, 11),
                measRows, true);

        // 6. Defect catalog + embedded photos
        b.heading(2, "Mängelkatalog");
        if (agg.defects.isEmpty()) {
            b.paragraph("Keine Mängel festgestellt.");
        } else {
            List<List<String>> defRows = new ArrayList<List<String>>();
            for (DefectRecord d : agg.defects) {
                defRows.add(List.of(
                        safe(d.klasseFinal != null ? d.klasseFinal : d.klasseVorschlagTablet),
                        safe(d.titel),
                        safe(d.ortText),
                        safe(d.beschreibung)
                        + (d.altmangelStatus != null && !"neu".equals(d.altmangelStatus) ? " [Alt-Mangel: " + d.altmangelStatus + "]" : "")));
            }
            b.table(null, List.of("Klasse", "Mangel", "Ort", "Beschreibung / Status"),
                    List.of(12, 24, 20, 44), defRows, true);

            // Embed defect photos from ArchiveService
            for (AttachmentRecord att : agg.attachments) {
                if (att.defectId != null && ("photo".equals(att.kind) || "thermography".equals(att.kind))) {
                    byte[] imgBytes = loadArchivedBytes(att.archiveId);
                    if (imgBytes != null && imgBytes.length > 0) {
                        b.image("Anhang (" + att.kind + ") – SHA-256: " + shortHash(att.sha256),
                                imgBytes, att.mimeType, 95, 55);
                    }
                }
            }
        }

        // 7. Exclusions
        List<List<String>> exclRows = new ArrayList<List<String>>();
        for (PlantNodeRecord n : agg.nodes) {
            if (n.ausgeschlossen) {
                exclRows.add(List.of(safe(n.ebene), safe(n.bezeichnung), safe(n.ausschlussGrund)));
            }
        }
        if (!exclRows.isEmpty()) {
            b.heading(2, "Ausschlüsse & Prüfumfang-Abgrenzung");
            b.table(null, List.of("Ebene", "Anlagenteil", "Begründung"), List.of(15, 35, 50), exclRows, true);
        }

        // 8. Overall assessment & recommended inspection interval
        b.heading(2, "Gesamtbewertung & empfohlene Prüffrist");
        b.keyValues(null,
                "Gesamtergebnis (durch Prüfer bestätigt)", safe(agg.order.gesamtergebnis),
                "Empfohlene Prüffrist (Vorschlag an den Betreiber)",
                agg.order.empfohleneFristMonate != null ? agg.order.empfohleneFristMonate + " Monate" : "–",
                "Begründung der Prüffrist-Empfehlung", safe(agg.order.fristBegruendung),
                "Regelpaket / Prüfwert (SHA-256 JCS)",
                agg.rulePackage != null
                        ? agg.rulePackage.paketId + " v" + agg.rulePackage.rulesVersion + " | " + agg.rulePackage.sha256
                        : "–",
                "Datei-Integritätsprüfsumme (JSON-Snapshot SHA-256)", safe(snapshotSha256));

        // 9. Signatures
        b.heading(2, "Unterschriften");
        List<PdfADocument.SignatureEntry> sigEntries = new ArrayList<PdfADocument.SignatureEntry>();
        for (SignatureRecord s : agg.signatures) {
            if ("gefahrenhinweis_betreiber".equals(s.rolle)) {
                continue;
            }
            byte[] sigImg = null;
            if (s.attachmentId != null) {
                for (AttachmentRecord a : agg.attachments) {
                    if (s.attachmentId.equals(a.attachmentId)) {
                        sigImg = loadArchivedBytes(a.archiveId);
                        break;
                    }
                }
            }
            String roleLabel = "pruefer".equals(s.rolle) ? "Prüfer" : "Kenntnisnahme Betreiber";
            String datePlace = joinNonEmpty(", ", s.signedAt != null ? TS_FMT.format(s.signedAt) : "", s.ort);
            String missingNote = s.abwesendOderVerweigert ? safe(s.grund) : null;
            sigEntries.add(new PdfADocument.SignatureEntry(roleLabel, safe(s.signerName), datePlace,
                    sigImg, "image/png", missingNote));
        }
        if (!sigEntries.isEmpty()) {
            b.signatures(sigEntries);
        }
        b.mutedParagraph("Hinweis: Elektronisch erfasste Unterschriften stellen einfache elektronische Signaturen dar. "
                + "Die Datei-Integritätsprüfsumme dient der technischen Prüfung auf nachträgliche Dateiänderungen.");

        // 10. Embedded canonical JSON snapshot (PDF/A-3b Associated File)
        if (canonicalSnapshotJson != null && !canonicalSnapshotJson.isEmpty()) {
            b.embedFile("pruefbericht-snapshot.json", "application/json",
                    "Kanonischer JSON-Datensnapshot des Prüfberichts", "Data",
                    canonicalSnapshotJson.getBytes(StandardCharsets.UTF_8));
        }

        pdfAService.renderToPdfA3b(b.build(), targetPdf);
        PdfAValidationResult validation = pdfAService.validatePdfA3b(targetPdf);
        if (!validation.isCompliant()) {
            throw new PdfAException("Erzeugter Prüfbericht besteht veraPDF PDF/A-3b-Prüfung nicht: " + validation.errors());
        }
        return validation;
    }

    /**
     * Report without measurements: visual survey ({@link ProtocolType#BESTANDSAUFNAHME}) or
     * technical purchase consultation ({@link ProtocolType#KAUFBERATUNG}). It states on the cover and in the footer of
     * every page that no measurements were made and that it does not replace a safety
     * inspection according to DIN VDE 0105-100, and it has no sections that only make sense
     * for an inspection: no instruments, no measurement table, no rule results, no
     * recommended inspection interval, no legal framework.
     */
    PdfAValidationResult generateVisualSurveyReportPdfA3b(
            OrderAggregate agg,
            String canonicalSnapshotJson,
            String snapshotSha256,
            File targetPdf) {
        boolean draft = agg.rulePackage != null
                && (!"freigegeben".equals(agg.rulePackage.status) || agg.rulePackage.unverifiedCount > 0);
        OrderRoles roles = parseRoles(agg.order.rollenJson);
        String title = VisualSurvey.titel(agg.order.protokollTyp);
        String protoRef = (agg.order.protokollnummer != null ? agg.order.protokollnummer : "ENTWURF")
                + " (v" + agg.order.versionNr + ")";

        PdfADocument.Builder b = PdfADocument.builder(title)
                .withCompanyLetterhead(protoRef)
                .subject(title)
                .footerLeft(VisualSurvey.HINWEIS_KURZ + " | Datei-Integritätsprüfsumme: " + shortHash(snapshotSha256));
        if (draft) {
            b.watermark(DRAFT_WATERMARK);
        }

        b.heading(1, title);
        b.callout(VisualSurvey.HINWEIS, "#B3261E", "#FCE8E6");
        if (agg.order.versionNr > 1 && agg.order.versionGrund != null) {
            b.callout("Korrekturversion v" + agg.order.versionNr + " – Begründung: " + agg.order.versionGrund,
                    "#1A2332", "#EEF4FA");
        }

        String period = (agg.order.pruefbeginn != null ? agg.order.pruefbeginn.toString() : "–")
                + (agg.order.pruefende != null && !agg.order.pruefende.equals(agg.order.pruefbeginn)
                ? " bis " + agg.order.pruefende : "");
        String siteAddr = agg.object == null ? "" : joinNonEmpty(", ",
                agg.object.standortStrasse,
                joinNonEmpty(" ", agg.object.standortPlz, agg.object.standortOrt));
        String errichtungsjahrText = "–";
        if (agg.object != null && agg.object.errichtungsjahr != null) {
            errichtungsjahrText = agg.object.errichtungsjahr
                    + (agg.object.errichtungsjahrGeschaetzt ? " (geschätzt – keine Bestandsunterlagen vorhanden)" : "");
        }
        b.keyValues("Objekt & Auftragsdaten",
                "Berichtsnummer", protoRef,
                "Datum der Begehung", period,
                "Objekt / Anlage", agg.object != null ? safe(agg.object.bezeichnung) : "–",
                "Standortadresse", siteAddr.isEmpty() ? "–" : siteAddr,
                "Ansprechpartner vor Ort", agg.object != null
                        ? joinNonEmpty(" / ", agg.object.ansprechpartnerName, agg.object.ansprechpartnerTelefon) : "–",
                "Errichtungsjahr (laut Angabe / Augenschein)", errichtungsjahrText,
                "Netzsystem (laut Angabe / Augenschein, nicht messtechnisch ermittelt)",
                agg.object != null ? safe(agg.object.netzsystem) : "–");
        b.keyValues("Beteiligte",
                "Auftraggeber", safe(roles.anlagenbetreiber),
                "Elektrofachkraft / Qualifikation", joinNonEmpty(" – ", roles.prueferName, roles.prueferQualifikation));

        if (!agg.checklistAnswers.isEmpty()) {
            b.heading(2, "Besichtigung (Checklisten)");
            List<List<String>> clRows = new ArrayList<List<String>>();
            for (ChecklistAnswerRecord a : agg.checklistAnswers) {
                clRows.add(List.of(safe(a.checklisteId), safe(a.punktId), safe(a.status),
                        joinNonEmpty(" / ", a.begruendung, a.bemerkung)));
            }
            b.table(null, List.of("Checkliste", "Punkt", "Status", "Begründung / Bemerkung"),
                    List.of(22, 26, 12, 40), clRows, true);
        }

        List<List<String>> nodeRows = new ArrayList<List<String>>();
        for (PlantNodeRecord n : agg.nodes) {
            if (n.ausgeschlossen || "objekt".equals(n.ebene)) {
                continue;
            }
            JsonNode d = parseJson(n.datenJson);
            String angaben = d == null ? "" : joinNonEmpty(", ",
                    joinNonEmpty(" ", d.path("stromkreis.leitungstyp").asText(""),
                            d.path("stromkreis.querschnitt").isNumber()
                                    ? formatNum(d.get("stromkreis.querschnitt").doubleValue()) + " mm2" : ""),
                    joinNonEmpty(" ", d.path("stromkreis.schutzeinrichtung.art").asText(""),
                            d.path("stromkreis.schutzeinrichtung.charakteristik").asText(""),
                            d.path("stromkreis.schutzeinrichtung.nennstrom").isNumber()
                                    ? formatNum(d.get("stromkreis.schutzeinrichtung.nennstrom").doubleValue()) + " A" : ""));
            nodeRows.add(List.of(safe(n.ebene), safe(n.nummer), safe(n.bezeichnung) + (n.istRcbo ? " [RCBO]" : ""),
                    angaben.isEmpty() ? "–" : angaben));
        }
        if (!nodeRows.isEmpty()) {
            b.heading(2, "Vorgefundene Anlagenteile (nur Sichtbefund, ohne Messung)");
            b.table(null, List.of("Ebene", "Nr.", "Bezeichnung", "Angaben (Augenschein / Beschriftung)"),
                    List.of(14, 10, 36, 40), nodeRows, true);
        }

        b.heading(2, "Feststellungen");
        if (agg.defects.isEmpty()) {
            b.paragraph("Bei der Besichtigung wurden keine Auffälligkeiten festgestellt. Diese Aussage bezieht sich "
                    + "nur auf den sichtbaren Zustand und sagt nichts über die Wirksamkeit der Schutzmaßnahmen aus.");
        } else {
            List<List<String>> defRows = new ArrayList<List<String>>();
            for (DefectRecord d : agg.defects) {
                String einstufung = d.klasseFinal != null ? d.klasseFinal : d.klasseVorschlagTablet;
                defRows.add(List.of(safe(einstufung), safe(d.titel), safe(d.ortText), safe(d.beschreibung)));
            }
            b.table(null, List.of("Einstufung", "Feststellung", "Ort", "Beschreibung / Empfehlung"),
                    List.of(12, 24, 20, 44), defRows, true);
            for (AttachmentRecord att : agg.attachments) {
                if (att.defectId != null && ("photo".equals(att.kind) || "thermography".equals(att.kind))) {
                    byte[] imgBytes = loadArchivedBytes(att.archiveId);
                    if (imgBytes != null && imgBytes.length > 0) {
                        b.image("Anhang (" + att.kind + ") – SHA-256: " + shortHash(att.sha256),
                                imgBytes, att.mimeType, 95, 55);
                    }
                }
            }
        }

        List<List<String>> exclRows = new ArrayList<List<String>>();
        for (PlantNodeRecord n : agg.nodes) {
            if (n.ausgeschlossen) {
                exclRows.add(List.of(safe(n.ebene), safe(n.bezeichnung), safe(n.ausschlussGrund)));
            }
        }
        if (!exclRows.isEmpty()) {
            b.heading(2, "Nicht besichtigte Anlagenteile");
            b.table(null, List.of("Ebene", "Anlagenteil", "Begründung"), List.of(15, 35, 50), exclRows, true);
        }

        b.heading(2, "Zusammenfassung / Gesamteindruck");
        b.paragraph(safe(agg.order.gesamtergebnis));
        b.boldParagraph(VisualSurvey.HINWEIS);
        b.keyValues(null,
                "Verwendete Checklisten (Regelpaket)",
                agg.rulePackage != null
                        ? agg.rulePackage.paketId + " v" + agg.rulePackage.rulesVersion + " | " + agg.rulePackage.sha256
                        : "–",
                "Datei-Integritätsprüfsumme (JSON-Snapshot SHA-256)", safe(snapshotSha256));

        b.heading(2, "Unterschriften");
        List<PdfADocument.SignatureEntry> sigEntries = new ArrayList<PdfADocument.SignatureEntry>();
        for (SignatureRecord s : agg.signatures) {
            if ("gefahrenhinweis_betreiber".equals(s.rolle)) {
                continue;
            }
            byte[] sigImg = null;
            if (s.attachmentId != null) {
                for (AttachmentRecord a : agg.attachments) {
                    if (s.attachmentId.equals(a.attachmentId)) {
                        sigImg = loadArchivedBytes(a.archiveId);
                        break;
                    }
                }
            }
            String roleLabel = "pruefer".equals(s.rolle) ? "Elektrofachkraft" : "Kenntnisnahme Auftraggeber";
            String datePlace = joinNonEmpty(", ", s.signedAt != null ? TS_FMT.format(s.signedAt) : "", s.ort);
            sigEntries.add(new PdfADocument.SignatureEntry(roleLabel, safe(s.signerName), datePlace,
                    sigImg, "image/png", s.abwesendOderVerweigert ? safe(s.grund) : null));
        }
        if (!sigEntries.isEmpty()) {
            b.signatures(sigEntries);
        }
        b.mutedParagraph("Hinweis: Elektronisch erfasste Unterschriften stellen einfache elektronische Signaturen dar. "
                + "Die Datei-Integritätsprüfsumme dient der technischen Prüfung auf nachträgliche Dateiänderungen.");

        if (canonicalSnapshotJson != null && !canonicalSnapshotJson.isEmpty()) {
            b.embedFile(agg.order.protokollTyp.dbValue + "-snapshot.json", "application/json",
                    "Kanonischer JSON-Datensnapshot: " + title, "Data",
                    canonicalSnapshotJson.getBytes(StandardCharsets.UTF_8));
        }

        pdfAService.renderToPdfA3b(b.build(), targetPdf);
        PdfAValidationResult validation = pdfAService.validatePdfA3b(targetPdf);
        if (!validation.isCompliant()) {
            throw new PdfAException("Erzeugter Bericht besteht veraPDF PDF/A-3b-Prüfung nicht: " + validation.errors());
        }
        return validation;
    }

    /**
     * Generates and veraPDF-validates the dedicated 1-page PDF/A-3b
     * {@code Gefahrenhinweis} (hazard notice) for acute safety defects.
     */
    public PdfAValidationResult generateHazardNoticePdfA3b(
            OrderAggregate agg,
            List<DefectRecord> hazardDefects,
            File targetPdf) {
        JsonNode pkg = parseJson(agg.rulePackage == null ? null : agg.rulePackage.canonicalJson);
        boolean draft = agg.order.protokollTyp.ohneMessungen()
                ? (agg.rulePackage != null
                        && (!"freigegeben".equals(agg.rulePackage.status) || agg.rulePackage.unverifiedCount > 0))
                : (agg.rulePackage == null
                        || !"freigegeben".equals(agg.rulePackage.status)
                        || agg.rulePackage.unverifiedCount > 0);

        String protoRef = (agg.order.protokollnummer != null ? agg.order.protokollnummer : "ENTWURF")
                + " – GEFAHRENHINWEIS";

        PdfADocument.Builder b = PdfADocument.builder("Gefahrenhinweis – Akute Gefahr")
                .withCompanyLetterhead(protoRef)
                .footerLeft((agg.order.protokollTyp.ohneMessungen()
                        ? "Gefahrenhinweis zum Bericht " + safe(agg.order.protokollnummer) + " | " + VisualSurvey.HINWEIS_KURZ
                        : "Gefahrenhinweis zum Prüfprotokoll " + safe(agg.order.protokollnummer)));

        if (draft) {
            b.watermark(DRAFT_WATERMARK);
        }

        b.callout("GEFAHRENHINWEIS – UNVERZÜGLICHE MASSNAHMEN ERFORDERLICH", "#B3261E", "#FCE8E6");

        String noticeText = findTextBlockByUse(pkg, "gefahrenhinweis_blatt");
        if (!noticeText.isEmpty()) {
            b.paragraph(noticeText);
        }

        b.keyValues("Anlage & Zeitpunkt",
                "Objekt", agg.object != null ? safe(agg.object.bezeichnung) : "–",
                "Standort", agg.object != null ? joinNonEmpty(", ", agg.object.standortStrasse, agg.object.standortOrt) : "–",
                "Protokollnummer", safe(agg.order.protokollnummer));

        List<List<String>> rows = new ArrayList<List<String>>();
        for (DefectRecord d : hazardDefects) {
            rows.add(List.of(
                    safe(d.klasseFinal != null ? d.klasseFinal : d.klasseVorschlagTablet),
                    safe(d.titel),
                    safe(d.ortText),
                    safe(d.beschreibung)));
        }
        b.table("Festgestellte Gefahrenpunkte", List.of("Klasse", "Mangel", "Ort", "Beschreibung"),
                List.of(12, 24, 20, 44), rows, true);

        // Signatures (Prüfer + Betreiber Gefahrenhinweis or documented absence/refusal)
        List<PdfADocument.SignatureEntry> sigs = new ArrayList<PdfADocument.SignatureEntry>();
        for (SignatureRecord s : agg.signatures) {
            if ("pruefer".equals(s.rolle) || "gefahrenhinweis_betreiber".equals(s.rolle)) {
                String label = "pruefer".equals(s.rolle)
                        ? (agg.order.protokollTyp.ohneMessungen() ? "Elektrofachkraft" : "Prüfer")
                        : "Gegenzeichnung Betreiber (Gefahrenhinweis)";
                String dp = joinNonEmpty(", ", s.signedAt != null ? TS_FMT.format(s.signedAt) : "", s.ort);
                sigs.add(new PdfADocument.SignatureEntry(label, safe(s.signerName), dp,
                        null, "image/png", s.abwesendOderVerweigert ? safe(s.grund) : null));
            }
        }
        if (!sigs.isEmpty()) {
            b.signatures(sigs);
        }

        pdfAService.renderToPdfA3b(b.build(), targetPdf);
        PdfAValidationResult validation = pdfAService.validatePdfA3b(targetPdf);
        if (!validation.isCompliant()) {
            throw new PdfAException("Erzeugter Gefahrenhinweis besteht veraPDF PDF/A-3b-Prüfung nicht: " + validation.errors());
        }
        return validation;
    }

    private byte[] loadArchivedBytes(String archiveId) {
        if (archiveService == null || archiveId == null || archiveId.isEmpty()) {
            return null;
        }
        Optional<ArchiveEntry> opt = archiveService.findById(archiveId);
        if (opt.isEmpty()) {
            return null;
        }
        File f = archiveService.resolveFile(opt.get());
        try {
            return f.isFile() ? Files.readAllBytes(f.toPath()) : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static String formatMeasuredField(JsonNode data, String key, String unit) {
        if (data == null || !data.has(key) || data.get(key).isNull()) {
            return "–";
        }
        JsonNode v = data.get(key);
        if (v.isObject() && v.has("wert") && v.get("wert").isNumber()) {
            String q = v.path("qualifikator").asText("=");
            return ("=".equals(q) ? "" : q + " ") + formatNum(v.get("wert").doubleValue()) + " " + unit;
        }
        if (v.isNumber()) {
            return formatNum(v.doubleValue()) + " " + unit;
        }
        return v.asText("–");
    }

    private static String summarizeNodeEval(List<RuleEvalItem> items) {
        if (items == null || items.isEmpty()) {
            return "–";
        }
        boolean hasFail = false;
        boolean hasUnknown = false;
        boolean hasPass = false;
        for (RuleEvalItem it : items) {
            if (it.outcome == RuleEvaluationService.EvalOutcome.NICHT_ERFUELLT) {
                hasFail = true;
            } else if (it.outcome == RuleEvaluationService.EvalOutcome.NICHT_BEWERTBAR) {
                hasUnknown = true;
            } else if (it.outcome == RuleEvaluationService.EvalOutcome.ERFUELLT) {
                hasPass = true;
            }
        }
        if (hasFail) {
            return "Auffällig";
        }
        if (hasUnknown) {
            return "Prüfen";
        }
        return hasPass ? "i.O." : "–";
    }

    private static String resolveLegalFrameworkLabel(JsonNode pkg, String rrId) {
        if (pkg != null && rrId != null) {
            for (JsonNode rr : pkg.path("rechtsrahmen")) {
                if (rrId.equals(rr.path("id").asText())) {
                    return rr.path("bezeichnung").asText(rrId);
                }
            }
        }
        return safe(rrId);
    }

    private static List<String> resolveLegalFrameworkTexts(JsonNode pkg, String rrId) {
        List<String> out = new ArrayList<String>();
        if (pkg == null || rrId == null) {
            return out;
        }
        Map<String, String> blocks = new LinkedHashMap<String, String>();
        for (JsonNode tb : pkg.path("textbausteine")) {
            blocks.put(tb.path("id").asText(), tb.path("text").asText(""));
        }
        for (JsonNode rr : pkg.path("rechtsrahmen")) {
            if (rrId.equals(rr.path("id").asText())) {
                for (JsonNode id : rr.path("pdfHinweisTextbausteinIds")) {
                    String txt = blocks.get(id.asText());
                    if (txt != null && !txt.isEmpty()) {
                        out.add(txt);
                    }
                }
            }
        }
        return out;
    }

    private static String findTextBlockByUse(JsonNode pkg, String verwendung) {
        if (pkg == null) {
            return "";
        }
        for (JsonNode tb : pkg.path("textbausteine")) {
            if (verwendung.equals(tb.path("verwendung").asText())) {
                return tb.path("text").asText("");
            }
        }
        return "";
    }

    private static OrderRoles parseRoles(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new OrderRoles();
        }
        try {
            return MAPPER.readValue(json, OrderRoles.class);
        } catch (Exception e) {
            return new OrderRoles();
        }
    }

    private static JsonNode parseJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static String formatNum(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(java.util.Locale.GERMANY, "%.3f", v).replaceAll("0+$", "").replaceAll(",$", "");
    }

    private static String shortHash(String h) {
        if (h == null || h.length() <= 16) {
            return safe(h);
        }
        return h.substring(0, 16) + "…";
    }

    private static String safe(String s) {
        return s == null || s.trim().isEmpty() ? "–" : s.trim();
    }

    private static String joinNonEmpty(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.trim().isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(sep);
                }
                sb.append(p.trim());
            }
        }
        return sb.toString();
    }
}
