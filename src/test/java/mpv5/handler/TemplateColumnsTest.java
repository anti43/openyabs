package mpv5.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import mpv5.globals.Constants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The column format of imported templates, detected from the table xtable1
 * and its headings
 */
class TemplateColumnsTest {

    @TempDir
    Path tmp;

    private File resource(String name) throws Exception {
        File f = tmp.resolve(name).toFile();
        try (InputStream in = TemplateColumnsTest.class.getResourceAsStream("/extra/templates/" + name)) {
            Files.copy(in, f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return f;
    }

    /**
     * Every bundled template comes out with the format it is shipped with
     */
    @Test
    void theBundledTemplatesGetTheirFormat() throws Exception {
        for (Object[] d : FirstStartSetup.DEMO_TEMPLATES) {
            int type = (Integer) d[0];
            String name = String.format("demo-%02d.odt", type);
            TemplateColumns.Detected c = TemplateColumns.detect(resource(name), type);
            if (c == null) {
                //letters, data sheets, contracts: no position table
                continue;
            }
            assertEquals(FirstStartSetup.demoFormat(type), c.format, name + ": " + c);
            assertEquals(c.columns, c.recognised, name + ": every heading recognised: " + c);
        }
        assertEquals(FirstStartSetup.POSITIONS_FORMAT, TemplateColumns.detect(resource("demo-00-ku.odt"), Constants.TYPE_INVOICE).format,
                "small business: no VAT column");
        assertEquals(FirstStartSetup.ITEM_FORMAT, TemplateColumns.detect(resource("invoice.odt"), null).format, "type not known");
        assertNull(TemplateColumns.detect(resource("demo-13.odt"), Constants.TYPE_MASSPRINT), "no xtable1");
    }

    @Test
    void englishAndOtherHeadings() {
        assertEquals("1,2,4,5,7,6", TemplateColumns.resolve(6,
                Arrays.asList("Pos.", "Qty", "Description", "Unit price", "VAT %", "Total"), Constants.TYPE_INVOICE).format);
        assertEquals("11,4,2,3,5,12,6", TemplateColumns.resolve(7,
                Arrays.asList("Art.-Nr.", "Bezeichnung", "Menge", "Einheit", "Einzelpreis", "Rabatt %", "Gesamtpreis"), Constants.TYPE_OFFER).format);
        assertEquals("1,4,2,5,7,8,9", TemplateColumns.resolve(7,
                Arrays.asList("Nr.", "Leistung", "Stunden", "Stundensatz", "MwSt.", "MwSt.-Betrag", "Brutto"), Constants.TYPE_INVOICE).format);
        assertEquals("1,2,4,5,9", TemplateColumns.resolve(5,
                Arrays.asList("Pos", "Anzahl", "Tätigkeit", "Einzelpreis", "Gesamt"), Constants.TYPE_ACTIVITY).format, "activity list: gross total");
        assertEquals(Integer.valueOf(4), TemplateColumns.itemField("Beraterleistung"), "'rate' only as a word of its own");
        assertEquals(Integer.valueOf(5), TemplateColumns.itemField("Rate"));
        assertEquals(Integer.valueOf(7), TemplateColumns.itemField("USt%"));
        assertEquals(Integer.valueOf(7), TemplateColumns.itemField("VAT%"));
        assertEquals(Integer.valueOf(11), TemplateColumns.itemField("Bestell-Nr."));
        assertEquals("6,9,10,1,8,11,12,13,14,15", TemplateColumns.resolve(10,
                Arrays.asList("Date", "Number", "Type", "Name", "Account", "Status", "Net", "Tax", "Gross", "Profit"), Constants.TYPE_JOURNAL).format);
    }

    @Test
    void outerLayoutTableContainingXtable1IsNotMistakenForHeader() {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                + " xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\""
                + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\">"
                + "<office:body><office:text>"
                + "<table:table table:name=\"outer\">"
                + "  <table:table-row>"
                + "    <table:table-cell><text:p>Brutto</text:p></table:table-cell>"
                + "    <table:table-cell>"
                + "      <table:table table:name=\"xtable1\">"
                + "        <table:table-row><table:table-cell/><table:table-cell/></table:table-row>"
                + "      </table:table>"
                + "    </table:table-cell>"
                + "  </table:table-row>"
                + "</table:table>"
                + "</office:text></office:body></office:document-content>";
        TemplateColumns.Detected d = TemplateColumns.detect(xml.getBytes(StandardCharsets.UTF_8), Constants.TYPE_INVOICE);
        assertEquals("4,6", d.format, String.valueOf(d));
        assertEquals(0, d.recognised, String.valueOf(d));
    }

    @Test
    void unknownHeadingsGetTheDefaults() {
        //nothing recognised: the default of the number of columns
        TemplateColumns.Detected none = TemplateColumns.resolve(6, Arrays.asList("A", "B", "C", "D", "E", "F"), Constants.TYPE_INVOICE);
        assertEquals(FirstStartSetup.ITEM_FORMAT, none.format);
        assertEquals(0, none.recognised);
        assertEquals(FirstStartSetup.POSITIONS_FORMAT, TemplateColumns.resolve(5, Collections.emptyList(), Constants.TYPE_INVOICE).format);
        //one unknown: the default not used yet
        assertEquals("1,2,4,5,7,6", TemplateColumns.resolve(6,
                Arrays.asList("Pos", "Anzahl", "???", "Einzelpreis", "USt", "Gesamt"), Constants.TYPE_INVOICE).format);
        //a field twice: the second one gets a default
        TemplateColumns.Detected twice = TemplateColumns.resolve(3, Arrays.asList("Text", "Beschreibung", "Summe"), null);
        assertEquals(3, twice.format.split(",").length);
        assertEquals(2, twice.recognised);
        //more columns than YaBS fills: ten
        assertEquals(10, TemplateColumns.resolve(12, Collections.emptyList(), null).format.split(",").length);
    }

    /**
     * The tables the FODT import builds for [xtable1] (header_table1 and
     * xtable1)
     */
    @Test
    void theTableOfTheFodtImport() throws Exception {
        String fodt = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\""
                + " xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" office:version=\"1.2\"><office:body><office:text>"
                + "<text:p>Rechnung</text:p><text:p>[xtable1]</text:p></office:text></office:body></office:document>";
        byte[] odt = TemplateImportService.fodtToOdt(fodt.getBytes(StandardCharsets.UTF_8));
        byte[] content = null;
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(odt))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (e.getName().equals("content.xml")) {
                    content = z.readAllBytes();
                }
            }
        }
        assertTrue(content != null);
        TemplateColumns.Detected c = TemplateColumns.detect(content, Constants.TYPE_INVOICE);
        assertEquals(FirstStartSetup.ITEM_FORMAT, c.format, String.valueOf(c));
        assertEquals(6, c.recognised, String.valueOf(c));
    }
}
