package mpv5.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.opensagres.xdocreport.document.IXDocReport;
import fr.opensagres.xdocreport.document.registry.XDocReportRegistry;
import fr.opensagres.xdocreport.template.TemplateEngineKind;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * OpenDocument text templates (.ott) are imported as text documents (.odt)
 */
class OttTemplateTest {

    @TempDir
    Path tmp;

    private File odt() throws Exception {
        File f = tmp.resolve("invoice.odt").toFile();
        try (InputStream in = OttTemplateTest.class.getResourceAsStream("/extra/templates/invoice.odt")) {
            Files.copy(in, f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return f;
    }

    /**
     * The bundled invoice template saved as text template, as LibreOffice
     * does: the template media type in mimetype and the manifest
     */
    private File ott() throws Exception {
        File f = tmp.resolve("Rechnung_Vorlage.ott").toFile();
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(odt()));
                ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                byte[] data = in.readAllBytes();
                if (e.getName().equals("mimetype")) {
                    data = TemplateImportService.OTT_MIMETYPE.getBytes(StandardCharsets.US_ASCII);
                } else if (e.getName().equals("META-INF/manifest.xml")) {
                    data = new String(data, StandardCharsets.UTF_8)
                            .replace("\"" + TemplateImportService.ODT_MIMETYPE + "\"", "\"" + TemplateImportService.OTT_MIMETYPE + "\"")
                            .getBytes(StandardCharsets.UTF_8);
                }
                out.putNextEntry(new ZipEntry(e.getName()));
                out.write(data);
                out.closeEntry();
            }
        }
        return f;
    }

    private static IXDocReport load(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            return XDocReportRegistry.getRegistry().loadReport(in, TemplateEngineKind.Velocity);
        }
    }

    @Test
    void fileNames() {
        assertTrue(TemplateImportService.isTemplateFileName("a.odt"));
        assertTrue(TemplateImportService.isTemplateFileName("A.OTT"));
        assertFalse(TemplateImportService.isTemplateFileName("a.docx"));
        assertFalse(TemplateImportService.isTemplateFileName(null));
        assertEquals("Rechnung", TemplateImportService.defaultTemplateName("dir/Rechnung.ott"));
    }

    @Test
    void ottIsNotLoadedAsIs() throws Exception {
        File ott = ott();
        assertThrows(Exception.class, () -> load(ott), "XDocReport fills only text documents");
    }

    @Test
    void ottConvertedToOdt() throws Exception {
        File ott = ott();
        File odt = TemplateImportService.toOdt(ott);
        assertNotEquals(ott, odt);
        assertTrue(odt.getName().endsWith(".odt"));
        try (ZipFile z = new ZipFile(odt)) {
            ZipEntry first = z.entries().nextElement();
            assertEquals("mimetype", first.getName(), "mimetype must be the first entry");
            assertEquals(ZipEntry.STORED, first.getMethod(), "mimetype must not be compressed");
            assertEquals(TemplateImportService.ODT_MIMETYPE,
                    new String(z.getInputStream(first).readAllBytes(), StandardCharsets.US_ASCII));
            String manifest = new String(z.getInputStream(z.getEntry("META-INF/manifest.xml")).readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(manifest.contains(TemplateImportService.OTT_MIMETYPE));
            assertTrue(z.getEntry("content.xml") != null && z.getEntry("styles.xml") != null);
        }
        assertEquals("ODT", load(odt).getKind());
        //the table of positions is found as in the .odt
        assertEquals(TemplateColumns.detect(odt(), null).format, TemplateColumns.detect(odt, null).format);
    }

    @Test
    void ownFieldNameWithHyphenIsFilled() throws Exception {
        String fodt = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document"
                + " xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\""
                + " office:version=\"1.2\" office:mimetype=\"application/vnd.oasis.opendocument.text\">"
                + "<office:body><office:text><text:p>[contact.property.liefer-zeit]</text:p><text:p>[no-field]</text:p>"
                + "</office:text></office:body></office:document>";
        File f = tmp.resolve("hyphen.odt").toFile();
        Files.write(f.toPath(), TemplateImportService.fodtToOdt(fodt.getBytes(StandardCharsets.UTF_8)));
        IXDocReport report = load(f);
        report.addPreprocessor("content.xml", mpv5.utils.xdocreport.YabsODTPreprocessor.INSTANCE);
        fr.opensagres.xdocreport.template.IContext context = report.createContext();
        context.put("contact.property.liefer-zeit", "2 Wochen");
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        report.process(context, out);
        File filled = tmp.resolve("hyphen-filled.odt").toFile();
        Files.write(filled.toPath(), out.toByteArray());
        try (ZipFile z = new ZipFile(filled)) {
            String xml = new String(z.getInputStream(z.getEntry("content.xml")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(xml.contains("2 Wochen"), xml);
            assertFalse(xml.contains("liefer-zeit"), xml);
            assertTrue(xml.contains("[no-field]"), "text in brackets stays: " + xml);
        }
    }

    @Test
    void odtUnchanged() throws Exception {
        File odt = odt();
        assertSame(odt, TemplateImportService.toOdt(odt));
    }

    @Test
    void notAPackage() throws Exception {
        assertThrows(Exception.class, () -> TemplateImportService.ottToOdt(new ByteArrayInputStream(new byte[]{1, 2, 3})));
    }

    @Test
    void collectsOttFromSelectionAndZip() throws Exception {
        File ott = ott();
        File zip = tmp.resolve("t.zip").toFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("sub/Angebot.ott"));
            out.write(Files.readAllBytes(ott.toPath()));
            out.closeEntry();
        }
        List<TemplateImportService.ExtractedTemplate> l = TemplateImportService.collectOdtFiles(new File[]{ott, zip});
        assertEquals(2, l.size());
        assertEquals("Rechnung_Vorlage.ott", l.get(0).displayName);
        assertEquals("Angebot.ott", l.get(1).displayName);
        assertEquals(TemplateImportService.OTT_MIMETYPE, TemplateImportService.packageMimetype(l.get(1).file));
    }
}
