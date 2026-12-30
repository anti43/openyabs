package mpv5.ui.panels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.opensagres.odfdom.converter.pdf.PdfConverter;
import fr.opensagres.odfdom.converter.pdf.PdfOptions;
import fr.opensagres.xdocreport.document.IXDocReport;
import fr.opensagres.xdocreport.document.odt.ODTConstants;
import fr.opensagres.xdocreport.document.registry.XDocReportRegistry;
import fr.opensagres.xdocreport.template.IContext;
import fr.opensagres.xdocreport.template.TemplateEngineKind;
import fr.opensagres.xdocreport.template.formatter.FieldsMetadata;
import fr.opensagres.xdocreport.template.formatter.NullImageBehaviour;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Template;
import mpv5.globals.Constants;
import mpv5.globals.Messages;
import mpv5.utils.date.DateConverter;
import mpv5.utils.export.Export;
import mpv5.utils.xdocreport.YabsODTPreprocessor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.odftoolkit.odfdom.doc.OdfTextDocument;

class MassPrintPanelTest {

    @Test
    void buildFieldsFormatsDateAndPopulatesSubjectGenderIntroAndContent() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 30, 11, 0, 0);
        Date date = cal.getTime();

        Contact male = new Contact();
        male.setisMale(true);
        HashMap<String, Object> mFields = MassPrintPanel.buildFields(male, "  Winter Info  ", "Hello world", date, "admin");
        assertEquals("Winter Info", mFields.get("massprint.cname"));
        assertEquals("admin", mFields.get("massprint.addedby"));
        assertEquals(DateConverter.getDefDateString(date), mFields.get("massprint.dateadded"));
        assertEquals(Messages.CONTACT_TYPE_MALE.toString(), mFields.get("massprint.gender"));
        assertEquals(Messages.CONTACT_INTRO_MALE.toString(), mFields.get("massprint.intro"));
        assertEquals("Hello world", mFields.get("massprint.content"));

        Contact female = new Contact();
        female.setisMale(false);
        HashMap<String, Object> fFields = MassPrintPanel.buildFields(female, null, null, null, null);
        assertEquals("", fFields.get("massprint.cname"));
        assertEquals("", fFields.get("massprint.dateadded"));
        assertEquals(Messages.CONTACT_TYPE_FEMALE.toString(), fFields.get("massprint.gender"));
        assertEquals(Messages.CONTACT_INTRO_FEMALE.toString(), fFields.get("massprint.intro"));
        assertEquals("", fFields.get("massprint.content"));
    }

    @Test
    void resolveRuleColumnsHandlesQualifiedAndUnqualifiedNames() {
        int[] joined = MassPrintPanel.resolveRuleColumns(new String[]{"items.ids", "contacts.ids", "items.cname", "contacts.cname", "contacts.cnumber"});
        assertEquals(1, joined[0]);
        assertEquals(3, joined[1]);
        assertEquals(4, joined[2]);

        int[] unqualified = MassPrintPanel.resolveRuleColumns(new String[]{"IDS", "CNUMBER", "CNAME"});
        assertEquals(0, unqualified[0]);
        assertEquals(2, unqualified[1]);
        assertEquals(1, unqualified[2]);

        int[] missing = MassPrintPanel.resolveRuleColumns(new String[]{"foo", "bar"});
        assertEquals(-1, missing[0]);
        assertEquals(-1, missing[1]);
        assertEquals(-1, missing[2]);
    }

    @Test
    void safePdfFilenameSanitizesAndDeduplicates() {
        Set<String> used = new HashSet<String>();
        Contact c1 = new Contact();
        c1.setCNumber("KD/001");
        c1.setCname("Muster: GmbH *Test*");
        String f1 = MassPrintPanel.safePdfFilename(c1, used);
        assertTrue(f1.endsWith(".pdf"));
        assertFalse(f1.contains("/"));
        assertFalse(f1.contains(":"));
        assertFalse(f1.contains("*"));

        String f2 = MassPrintPanel.safePdfFilename(c1, used);
        assertTrue(f2.endsWith("_2.pdf"));

        Contact empty = new Contact();
        assertEquals("contact.pdf", MassPrintPanel.safePdfFilename(empty, used));
    }

    @Test
    void externalOdtTemplateLoadsAndMergesMultipleContactsIntoSinglePdf(@TempDir Path tempDir) throws Exception {
        Path odtPath = tempDir.resolve("serienbrief.odt");
        try (InputStream in = MassPrintPanelTest.class.getResourceAsStream("/extra/templates/demo-13.odt")) {
            assertNotNull(in, "demo-13.odt resource must exist");
            Files.copy(in, odtPath);
        }

        Template loaded = MassPrintPanel.loadExternalTemplate(odtPath.toFile());
        assertNotNull(loaded);
        assertEquals(String.valueOf(Constants.TYPE_MASSPRINT), loaded.__getMimetype());
        assertNotNull(loaded.getExFile());
        assertTrue(loaded.getExFile().exists());
        assertNull(MassPrintPanel.loadExternalTemplate(tempDir.resolve("does-not-exist.odt").toFile()));

        Date today = new Date();
        Contact c1 = new Contact();
        c1.setCNumber("KD-1001");
        c1.setCname("Nordlicht Automation GmbH");
        c1.setisMale(false);

        Contact c2 = new Contact();
        c2.setCNumber("KD-1002");
        c2.setCname("Alpenwerk Maschinenbau AG");
        c2.setisMale(true);

        File pdf1 = renderDemoLetter(odtPath, c1, "Jahresendinfo", "Vielen Dank fuer Ihre Zusammenarbeit.", today, tempDir.resolve("p1.pdf").toFile());
        File pdf2 = renderDemoLetter(odtPath, c2, "Jahresendinfo", "Vielen Dank fuer Ihre Zusammenarbeit.", today, tempDir.resolve("p2.pdf").toFile());

        File merged = Export.mergePdfFiles(Arrays.asList(pdf1, pdf2));
        assertNotNull(merged);
        assertTrue(merged.isFile());
        try (PDDocument doc = Loader.loadPDF(merged)) {
            assertTrue(doc.getNumberOfPages() >= 2, "Merged serial letter must contain pages for both contacts");
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("KD-1001"), "Merged PDF must include first contact number");
            assertTrue(text.contains("KD-1002"), "Merged PDF must include second contact number");
            assertTrue(text.contains("Nordlicht Automation GmbH"), "Merged PDF must include first contact name");
            assertTrue(text.contains("Alpenwerk Maschinenbau AG"), "Merged PDF must include second contact name");
            assertTrue(text.contains("Vielen Dank fuer Ihre Zusammenarbeit."), "Merged PDF must include massprint.content");
            assertTrue(text.contains(DateConverter.getDefDateString(today)), "Merged PDF must include formatted massprint.dateadded");
        } finally {
            merged.delete();
        }
    }

    private static File renderDemoLetter(Path odtPath, Contact c, String subject, String body, Date date, File outPdf) throws Exception {
        ByteArrayOutputStream filledOdt = new ByteArrayOutputStream();
        try (InputStream in = Files.newInputStream(odtPath)) {
            IXDocReport report = XDocReportRegistry.getRegistry().loadReport(in, TemplateEngineKind.Velocity);
            report.removePreprocessor(ODTConstants.CONTENT_XML_ENTRY);
            report.addPreprocessor(ODTConstants.CONTENT_XML_ENTRY, YabsODTPreprocessor.INSTANCE);
            report.removePreprocessor(ODTConstants.STYLES_XML_ENTRY);
            report.addPreprocessor(ODTConstants.STYLES_XML_ENTRY, YabsODTPreprocessor.INSTANCE);

            FieldsMetadata meta = report.createFieldsMetadata();
            meta.addFieldAsImage("Barcode.img", NullImageBehaviour.RemoveImageTemplate);
            meta.addFieldAsImage("Code39.img", NullImageBehaviour.RemoveImageTemplate);
            report.setFieldsMetadata(meta);

            IContext ctx = report.createContext();
            HashMap<String, Object> fields = MassPrintPanel.buildFields(c, subject, body, date, "admin");
            fields.put("contact.cnumber", c.__getCNumber());
            fields.put("contact.fullname", c.__getCname());
            fields.put("companyinfo.company", "Musterfirma GmbH");
            for (Map.Entry<String, Object> e : fields.entrySet()) {
                ctx.put(e.getKey(), e.getValue());
            }
            report.process(ctx, filledOdt);
        }
        OdfTextDocument doc = OdfTextDocument.loadDocument(new ByteArrayInputStream(filledOdt.toByteArray()));
        try (FileOutputStream fos = new FileOutputStream(outPdf)) {
            PdfConverter.getInstance().convert(doc, fos, PdfOptions.create());
        }
        return outPdf;
    }
}
