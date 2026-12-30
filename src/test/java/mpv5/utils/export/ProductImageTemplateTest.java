package mpv5.utils.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.opensagres.odfdom.converter.pdf.PdfConverter;
import fr.opensagres.odfdom.converter.pdf.PdfOptions;
import fr.opensagres.xdocreport.document.IXDocReport;
import fr.opensagres.xdocreport.document.images.IImageProvider;
import fr.opensagres.xdocreport.document.odt.ODTConstants;
import fr.opensagres.xdocreport.document.registry.XDocReportRegistry;
import fr.opensagres.xdocreport.template.IContext;
import fr.opensagres.xdocreport.template.TemplateEngineKind;
import fr.opensagres.xdocreport.template.formatter.FieldsMetadata;
import fr.opensagres.xdocreport.template.formatter.NullImageBehaviour;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.utils.xdocreport.YabsODTPreprocessor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.odftoolkit.odfdom.doc.OdfTextDocument;

class ProductImageTemplateTest {

    @Test
    void productDefaultImageResolvesFromProductOrTemplateData() {
        Product product = new Product();
        product.setDefaultimage("  1508740910374  ");
        assertEquals("1508740910374", ODTFile2.productDefaultImage(product, null));

        Product emptyProduct = new Product();
        Map<String, Object> data = new HashMap<String, Object>();
        data.put("product.defaultimage", "img-42");
        assertEquals("img-42", ODTFile2.productDefaultImage(emptyProduct, data));

        Item invoice = new Item();
        assertNull(ODTFile2.productDefaultImage(invoice, new HashMap<String, Object>()));
        assertNull(ODTFile2.productDefaultImage(null, null));
    }

    @Test
    void productImageProviderReadsPngAndJpegAndRejectsInvalidFiles(@TempDir Path tempDir) throws Exception {
        File pngFile = tempDir.resolve("sample.png").toFile();
        ImageIO.write(solidImage(64, 48, new Color(220, 30, 30)), "png", pngFile);
        IImageProvider pngProvider = ODTFile2.productImageProvider(pngFile);
        assertNotNull(pngProvider);
        assertTrue(pngProvider.isValid());
        assertFalse(pngProvider.isUseImageSize());

        File jpgFile = tempDir.resolve("sample.jpg").toFile();
        ImageIO.write(solidImage(64, 48, new Color(30, 80, 220)), "jpg", jpgFile);
        IImageProvider jpgProvider = ODTFile2.productImageProvider(jpgFile);
        assertNotNull(jpgProvider);
        assertTrue(jpgProvider.isValid());
        assertFalse(jpgProvider.isUseImageSize());

        File textFile = tempDir.resolve("not-an-image.txt").toFile();
        Files.writeString(textFile.toPath(), "not image bytes", StandardCharsets.UTF_8);
        assertNull(ODTFile2.productImageProvider(textFile));
        assertNull(ODTFile2.productImageProvider(tempDir.resolve("missing.png").toFile()));
        assertNull(ODTFile2.productImageProvider(null));
    }

    @Test
    void demoProductTemplateBundlesProductImagePlaceholder() throws Exception {
        byte[] odt = readResource("/extra/templates/demo-05.odt");
        String xml = extractEntry(odt, "content.xml");
        assertTrue(xml.contains("draw:name=\"ProductImage.img\""), "demo-05.odt must contain ProductImage.img frame");
        assertTrue(xml.contains("Pictures/product.png"), "demo-05.odt must reference Pictures/product.png");
        assertTrue(hasEntry(odt, "Pictures/product.png"), "demo-05.odt must bundle Pictures/product.png");
    }

