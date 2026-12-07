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
package org.openyabs.pruefung;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.model.VisualSurvey;
import org.openyabs.pruefung.pdfa.FopPdfAService;
import org.openyabs.pruefung.service.CompletenessGate.GateResult;
import org.openyabs.pruefung.service.InspectionWorkflowService;
import org.openyabs.pruefung.service.InspectionWorkflowService.FinalizationOutcome;

/**
 * Reports without measurements (visuelle Bestandsaufnahme, technische Kaufberatung): no
 * measurements, no inspection according to DIN VDE 0105-100, and the report says so on every page.
 */
class VisualSurveyTest {

    @TempDir
    Path tempDir;

    @ParameterizedTest
    @EnumSource(value = ProtocolType.class, names = {"BESTANDSAUFNAHME", "KAUFBERATUNG"})
    void reportWithoutMeasurementsIsFinalizedWithNoticeOnEveryPage(ProtocolType type) throws Exception {
        String db = "vs_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            new JdbcMigrationService(PruefungPlugin.ID, () -> c).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> c);
            LocalArchiveService archive = new LocalArchiveService(PruefungPlugin.ID, tempDir.resolve("archive").toFile(), () -> c);
            InspectionWorkflowService wf = new InspectionWorkflowService(repo, archive, new FopPdfAService(),
                    VariableCatalog.loadBundled(), null);

            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 11;
            obj.bezeichnung = "Einfamilienhaus (Kaufobjekt)";
            obj.standortStrasse = "Lindenweg 3";
            obj.standortPlz = "12345";
            obj.standortOrt = "Musterstadt";
            obj.netzsystem = "TN-C-S";
            obj.errichtungsjahr = 1978;
            obj.errichtungsjahrGeschaetzt = true;
            repo.saveObject(obj);

            // no rule package needed: no limit values are evaluated
            InspectionOrder order = wf.createReportWithoutMeasurements(type, obj.objektId, null,
                    CaptureMode.LOKAL_DIREKT, "Erika Elektro");
            assertEquals(type, order.protokollTyp);
            assertNull(order.rechtsrahmenId);
            String rootId = repo.loadAggregate(order.orderId).nodes.get(0).nodeId;

            // a measured value in a survey blocks finalizing
            PlantNodeRecord circuit = new PlantNodeRecord();
            circuit.orderId = order.orderId;
            circuit.parentNodeId = rootId;
            circuit.sortOrder = 1;
            circuit.ebene = "stromkreis";
            circuit.nummer = "F3";
            circuit.bezeichnung = "Küche Steckdosen";
            circuit.datenJson = "{\"stromkreis.leitungstyp\":\"NYM-J\","
                    + "\"stromkreis.schleifenimpedanz_ZS\":{\"wert\":0.8,\"qualifikator\":\"=\"}}";
            repo.saveNode(circuit);

            DefectRecord finding = new DefectRecord();
            finding.orderId = order.orderId;
            finding.nodeId = circuit.nodeId;
            finding.titel = "Unterverteilung ohne Fehlerstrom-Schutzeinrichtung";
            finding.beschreibung = "Altanlage, Erneuerung der Unterverteilung empfohlen; Kostenschätzung siehe Angebot.";
            finding.ortText = "Keller / UV";
            repo.saveDefect(finding);

            InspectionOrder o = repo.findOrder(order.orderId).orElseThrow();
            o.gesamtergebnis = "Elektroinstallation im Wesentlichen Originalzustand 1978; Modernisierung empfohlen.";
            o.gesamtergebnisBestaetigt = true;
            repo.saveOrder(o);

            SignatureRecord sig = new SignatureRecord();
            sig.orderId = order.orderId;
            sig.rolle = "pruefer";
            sig.signerName = "Erika Elektro";
            sig.signedAt = Instant.now();
            sig.ort = "Musterstadt";
            repo.saveSignature(sig);

            GateResult blocked = wf.checkCompletenessGate(order.orderId, LocalDate.of(2026, 12, 5));
            assertFalse(blocked.passed);
            assertTrue(blocked.blockers.stream().anyMatch(b -> b.contains("stromkreis.schleifenimpedanz_ZS")),
                    blocked.blockers.toString());
            // no interval, no defect class and no instrument are required for a survey
            assertTrue(blocked.blockers.stream().noneMatch(b -> b.contains("Prüffrist") || b.contains("klassifiziert")
                    || b.contains("Regelpaket")), blocked.blockers.toString());

            // without measured values (master data stays) the gate passes
            circuit.datenJson = "{\"stromkreis.leitungstyp\":\"NYM-J\"}";
            repo.saveNode(circuit);
            GateResult ok = wf.checkCompletenessGate(order.orderId, LocalDate.of(2026, 12, 5));
            assertTrue(ok.passed, ok.blockers.toString());

            FinalizationOutcome fin = wf.finalizeOrder(order.orderId, "Erika Elektro", LocalDate.of(2026, 12, 5));
            assertEquals(OrderStatus.FINAL, fin.order().status);
            String range = type == ProtocolType.KAUFBERATUNG ? "PR-KB-2026-" : "PR-BA-2026-";
            assertTrue(fin.order().protokollnummer.startsWith(range), fin.order().protokollnummer);

            File pdf = archive.resolveFile(fin.pdfArchive());
            try (PDDocument d = Loader.loadPDF(pdf)) {
                PDFTextStripper stripper = new PDFTextStripper();
                String all = normalize(stripper.getText(d));
                assertTrue(all.contains(VisualSurvey.titel(type)), all);
                assertTrue(all.contains("Es sind keine Messungen und keine Erprobungen erfolgt"), all);
                assertTrue(all.contains("keine Prüfung nach DIN VDE 0105-100"), all);
                assertFalse(all.contains("Messtabelle"));
                assertFalse(all.contains("Prüffrist"));
                for (int page = 1; page <= d.getNumberOfPages(); page++) {
                    stripper.setStartPage(page);
                    stripper.setEndPage(page);
                    String text = normalize(stripper.getText(d));
                    assertTrue(text.contains(VisualSurvey.HINWEIS_KURZ), "Seite " + page + ": " + text);
                }
            }

            // a survey is no inspection protocol: no follow-up or reinspection from it
            assertThrows(IllegalStateException.class,
                    () -> wf.createFollowUpOrder(order.orderId, null, CaptureMode.LOKAL_DIREKT, "Erika Elektro"));
            assertThrows(IllegalStateException.class,
                    () -> wf.createReinspectionProtocol(order.orderId, "Erika Elektro"));
        }
    }

    @org.junit.jupiter.api.Test
    void twoSeparateTypesWithoutMeasurements() {
        assertTrue(ProtocolType.BESTANDSAUFNAHME.ohneMessungen() && ProtocolType.KAUFBERATUNG.ohneMessungen());
        assertFalse(ProtocolType.HAUPTPRUEFUNG.ohneMessungen() || ProtocolType.FOLGEPRUEFUNG.ohneMessungen()
                || ProtocolType.NACHPRUEFUNG.ohneMessungen());
        assertEquals("Visuelle Bestandsaufnahme", VisualSurvey.titel(ProtocolType.BESTANDSAUFNAHME));
        assertEquals("Technische Kaufberatung", VisualSurvey.titel(ProtocolType.KAUFBERATUNG));
    }

    /**
     * Joins the text lines of the PDF: the renderer may wrap after a hyphen ("0105-" / "100").
     */
    private static String normalize(String pdfText) {
        return pdfText.replaceAll("\\s+", " ").replace("- ", "-");
    }
}
