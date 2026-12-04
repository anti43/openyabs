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

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Calendar;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import javax.xml.transform.Result;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.stream.StreamSource;
import mpv5.plugin.api.pdfa.PdfADocument;
import mpv5.plugin.api.pdfa.PdfAException;
import mpv5.plugin.api.pdfa.PdfAService;
import mpv5.plugin.api.pdfa.PdfAValidationResult;
import org.apache.fop.apps.FOUserAgent;
import org.apache.fop.apps.Fop;
import org.apache.fop.apps.FopFactory;
import org.apache.fop.apps.MimeConstants;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.verapdf.gf.foundry.VeraGreenfieldFoundryProvider;
import org.verapdf.pdfa.Foundries;
import org.verapdf.pdfa.PDFAParser;
import org.verapdf.pdfa.PDFAValidator;
import org.verapdf.pdfa.VeraPDFFoundry;
import org.verapdf.pdfa.flavours.PDFAFlavour;
import org.verapdf.pdfa.results.TestAssertion;
import org.verapdf.pdfa.results.ValidationResult;

/**
 * {@link PdfAService} backed by Apache FOP 2.11 (XSL-FO -> PDF/A-3b with
 * embedded TrueType fonts and bundled sRGB ICC profile), Apache PDFBox 3.0.8
 * (PDF/A-3b Associated Files {@code /AF}), and veraPDF 1.30.2 (validation).
 * <p>
 * Does NOT use the legacy xdocreport / iText 2.1.7 pipeline.
 */
public final class FopPdfAService implements PdfAService {

    private static final String FONT_FAMILY = "YabsSans";
    private static volatile boolean veraPdfInitialized;
    private static volatile Path cachedIccProfile;
    private static volatile FopFactory cachedFopFactory;

    @Override
    public void renderToPdfA3b(PdfADocument document, File targetFile) {
        if (document == null) {
            throw new PdfAException("PdfADocument must not be null");
        }
        if (targetFile == null) {
            throw new PdfAException("Target file must not be null");
        }
        if (targetFile.getParentFile() != null) {
            targetFile.getParentFile().mkdirs();
        }

        File intermediate = null;
        try {
            FopFactory fopFactory = getFopFactory();
            FOUserAgent foUserAgent = fopFactory.newFOUserAgent();
            foUserAgent.setCreator("openYabs");
            foUserAgent.setProducer("Apache FOP 2.11 / openYabs");
            foUserAgent.setTitle(document.title());
            if (!document.author().isEmpty()) {
                foUserAgent.setAuthor(document.author());
            }
            if (!document.subject().isEmpty()) {
                foUserAgent.setSubject(document.subject());
            }

            File fopOut = (intermediate = File.createTempFile("yabs-pdfa-", ".pdf"));

            String foXml = buildXslFo(document);
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(fopOut))) {
                Fop fop = fopFactory.newFop(MimeConstants.MIME_PDF, foUserAgent, out);
                TransformerFactory factory = TransformerFactory.newInstance();
                Transformer transformer = factory.newTransformer();
                Result res = new SAXResult(fop.getDefaultHandler());
                transformer.transform(new StreamSource(new StringReader(foXml)), res);
            }

