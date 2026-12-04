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
package mpv5.plugin.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import mpv5.plugin.api.pdfa.PdfADocument;
import mpv5.plugin.api.pdfa.PdfAValidationResult;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FopPdfAServiceTest {

    @TempDir
    Path tempDir;

    private static byte[] samplePng() throws Exception {
        BufferedImage img = new BufferedImage(120, 40, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 120, 40);
        g.setColor(new Color(26, 35, 50));
        g.drawLine(10, 30, 110, 10);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void rendersMultiPagePdfA3bWithEmbeddedJsonAndPassesVeraPdf() throws Exception {
        List<List<String>> rows = new ArrayList<List<String>>();
        for (int i = 1; i <= 50; i++) {
            rows.add(List.of("F" + i, "Steckdosen Raum " + i, "NYM-J 3x1,5", "B16", "> 500 MOhm", "0,42 Ohm", "i.O."));
        }
        String snapshotJson = "{\"protocol\":\"TEST-2026-0001\",\"synthetic\":true,\"circuits\":50}";
        byte[] png = samplePng();

        PdfADocument doc = PdfADocument.builder("Synthetischer Prüfbericht")
                .author("Testbüro")
                .subject("PDF/A-3b API-Test")
                .header("Muster-Elektrotechnik | Musterstraße 1, 12345 Musterstadt", "TEST-2026-0001")
                .footerLeft("Regelpaket: synthetic v1.0 | Datei-Integritätsprüfsumme: abcdef")
                .watermark("UNVERIFIZIERTES REGELWERK – NICHT PRODUKTIV VERWENDEN")
                .heading(1, "Prüfbericht (Synthetisches Testdokument)")
                .keyValues("Stammdaten",
                        "Objekt", "Verwaltungsgebäude Nord",
                        "Prüfzeitraum", "2026-12-01 bis 2026-12-02",
                        "Netzsystem", "TN-C-S")
                .table("Messtabelle mit Seitenumbruch und wiederholtem Kopf",
                        List.of("Nr.", "Bezeichnung", "Leitung", "Schutz", "R_iso", "Z_S", "Bewertung"),
                        List.of(8, 26, 16, 10, 14, 14, 12),
                        rows,
                        true)
                .image("Beispiel-Messfoto", png, "image/png", 60, 25)
                .signatures(List.of(
                        new PdfADocument.SignatureEntry("Prüfer", "Max Prüfer", "2026-12-02, Musterstadt", png, "image/png", null),
                        new PdfADocument.SignatureEntry("Kenntnisnahme Betreiber", "Betreiber", "2026-12-02", null, null,
                                "Betreiber nicht vor Ort – elektronische Übermittlung dokumentiert.")))
                .embedFile("snapshot.json", "application/json", "Kanonischer JSON-Datensnapshot", "Data",
                        snapshotJson.getBytes(StandardCharsets.UTF_8))
                .build();

        File outPdf = tempDir.resolve("report-pdfa3b.pdf").toFile();
        FopPdfAService service = new FopPdfAService();
        service.renderToPdfA3b(doc, outPdf);

        assertTrue(outPdf.isFile() && outPdf.length() > 1000);

        // Verify multi-page output and embedded JSON via PDFBox 3.0.8
        try (PDDocument loaded = Loader.loadPDF(outPdf)) {
            assertTrue(loaded.getNumberOfPages() >= 2, "Expected multi-page PDF, got " + loaded.getNumberOfPages());
            PDEmbeddedFilesNameTreeNode efNode = loaded.getDocumentCatalog().getNames().getEmbeddedFiles();
            assertNotNull(efNode);
            Map<String, PDComplexFileSpecification> names = efNode.getNames();
            assertTrue(names.containsKey("snapshot.json"));
            byte[] extracted = names.get("snapshot.json").getEmbeddedFile().toByteArray();
            assertEquals(snapshotJson, new String(extracted, StandardCharsets.UTF_8));
        }

        // Strict veraPDF ISO 19005-3 (PDF/A-3b) validation
        PdfAValidationResult validation = service.validatePdfA3b(outPdf);
        assertTrue(validation.isCompliant(),
                "PDF/A-3b validation failed with errors: " + validation.errors());
        assertTrue(validation.totalAssertions() > 0);
    }
}