    @Test
    void productTemplateEmbedsImageAndRemovesFrameWhenAbsent(@TempDir Path tempDir) throws Exception {
        File pngFile = tempDir.resolve("product.png").toFile();
        ImageIO.write(solidImage(120, 90, new Color(220, 20, 20)), "png", pngFile);
        IImageProvider provider = ODTFile2.productImageProvider(pngFile);
        assertNotNull(provider);

        Map<String, Object> fields = new HashMap<String, Object>();
        fields.put("product.cnumber", "ART-1001");
        fields.put("product.cname", "Industrial Sensor Pro X2");
        fields.put("companyinfo.name", "Musterfirma");

        byte[] filledWithImage = renderProductTemplate("/extra/templates/demo-05.odt", fields, provider);
        String xmlWithImage = extractEntry(filledWithImage, "content.xml");
        assertTrue(xmlWithImage.contains("draw:name=\"ProductImage.img\""),
                "ProductImage.img frame must be preserved when image is provided");

        // Convert to PDF and confirm the red product image is visibly rendered on page 1
        try (PDDocument pdf = Loader.loadPDF(toPdf(filledWithImage))) {
            assertTrue(pdf.getNumberOfPages() >= 1);
            BufferedImage page1 = new PDFRenderer(pdf).renderImageWithDPI(0, 100);
            assertTrue(countRedPixels(page1) > 1000, "Rendered PDF page 1 should contain the embedded red product image");
        }

        // Without ProductImage.img in context, NullImageBehaviour.RemoveImageTemplate removes the placeholder frame
        byte[] filledWithoutImage = renderProductTemplate("/extra/templates/demo-05.odt", fields, null);
        String xmlWithoutImage = extractEntry(filledWithoutImage, "content.xml");
        assertFalse(xmlWithoutImage.contains("draw:name=\"ProductImage.img\""),
                "ProductImage.img frame must be removed when product has no image");
    }

    private static BufferedImage solidImage(int w, int h, Color color) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }

    private static int countRedPixels(BufferedImage img) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xff;
                int g = (rgb >> 8) & 0xff;
                int b = rgb & 0xff;
                if (r > 180 && g < 60 && b < 60) {
                    count++;
                }
            }
        }
        return count;
    }

    private static byte[] renderProductTemplate(String resource, Map<String, Object> fields,
            IImageProvider productImage) throws Exception {
        ByteArrayOutputStream filledOdt = new ByteArrayOutputStream();
        try (InputStream in = ProductImageTemplateTest.class.getResourceAsStream(resource)) {
            IXDocReport report = XDocReportRegistry.getRegistry().loadReport(in, TemplateEngineKind.Velocity);
            report.removePreprocessor(ODTConstants.CONTENT_XML_ENTRY);
            report.addPreprocessor(ODTConstants.CONTENT_XML_ENTRY, YabsODTPreprocessor.INSTANCE);
            report.removePreprocessor(ODTConstants.STYLES_XML_ENTRY);
            report.addPreprocessor(ODTConstants.STYLES_XML_ENTRY, YabsODTPreprocessor.INSTANCE);

            FieldsMetadata meta = report.createFieldsMetadata();
            meta.addFieldAsImage("QRCode.img", NullImageBehaviour.RemoveImageTemplate);
            meta.addFieldAsImage("Barcode.img", NullImageBehaviour.RemoveImageTemplate);
            meta.addFieldAsImage("Code39.img", NullImageBehaviour.RemoveImageTemplate);
            meta.addFieldAsImage("ProductImage.img", NullImageBehaviour.RemoveImageTemplate);
            report.setFieldsMetadata(meta);

            IContext ctx = report.createContext();
            if (productImage != null) {
                ctx.put("ProductImage.img", productImage);
            }
            for (Map.Entry<String, Object> e : fields.entrySet()) {
                ctx.put(e.getKey(), e.getValue());
            }
            report.process(ctx, filledOdt);
        }
        return filledOdt.toByteArray();
    }

    private static byte[] toPdf(byte[] odtBytes) throws Exception {
        ByteArrayOutputStream pdfOut = new ByteArrayOutputStream();
        OdfTextDocument doc = OdfTextDocument.loadDocument(new ByteArrayInputStream(odtBytes));
        PdfConverter.getInstance().convert(doc, pdfOut, PdfOptions.create());
        return pdfOut.toByteArray();
    }

    private static byte[] readResource(String resource) throws Exception {
        try (InputStream in = ProductImageTemplateTest.class.getResourceAsStream(resource)) {
            return in.readAllBytes();
        }
    }

    private static String extractEntry(byte[] odt, String name) throws Exception {
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(odt))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (name.equals(e.getName())) {
                    return new String(z.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError(name + " not found");
    }

    private static boolean hasEntry(byte[] odt, String name) throws Exception {
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(odt))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (name.equals(e.getName())) {
                    return true;
                }
            }
        }
        return false;
    }
}