            finalizePdfA3bWithPdfBox(fopOut, targetFile, document);
        } catch (PdfAException e) {
            throw e;
        } catch (Exception e) {
            throw new PdfAException("Failed to render PDF/A-3b: " + e.getMessage(), e);
        } finally {
            if (intermediate != null) {
                intermediate.delete();
            }
        }
    }

    @Override
    public PdfAValidationResult validatePdfA3b(File pdfFile) {
        if (pdfFile == null || !pdfFile.isFile()) {
            throw new PdfAException("PDF file does not exist: " + pdfFile);
        }
        ensureVeraPdfInitialized();
        try {
            VeraPDFFoundry foundry = Foundries.defaultInstance();
            try (PDFAParser parser = foundry.createParser(pdfFile, PDFAFlavour.PDFA_3_B);
                    PDFAValidator validator = foundry.createValidator(PDFAFlavour.PDFA_3_B, false)) {
                ValidationResult result = validator.validate(parser);
                List<String> errors = new ArrayList<String>();
                if (result.getTestAssertions() != null) {
                    for (TestAssertion ta : result.getTestAssertions()) {
                        if (ta.getStatus() == TestAssertion.Status.FAILED) {
                            String rule = ta.getRuleId() == null
                                    ? ""
                                    : (ta.getRuleId().getClause() + "-" + ta.getRuleId().getTestNumber() + ": ");
                            String msg = ta.getErrorMessage() != null && !ta.getErrorMessage().isEmpty()
                                    ? ta.getErrorMessage()
                                    : ta.getMessage();
                            errors.add(rule + msg);
                        }
                    }
                }
                String profile = result.getProfileDetails() == null
                        ? "PDF/A-3B"
                        : result.getProfileDetails().getName();
                return new PdfAValidationResult(
                        result.isCompliant(),
                        profile,
                        result.getTotalAssertions(),
                        errors);
            }
        } catch (Exception e) {
            throw new PdfAException("veraPDF validation failed: " + e.getMessage(), e);
        }
    }

    private static synchronized void ensureVeraPdfInitialized() {
        if (!veraPdfInitialized) {
            VeraGreenfieldFoundryProvider.initialise();
            veraPdfInitialized = true;
        }
    }

    private static void finalizePdfA3bWithPdfBox(File sourcePdf, File targetPdf, PdfADocument document) throws IOException {
        try (PDDocument doc = Loader.loadPDF(sourcePdf)) {
            PDDocumentCatalog catalog = doc.getDocumentCatalog();
            Calendar now = GregorianCalendar.getInstance(TimeZone.getTimeZone("UTC"));
            now.set(Calendar.MILLISECOND, 0);

            // Synchronize Info dictionary and clean ISO 19005-3 XMP packet (predefined schemas only)
            org.apache.pdfbox.pdmodel.PDDocumentInformation info = new org.apache.pdfbox.pdmodel.PDDocumentInformation();
            String creator = "openYabs";
            String producer = "Apache FOP 2.11 / Apache PDFBox 3.0.8";
            info.setTitle(document.title());
            if (!document.author().isEmpty()) {
                info.setAuthor(document.author());
            }
            if (!document.subject().isEmpty()) {
                info.setSubject(document.subject());
            }
            info.setCreator(creator);
            info.setProducer(producer);
            info.setCreationDate(now);
            info.setModificationDate(now);
            doc.setDocumentInformation(info);

            String isoDate = java.time.format.DateTimeFormatter.ISO_INSTANT.format(now.toInstant());
            StringBuilder xmp = new StringBuilder(1024);
            xmp.append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n");
            xmp.append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n");
            xmp.append("  <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n");
            xmp.append("    <rdf:Description rdf:about=\"\" xmlns:pdfaid=\"http://www.aiim.org/pdfa/ns/id/\">\n");
            xmp.append("      <pdfaid:part>3</pdfaid:part>\n");
            xmp.append("      <pdfaid:conformance>B</pdfaid:conformance>\n");
            xmp.append("    </rdf:Description>\n");
            xmp.append("    <rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n");
            xmp.append("      <dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(xmlText(document.title())).append("</rdf:li></rdf:Alt></dc:title>\n");
            if (!document.author().isEmpty()) {
                xmp.append("      <dc:creator><rdf:Seq><rdf:li>").append(xmlText(document.author())).append("</rdf:li></rdf:Seq></dc:creator>\n");
            }
            if (!document.subject().isEmpty()) {
                xmp.append("      <dc:description><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(xmlText(document.subject())).append("</rdf:li></rdf:Alt></dc:description>\n");
            }
            xmp.append("    </rdf:Description>\n");
            xmp.append("    <rdf:Description rdf:about=\"\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\">\n");
            xmp.append("      <xmp:CreatorTool>").append(xmlText(creator)).append("</xmp:CreatorTool>\n");
            xmp.append("      <xmp:CreateDate>").append(isoDate).append("</xmp:CreateDate>\n");
            xmp.append("      <xmp:ModifyDate>").append(isoDate).append("</xmp:ModifyDate>\n");
            xmp.append("    </rdf:Description>\n");
            xmp.append("    <rdf:Description rdf:about=\"\" xmlns:pdf=\"http://ns.adobe.com/pdf/1.3/\">\n");
            xmp.append("      <pdf:Producer>").append(xmlText(producer)).append("</pdf:Producer>\n");
            xmp.append("    </rdf:Description>\n");
            xmp.append("  </rdf:RDF>\n");
            xmp.append("</x:xmpmeta>\n");
            xmp.append("<?xpacket end=\"w\"?>");

            org.apache.pdfbox.pdmodel.common.PDMetadata metadata = new org.apache.pdfbox.pdmodel.common.PDMetadata(doc);
            metadata.importXMPMetadata(xmp.toString().getBytes(StandardCharsets.UTF_8));
            catalog.setMetadata(metadata);

            List<PdfADocument.EmbeddedFile> attachments = document.embeddedFiles();
            if (!attachments.isEmpty()) {
                PDDocumentNameDictionary names = catalog.getNames();
                if (names == null) {
                    names = new PDDocumentNameDictionary(catalog);
                    catalog.setNames(names);
                }
                PDEmbeddedFilesNameTreeNode efTree = names.getEmbeddedFiles();
                Map<String, PDComplexFileSpecification> efMap = new LinkedHashMap<String, PDComplexFileSpecification>();
                if (efTree != null && efTree.getNames() != null) {
                    efMap.putAll(efTree.getNames());
                } else {
                    efTree = new PDEmbeddedFilesNameTreeNode();
                }

                COSArray afArray = new COSArray();
                for (PdfADocument.EmbeddedFile att : attachments) {
                    PDComplexFileSpecification fs = new PDComplexFileSpecification();
                    fs.setFile(att.filename);
                    fs.setFileUnicode(att.filename);
                    fs.setFileDescription(att.description);
                    fs.getCOSObject().setName(COSName.getPDFName("AFRelationship"), att.afRelationship);

                    PDEmbeddedFile ef = new PDEmbeddedFile(doc, new ByteArrayInputStream(att.content), COSName.FLATE_DECODE);
                    ef.setSubtype(att.mimeType);
                    ef.setSize(att.content.length);
                    ef.setCreationDate(now);
                    ef.setModDate(now);

                    fs.setEmbeddedFile(ef);
                    fs.setEmbeddedFileUnicode(ef);

                    efMap.put(att.filename, fs);
                    afArray.add(fs);
                }

                efTree.setNames(efMap);
                names.setEmbeddedFiles(efTree);
                catalog.setNames(names);
                catalog.getCOSObject().setItem(COSName.getPDFName("AF"), afArray);
            }

            doc.save(targetPdf);
        }
    }

    private static synchronized FopFactory getFopFactory() throws Exception {
        if (cachedFopFactory != null) {
            return cachedFopFactory;
        }
        Path icc = extractIccProfile();
        FontSet fonts = discoverTrueTypeFonts();
        if (fonts.regular == null) {
            throw new PdfAException(
                    "No embeddable TrueType sans-serif font found on system (e.g. Liberation Sans, DejaVu Sans, Arial). "
                    + "Install fonts-liberation or DejaVu fonts for PDF/A-3b generation.");
        }

        StringBuilder fopCfg = new StringBuilder();
        fopCfg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        fopCfg.append("<fop version=\"1.0\">\n");
        fopCfg.append("  <strict-configuration>true</strict-configuration>\n");
        fopCfg.append("  <renderers>\n");
        fopCfg.append("    <renderer mime=\"application/pdf\">\n");
        fopCfg.append("      <version>1.7</version>\n");
        fopCfg.append("      <pdf-a-mode>PDF/A-3b</pdf-a-mode>\n");
        fopCfg.append("      <output-profile>").append(xmlAttr(icc.toUri().toString())).append("</output-profile>\n");
        fopCfg.append("      <fonts>\n");
        appendFontEntry(fopCfg, fonts.regular, "normal", "normal");
        appendFontEntry(fopCfg, fonts.bold != null ? fonts.bold : fonts.regular, "normal", "bold");
        appendFontEntry(fopCfg, fonts.italic != null ? fonts.italic : fonts.regular, "italic", "normal");
        appendFontEntry(fopCfg, fonts.boldItalic != null ? fonts.boldItalic : (fonts.bold != null ? fonts.bold : fonts.regular), "italic", "bold");
        fopCfg.append("      </fonts>\n");
        fopCfg.append("    </renderer>\n");
        fopCfg.append("  </renderers>\n");
        fopCfg.append("</fop>\n");

        try (InputStream cfgStream = new ByteArrayInputStream(fopCfg.toString().getBytes(StandardCharsets.UTF_8))) {
            cachedFopFactory = FopFactory.newInstance(new File(".").toURI(), cfgStream);
        }
        return cachedFopFactory;
    }

    private static void appendFontEntry(StringBuilder sb, Path fontFile, String style, String weight) {
        sb.append("        <font embed-url=\"").append(xmlAttr(fontFile.toUri().toString())).append("\" embedding-mode=\"subset\">\n");
        sb.append("          <font-triplet name=\"").append(FONT_FAMILY).append("\" style=\"").append(style).append("\" weight=\"").append(weight).append("\"/>\n");
        sb.append("        </font>\n");
    }

    private static Path extractIccProfile() throws IOException {
        if (cachedIccProfile != null && Files.isRegularFile(cachedIccProfile)) {
            return cachedIccProfile;
        }
        String[] candidates = {"org/apache/fop/pdf/sRGB.icc", "sRGB.icc"};
        ClassLoader cl = FopPdfAService.class.getClassLoader();
        for (String res : candidates) {
            try (InputStream in = cl.getResourceAsStream(res)) {
                if (in != null) {
                    Path tmp = Files.createTempFile("yabs-srgb-", ".icc");
                    tmp.toFile().deleteOnExit();
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                    cachedIccProfile = tmp;
                    return tmp;
                }
            }
        }
        throw new PdfAException("Bundled sRGB.icc color profile not found on classpath");
    }

    private static final class FontSet {

        Path regular;
        Path bold;
        Path italic;
        Path boldItalic;
    }

    private static FontSet discoverTrueTypeFonts() {
        List<Path> dirs = new ArrayList<Path>();
        for (String p : new String[]{
            "/usr/share/fonts/truetype/liberation",
            "/usr/share/fonts/truetype/liberation2",
            "/usr/share/fonts/liberation-sans",
            "/usr/share/fonts/truetype/dejavu",
            "/usr/share/fonts/dejavu",
            "/usr/share/fonts/truetype/noto",
            "/usr/share/fonts/truetype/freefont",
            "/usr/share/fonts",
            "/Library/Fonts",
            "/System/Library/Fonts/Supplemental",
            "C:\\Windows\\Fonts"
        }) {
            Path dir = Path.of(p);
            if (Files.isDirectory(dir)) {
                dirs.add(dir);
            }
        }

        String[][] families = new String[][]{
            {"LiberationSans-Regular.ttf", "LiberationSans-Bold.ttf", "LiberationSans-Italic.ttf", "LiberationSans-BoldItalic.ttf"},
            {"DejaVuSans.ttf", "DejaVuSans-Bold.ttf", "DejaVuSans-Oblique.ttf", "DejaVuSans-BoldOblique.ttf"},
            {"NotoSans-Regular.ttf", "NotoSans-Bold.ttf", "NotoSans-Italic.ttf", "NotoSans-BoldItalic.ttf"},
            {"FreeSans.ttf", "FreeSansBold.ttf", "FreeSansOblique.ttf", "FreeSansBoldOblique.ttf"},
            {"arial.ttf", "arialbd.ttf", "ariali.ttf", "arialbi.ttf"},
            {"Arial.ttf", "Arial Bold.ttf", "Arial Italic.ttf", "Arial Bold Italic.ttf"}
        };

        for (String[] fam : families) {
            Path reg = findFile(dirs, fam[0]);
            if (reg != null) {
                FontSet fs = new FontSet();
                fs.regular = reg;
                fs.bold = findFile(dirs, fam[1]);
                fs.italic = findFile(dirs, fam[2]);
                fs.boldItalic = findFile(dirs, fam[3]);
                return fs;
            }
        }
        // Fallback: any .ttf under system font directories
        FontSet fallback = new FontSet();
        for (Path dir : dirs) {
            try (var stream = Files.walk(dir, 4)) {
                Path any = stream.filter(Files::isRegularFile)
                        .filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ttf"))
                        .findFirst().orElse(null);
                if (any != null) {
                    fallback.regular = any;
                    return fallback;
                }
            } catch (IOException ignored) {
            }
        }
        return fallback;
    }

    private static Path findFile(List<Path> dirs, String targetName) {
        for (Path dir : dirs) {
            Path direct = dir.resolve(targetName);
            if (Files.isRegularFile(direct)) {
                return direct;
            }
            try (var stream = Files.walk(dir, 4)) {
                Path found = stream.filter(Files::isRegularFile)
                        .filter(f -> f.getFileName().toString().equalsIgnoreCase(targetName))
                        .findFirst().orElse(null);
                if (found != null) {
                    return found;
                }
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private static String buildXslFo(PdfADocument doc) {
        String pageWidth = doc.landscape() ? "297mm" : "210mm";
        String pageHeight = doc.landscape() ? "210mm" : "297mm";
        StringBuilder fo = new StringBuilder(8192);
        fo.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        fo.append("<fo:root xmlns:fo=\"http://www.w3.org/1999/XSL/Format\" font-family=\"").append(FONT_FAMILY)
                .append("\" font-size=\"9pt\" xml:lang=\"").append(xmlAttr(doc.language())).append("\">\n");
        fo.append("  <fo:layout-master-set>\n");
        fo.append("    <fo:simple-page-master master-name=\"A4\" page-width=\"").append(pageWidth)
                .append("\" page-height=\"").append(pageHeight)
                .append("\" margin-top=\"12mm\" margin-bottom=\"12mm\" margin-left=\"15mm\" margin-right=\"15mm\">\n");
        fo.append("      <fo:region-body margin-top=\"16mm\" margin-bottom=\"12mm\"/>\n");
        fo.append("      <fo:region-before extent=\"14mm\"/>\n");
        fo.append("      <fo:region-after extent=\"10mm\"/>\n");
        fo.append("    </fo:simple-page-master>\n");
        fo.append("  </fo:layout-master-set>\n");

        fo.append("  <fo:page-sequence master-reference=\"A4\">\n");

        // Header region (letterhead + optional draft watermark banner on every page)
        fo.append("    <fo:static-content flow-name=\"xsl-region-before\">\n");
        if (doc.watermarkText() != null) {
            fo.append("      <fo:block background-color=\"#FCE8E6\" border=\"0.6pt solid #B3261E\" color=\"#B3261E\" ")
                    .append("font-weight=\"bold\" font-size=\"8pt\" text-align=\"center\" padding=\"1.5mm\" margin-bottom=\"1.5mm\">")
                    .append(xmlText(doc.watermarkText())).append("</fo:block>\n");
        }
        fo.append("      <fo:table table-layout=\"fixed\" width=\"100%\" border-bottom=\"0.5pt solid #888888\" padding-bottom=\"1mm\">\n");
        fo.append("        <fo:table-column column-width=\"proportional-column-width(70)\"/>\n");
        fo.append("        <fo:table-column column-width=\"proportional-column-width(30)\"/>\n");
        fo.append("        <fo:table-body><fo:table-row>\n");
        fo.append("          <fo:table-cell><fo:block font-size=\"7.5pt\" color=\"#333333\">")
                .append(xmlText(doc.headerLeft())).append("</fo:block></fo:table-cell>\n");
        fo.append("          <fo:table-cell><fo:block font-size=\"7.5pt\" color=\"#333333\" text-align=\"right\" font-weight=\"bold\">")
                .append(xmlText(doc.headerRight())).append("</fo:block></fo:table-cell>\n");
        fo.append("        </fo:table-row></fo:table-body>\n");
        fo.append("      </fo:table>\n");
        fo.append("    </fo:static-content>\n");

        // Footer region ("Seite X von Y")
        fo.append("    <fo:static-content flow-name=\"xsl-region-after\">\n");
        fo.append("      <fo:table table-layout=\"fixed\" width=\"100%\" border-top=\"0.5pt solid #888888\" padding-top=\"1mm\">\n");
        fo.append("        <fo:table-column column-width=\"proportional-column-width(75)\"/>\n");
        fo.append("        <fo:table-column column-width=\"proportional-column-width(25)\"/>\n");
        fo.append("        <fo:table-body><fo:table-row>\n");
        fo.append("          <fo:table-cell><fo:block font-size=\"7.5pt\" color=\"#555555\">")
                .append(xmlText(doc.footerLeft())).append("</fo:block></fo:table-cell>\n");
        fo.append("          <fo:table-cell><fo:block font-size=\"7.5pt\" color=\"#555555\" text-align=\"right\">")
                .append("Seite <fo:page-number/> von <fo:page-number-citation-last ref-id=\"doc-end\"/>")
                .append("</fo:block></fo:table-cell>\n");
        fo.append("        </fo:table-row></fo:table-body>\n");
        fo.append("      </fo:table>\n");
        fo.append("    </fo:static-content>\n");

        // Body flow
        fo.append("    <fo:flow flow-name=\"xsl-region-body\" id=\"doc-end\">\n");
        for (PdfADocument.Block block : doc.blocks()) {
            appendBlock(fo, block);
        }
        fo.append("    </fo:flow>\n");
        fo.append("  </fo:page-sequence>\n");
        fo.append("</fo:root>\n");
        return fo.toString();
    }

    private static void appendBlock(StringBuilder fo, PdfADocument.Block block) {
        if (block instanceof PdfADocument.HeadingBlock) {
            PdfADocument.HeadingBlock h = (PdfADocument.HeadingBlock) block;
            String size = h.level == 1 ? "14pt" : (h.level == 2 ? "11pt" : "9.5pt");
            String spaceBefore = h.level == 1 ? "4mm" : "3mm";
            fo.append("      <fo:block font-size=\"").append(size).append("\" font-weight=\"bold\" ")
                    .append("color=\"#1A2332\" space-before=\"").append(spaceBefore)
                    .append("\" space-after=\"1.5mm\" keep-with-next.within-page=\"always\"");
            if (h.level == 1) {
                fo.append(" border-bottom=\"1pt solid #1A2332\" padding-bottom=\"1mm\"");
            }
            fo.append(">").append(xmlText(h.text)).append("</fo:block>\n");
        } else if (block instanceof PdfADocument.ParagraphBlock) {
            PdfADocument.ParagraphBlock p = (PdfADocument.ParagraphBlock) block;
            fo.append("      <fo:block space-after=\"2mm\" linefeed-treatment=\"preserve\"");
            if (p.bold) {
                fo.append(" font-weight=\"bold\"");
            }
            if (p.colorHex != null && !p.colorHex.isEmpty()) {
                fo.append(" color=\"").append(xmlAttr(p.colorHex)).append("\"");
            } else if (p.muted) {
                fo.append(" color=\"#555555\" font-size=\"8pt\"");
            }
            if (p.backgroundHex != null && !p.backgroundHex.isEmpty()) {
                fo.append(" background-color=\"").append(xmlAttr(p.backgroundHex))
                        .append("\" padding=\"2mm\" border=\"0.5pt solid #CCCCCC\"");
            }
            fo.append(">").append(xmlText(p.text)).append("</fo:block>\n");
        } else if (block instanceof PdfADocument.KeyValueBlock) {
            PdfADocument.KeyValueBlock kv = (PdfADocument.KeyValueBlock) block;
            if (kv.title != null && !kv.title.isEmpty()) {
                fo.append("      <fo:block font-weight=\"bold\" font-size=\"9.5pt\" space-before=\"2.5mm\" space-after=\"1mm\" keep-with-next.within-page=\"always\">")
                        .append(xmlText(kv.title)).append("</fo:block>\n");
            }
            if (!kv.rows.isEmpty()) {
                fo.append("      <fo:table table-layout=\"fixed\" width=\"100%\" border=\"0.4pt solid #CCCCCC\" space-after=\"2.5mm\">\n");
                fo.append("        <fo:table-column column-width=\"proportional-column-width(35)\"/>\n");
                fo.append("        <fo:table-column column-width=\"proportional-column-width(65)\"/>\n");
                fo.append("        <fo:table-body>\n");
                for (Map.Entry<String, String> e : kv.rows) {
                    fo.append("          <fo:table-row keep-together.within-page=\"always\">\n");
                    fo.append("            <fo:table-cell border=\"0.3pt solid #DDDDDD\" background-color=\"#F5F7FA\" padding=\"1.2mm\"><fo:block font-weight=\"bold\" font-size=\"8.5pt\">")
                            .append(xmlText(e.getKey())).append("</fo:block></fo:table-cell>\n");
                    fo.append("            <fo:table-cell border=\"0.3pt solid #DDDDDD\" padding=\"1.2mm\"><fo:block font-size=\"8.5pt\" linefeed-treatment=\"preserve\">")
                            .append(xmlText(e.getValue())).append("</fo:block></fo:table-cell>\n");
                    fo.append("          </fo:table-row>\n");
                }
                fo.append("        </fo:table-body>\n");
                fo.append("      </fo:table>\n");
            }
        } else if (block instanceof PdfADocument.TableBlock) {
            PdfADocument.TableBlock t = (PdfADocument.TableBlock) block;
            if (t.title != null && !t.title.isEmpty()) {
                fo.append("      <fo:block font-weight=\"bold\" font-size=\"9.5pt\" space-before=\"2.5mm\" space-after=\"1mm\" keep-with-next.within-page=\"always\">")
                        .append(xmlText(t.title)).append("</fo:block>\n");
            }
            int cols = t.headers.size();
            if (cols > 0) {
                fo.append("      <fo:table table-layout=\"fixed\" width=\"100%\" border=\"0.4pt solid #AAAAAA\" space-after=\"3mm\"")
                        .append(t.repeatHeader ? " table-omit-header-at-break=\"false\"" : " table-omit-header-at-break=\"true\"")
                        .append(">\n");
                for (int i = 0; i < cols; i++) {
                    int w = (i < t.columnWeights.size() && t.columnWeights.get(i) != null && t.columnWeights.get(i) > 0)
                            ? t.columnWeights.get(i) : 10;
                    fo.append("        <fo:table-column column-width=\"proportional-column-width(").append(w).append(")\"/>\n");
                }
                fo.append("        <fo:table-header>\n");
                fo.append("          <fo:table-row background-color=\"#E8EEF5\">\n");
                for (String h : t.headers) {
                    fo.append("            <fo:table-cell border=\"0.4pt solid #AAAAAA\" padding=\"1.2mm\"><fo:block font-weight=\"bold\" font-size=\"8pt\">")
                            .append(xmlText(h)).append("</fo:block></fo:table-cell>\n");
                }
                fo.append("          </fo:table-row>\n");
                fo.append("        </fo:table-header>\n");
                fo.append("        <fo:table-body>\n");
                List<List<String>> bodyRows = t.rows.isEmpty()
                        ? Collections.singletonList(Collections.nCopies(cols, "–"))
                        : t.rows;
                for (List<String> row : bodyRows) {
                    fo.append("          <fo:table-row keep-together.within-page=\"always\">\n");
                    for (int i = 0; i < cols; i++) {
                        String cell = i < row.size() && row.get(i) != null ? row.get(i) : "";
                        fo.append("            <fo:table-cell border=\"0.3pt solid #CCCCCC\" padding=\"1mm\"><fo:block font-size=\"7.8pt\" wrap-option=\"wrap\">")
                                .append(xmlText(cell)).append("</fo:block></fo:table-cell>\n");
                    }
                    fo.append("          </fo:table-row>\n");
                }
                fo.append("        </fo:table-body>\n");
                fo.append("      </fo:table>\n");
            }
        } else if (block instanceof PdfADocument.ImageBlock) {
            PdfADocument.ImageBlock img = (PdfADocument.ImageBlock) block;
            if (img.bytes.length > 0) {
                String dataUri = "url('data:" + img.mimeType + ";base64," + Base64.getEncoder().encodeToString(img.bytes) + "')";
                fo.append("      <fo:block keep-together.within-page=\"always\" space-before=\"1.5mm\" space-after=\"2.5mm\">\n");
                fo.append("        <fo:external-graphic src=\"").append(xmlAttr(dataUri))
                        .append("\" content-width=\"scale-down-to-fit\" content-height=\"scale-down-to-fit\" ")
                        .append("width=\"").append(img.maxWidthMm).append("mm\" height=\"").append(img.maxHeightMm)
                        .append("mm\" scaling=\"uniform\"/>\n");
                if (img.caption != null && !img.caption.isEmpty()) {
                    fo.append("        <fo:block font-size=\"7.5pt\" color=\"#555555\" space-before=\"0.5mm\">")
                            .append(xmlText(img.caption)).append("</fo:block>\n");
                }
                fo.append("      </fo:block>\n");
            }
        } else if (block instanceof PdfADocument.SignatureBlock) {
            PdfADocument.SignatureBlock sig = (PdfADocument.SignatureBlock) block;
            if (!sig.entries.isEmpty()) {
                fo.append("      <fo:table table-layout=\"fixed\" width=\"100%\" space-before=\"3mm\" space-after=\"2mm\" keep-together.within-page=\"always\">\n");
                for (int i = 0; i < sig.entries.size(); i++) {
                    fo.append("        <fo:table-column column-width=\"proportional-column-width(1)\"/>\n");
                }
                fo.append("        <fo:table-body><fo:table-row>\n");
                for (PdfADocument.SignatureEntry e : sig.entries) {
                    fo.append("          <fo:table-cell padding=\"2mm\" border=\"0.4pt solid #CCCCCC\">\n");
                    fo.append("            <fo:block font-weight=\"bold\" font-size=\"8.5pt\" space-after=\"1mm\">")
                            .append(xmlText(e.roleLabel)).append("</fo:block>\n");
                    if (e.imageBytes != null && e.imageBytes.length > 0) {
                        String uri = "url('data:" + e.imageMimeType + ";base64," + Base64.getEncoder().encodeToString(e.imageBytes) + "')";
                        fo.append("            <fo:block space-after=\"1mm\"><fo:external-graphic src=\"")
                                .append(xmlAttr(uri))
                                .append("\" content-width=\"scale-down-to-fit\" content-height=\"scale-down-to-fit\" width=\"60mm\" height=\"22mm\" scaling=\"uniform\"/></fo:block>\n");
                    } else if (e.noteWhenMissing != null && !e.noteWhenMissing.isEmpty()) {
                        fo.append("            <fo:block font-style=\"italic\" font-size=\"8pt\" color=\"#555555\" space-after=\"2mm\">")
                                .append(xmlText(e.noteWhenMissing)).append("</fo:block>\n");
                    } else {
                        fo.append("            <fo:block space-before=\"12mm\"/>\n");
                    }
                    fo.append("            <fo:block border-top=\"0.4pt solid #666666\" padding-top=\"1mm\" font-size=\"8pt\">")
                            .append(xmlText(e.signerName)).append("</fo:block>\n");
                    if (!e.datePlaceLine.isEmpty()) {
                        fo.append("            <fo:block font-size=\"7.5pt\" color=\"#555555\">")
                                .append(xmlText(e.datePlaceLine)).append("</fo:block>\n");
                    }
                    fo.append("          </fo:table-cell>\n");
                }
                fo.append("        </fo:table-row></fo:table-body>\n");
                fo.append("      </fo:table>\n");
            }
        } else if (block instanceof PdfADocument.PageBreakBlock) {
            fo.append("      <fo:block break-before=\"page\"/>\n");
        }
    }

    private static String xmlText(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                default:
                    if (c == 0x09 || c == 0x0A || c == 0x0D || c >= 0x20) {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }

    private static String xmlAttr(String s) {
        return xmlText(s).replace("\"", "&quot;").replace("'", "&apos;");
    }
}
