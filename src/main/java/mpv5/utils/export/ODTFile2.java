/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.utils.export;

import com.lowagie.text.FontFactory;
import mpv5.utils.images.YabsBarcodeGenerator;
import mpv5.utils.images.YabsQRCodeGenerator;

import fr.opensagres.odfdom.converter.core.ODFConverterException;
import fr.opensagres.odfdom.converter.pdf.PdfConverter;
import fr.opensagres.odfdom.converter.pdf.PdfOptions;
import fr.opensagres.xdocreport.core.XDocReportException;
import fr.opensagres.xdocreport.core.document.SyntaxKind;
import fr.opensagres.xdocreport.document.IXDocReport;
import fr.opensagres.xdocreport.document.images.ByteArrayImageProvider;
import fr.opensagres.xdocreport.document.images.IImageProvider;
import fr.opensagres.xdocreport.document.odt.ODTConstants;
import fr.opensagres.xdocreport.document.registry.XDocReportRegistry;
import fr.opensagres.xdocreport.itext.extension.font.ITextFontRegistry;
import fr.opensagres.xdocreport.template.FieldExtractor;
import fr.opensagres.xdocreport.template.FieldsExtractor;
import fr.opensagres.xdocreport.template.IContext;
import fr.opensagres.xdocreport.template.TemplateEngineKind;
import fr.opensagres.xdocreport.template.formatter.FieldsMetadata;
import fr.opensagres.xdocreport.template.formatter.NullImageBehaviour;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.StyleContext;
import javax.swing.text.StyledDocument;
import javax.swing.text.html.MinimalHTMLWriter;
import javax.swing.text.rtf.RTFEditorKit;

import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Conversation;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.globals.GlobalSettings;
import mpv5.handler.ProductService;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Notificator;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.xdocreport.EmbeddingFontRegistry;
import mpv5.utils.xdocreport.YabsFontFactoryImpl;
import mpv5.utils.xdocreport.YabsODTPreprocessor;
//import org.odftoolkit.odfdom.converter.core.ODFConverterException;
//import org.odftoolkit.odfdom.converter.pdf.PdfConverter;
//import org.odftoolkit.odfdom.converter.pdf.PdfOptions;
import org.odftoolkit.odfdom.doc.OdfTextDocument;

/**
 * New templating system
 */
public class ODTFile2 extends Exportable {

    public static final String KEY_TABLE = "xtable";
    /**
     * The VAT breakdown: a table row of the template with {@code <vatgroups.rate>},
     * {@code <vatgroups.netf>} ... is repeated for each VAT rate of the document
     */
    public static final String KEY_VATGROUPS = "vatgroups";
    private static final long serialVersionUID = 1L;
    private File f = null;
    private FileOutputStream outtmp;
    private OdfTextDocument document;
    private final PdfOptions options;
    private final PdfOptions pdfaOptions;
    private final IXDocReport report;
    private final FieldsExtractor<FieldExtractor> extractor;

    public ODTFile2(String pathToFile) throws Exception {
        super(pathToFile);
        if (!exists()) {
            try {
                createNewFile();

            } catch (IOException ex) {
                Log.Debug(ex);
            }
        }
        if (GlobalSettings.getBooleanProperty("org.openyabs.exportproperty.cachefonts", false)) {
            FontFactory.setFontImp(YabsFontFactoryImpl.instance);
        }
        ITextFontRegistry reg = ITextFontRegistry.getRegistry();
        options = PdfOptions.create();
        options.fontProvider(reg);
        pdfaOptions = PdfOptions.create();
        pdfaOptions.fontProvider(EmbeddingFontRegistry.getRegistry());
        //read completely by loadReport: closed afterwards (was left open)
        try (FileInputStream in = new FileInputStream(this)) {
            report = XDocReportRegistry.getRegistry().loadReport(in, TemplateEngineKind.Velocity);
        }
        extractor = FieldsExtractor.create();
        report.removePreprocessor(ODTConstants.CONTENT_XML_ENTRY);
        report.addPreprocessor(ODTConstants.CONTENT_XML_ENTRY, YabsODTPreprocessor.INSTANCE);
        report.addPreprocessor(ODTConstants.STYLES_XML_ENTRY, YabsODTPreprocessor.INSTANCE);
    }

    @Override
    public void run() {
        try {
            final File target = getTarget();
            Log.Debug(this, "run odt run: " + this + " to file " + target);
            mpv5.YabsViewProxy.instance().setWaiting(true);
            if (target.getAbsolutePath().endsWith(".pdf")) {
                //closed before the file is read again (was left open)
                mpv5.utils.export.ExportProgress.step(mpv5.globals.Messages.EXPORT_STEP_FILL);
                try (FileOutputStream tmp = new FileOutputStream(f = FileDirectoryHandler.getTempFile("odt"))) {
                    outtmp = tmp;
                    fillFields(outtmp);
                }
                Log.Debug(this, "Replaced Fields of odt file: " + this + " to " + f);
                document = OdfTextDocument.loadDocument(f);
                Log.Debug(this, "Loaded odt file: " + f);
                //shapes with text in table cells break the converter ("Insertion of illegal Element: 12")
                int changed = OdtPdfCompat.shapesInTablesToFrames(document.getContentDom())
                        + OdtPdfCompat.shapesInTablesToFrames(document.getStylesDom());
                if (changed > 0) {
                    Log.Debug(this, "Shapes with text in tables as text frames for the PDF: " + changed);
                }
                mpv5.utils.export.ExportProgress.step(mpv5.globals.Messages.EXPORT_STEP_CONVERT);
                try (FileOutputStream pdf = new FileOutputStream(target)) {
                    PdfConverter.getInstance().convert(document, pdf, isEmbedAllFonts() ? pdfaOptions : options);
                }
                Log.Debug(this, "Completed pdf file: " + target);
                Log.Debug(this, "Test access pdf file exists: " + target.exists() + " readable: " + target.canRead());
            } else {
                mpv5.utils.export.ExportProgress.step(mpv5.globals.Messages.EXPORT_STEP_FILL);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    fillFields(out);
                }
                Log.Debug(this, "Replaced Fields of odt file: " + this + " to " + target);
            }
        } catch (Exception ex) {
            Log.Debug(ex);
            //no half written, unreadable file: the caller says what went wrong
            setFailure(ex);
            File target = getTarget();
            if (target != null && target.exists()) {
                target.delete();
            }
        } finally {
            if (document != null) {
                try {
                    document.close();
                } catch (Exception ignored) {
                }
                document = null;
            }
            mpv5.YabsViewProxy.instance().setWaiting(false);
        }
    }

    private void fillFields(OutputStream out) throws IOException {
        try {
            FieldsMetadata metadata = new FieldsMetadata();


            HashMap<String, Object> templateData = getData();
            templateData.putAll(getTemplate().getData());
            templateData.putAll(getTemplate().getTablesAsMap());

            IContext context = report.createContext();
            if (Log.isDebugging()) {
                Log.Debug(this, "All fields:");
                for (String k : templateData.keySet()) {
                    Log.Debug(this, "Key: " + k + " [" + templateData.get(k) + "]");
                }
            }

            String fmt = this.getTemplate().__getFormat();
            String[] cols = fmt.split(",");

            //the cells of both tables are lists, always: XDocReport prepares a template once, at its
            //first document, and keeps it. Registered only with rows, a document without positions
            //(e.g. a new order confirmation) left the table as plain fields - and every later
            //document of the template showed "$xtable1.C0" instead of its positions
            for (int index = 1; index <= 2; index++) {
                for (int j = 0; j < 10; j++) {
                    metadata.addFieldAsList(KEY_TABLE + index + ".C" + j);
                }
            }

            //I wanted to do this fully dynamic but then the xdocreport shows only keys not values, no idea why
            //https://github.com/opensagres/xdocreport/issues/111
            //the main table is stored as <context>.xtable1: "item" for invoices etc., but e.g.
            //"Journal" for the invoice overview, which was not filled since the reference table was added
            String mainTable = mainTableKey(templateData.keySet());
            Object tablel = mainTable == null ? null : templateData.remove(mainTable);
            if (tablel != null) {
                filltable(1, cols, tablel, metadata, context);
            }
            Object table2 = templateData.remove("item.reference.xtable1");
            if (table2 != null) {
                filltable(2, cols, table2, metadata, context);
            }
            //the VAT breakdown, one row per rate (fields "vatgroups.*" in a table row)
            for (String f : mpv5.db.objects.Item.VATGROUP_FIELDS) {
                metadata.addFieldAsList(KEY_VATGROUPS + "." + f);
            }
            context.put(KEY_VATGROUPS, vatGroups(templateData));
            //a table of the template without data (a letter on a template with positions, a journal
            //without rows): no rows, instead of "$xtable1.C0" ... in the document
            for (int index = 1; index <= 2; index++) {
                if (!context.getContextMap().containsKey(KEY_TABLE + index)) {
                    context.put(KEY_TABLE + index, new ArrayList<Map<String, String>>());
                }
            }

            DatabaseObject dob = ((Export) templateData).getDob();

            //EPC QR code (GiroCode) for invoices: an image named QRCode.img in the template;
            //removed for other documents and when the company info has no IBAN
            metadata.addFieldAsImage("QRCode.img", NullImageBehaviour.RemoveImageTemplate);
            if (dob instanceof Item &&
                    (((Item) dob).__getInttype() == Item.TYPE_INVOICE
                            || ((Item) dob).__getInttype() == Item.TYPE_PART_PAYMENT
                            || ((Item) dob).__getInttype() == Item.TYPE_DEPOSIT)) {
                try {
                    YabsQRCodeGenerator QRGen = new YabsQRCodeGenerator(dob);
                    QRGen.generate();
                    context.put("QRCode.img", QRGen.getImageProvider());
                } catch (IllegalStateException noIban) {
                    Log.Debug(this, "No QR code: " + noIban.getMessage());
                }
            }

            //receipt QR code of the TSE (DSFinV-K): an image named TSEQRCode.img, removed without TSE data
            metadata.addFieldAsImage("TSEQRCode.img", NullImageBehaviour.RemoveImageTemplate);
            Object qr = templateData.get("pos.tse.qrdata");
            if (qr != null && !String.valueOf(qr).isEmpty()) {
                try {
                    context.put("TSEQRCode.img", YabsQRCodeGenerator.plain(String.valueOf(qr)));
                } catch (Exception e) {
                    Log.Debug(this, "No TSE QR code: " + e.getMessage());
                }
            }

            //Code 39 barcode of the document/record cnumber: an image named Barcode.img (or Code39.img),
            //removed when the document has no cnumber or the value is not valid Code 39
            metadata.addFieldAsImage("Barcode.img", NullImageBehaviour.RemoveImageTemplate);
            metadata.addFieldAsImage("Code39.img", NullImageBehaviour.RemoveImageTemplate);
            String cnumber = documentNumber(templateData);
            if (cnumber != null) {
                try {
                    byte[] barcodePng = YabsBarcodeGenerator.code39Png(cnumber);
                    context.put("Barcode.img", YabsBarcodeGenerator.imageProvider(barcodePng));
                    context.put("Code39.img", YabsBarcodeGenerator.imageProvider(barcodePng));
                } catch (Exception e) {
                    Log.Debug(this, "No Code 39 barcode for '" + cnumber + "': " + e.getMessage());
                }
            }

            //Product default image for product templates: an image named ProductImage.img,
            //removed for non-product documents or when the product has no default image
            metadata.addFieldAsImage("ProductImage.img", NullImageBehaviour.RemoveImageTemplate);
            String productImage = productDefaultImage(dob, templateData);
            if (productImage != null) {
                java.nio.file.Path tempPath = null;
                try {
                    tempPath = java.nio.file.Files.createTempFile("yabs-product-", ".img");
                    File tempFile = tempPath.toFile();
                    if (ProductService.retrieveFile(productImage, tempFile) != null) {
                        IImageProvider provider = productImageProvider(tempFile);
                        if (provider != null) {
                            context.put("ProductImage.img", provider);
                        }
                    }
                } catch (Exception e) {
                    Log.Debug(this, "No product image for '" + productImage + "': " + e.getMessage());
                } finally {
                    if (tempPath != null) {
                        try {
                            java.nio.file.Files.deleteIfExists(tempPath);
                        } catch (IOException ignored) {
                        }
                    }
                }
            }

            report.setFieldsMetadata(metadata);
            report.extractFields(extractor);

            boolean doBlank = !GlobalSettings.getBooleanProperty("org.openyabs.exportproperty.blankunusedfields.disable");

            for (FieldExtractor val : extractor.getFields()) {
                String key = val.getName();

                if (!val.getName().startsWith("{")
                        && !val.getName().endsWith(".img")
                        && !val.getName().startsWith(KEY_TABLE)
                        && !val.getName().startsWith(KEY_VATGROUPS + ".")) {
                    Object value = templateData.get(key);
                    if (value == null && doBlank) {
                        value = "";
                    }
                    Log.Debug(this, "Found value: " + String.valueOf(value) + " for key: " + key);
                    context.put(key, value);
                } else {
                    Log.Debug(this, "Ignoring key: " + key);
                }

            }

            report.process(context, out);

        } catch (XDocReportException | NoClassDefFoundError ex) {
            Log.Debug(ex);
        }
    }

    /**
     * @param data the template data: the document's list is stored as
     * {@code <context>.vatgroups} ("item.vatgroups", "reminder.item.vatgroups")
     * @return the VAT groups of the document (removed from the data), an empty
     * list if there are none
     */
    static java.util.List<?> vatGroups(java.util.Map<String, Object> data) {
        java.util.List<?> found = null;
        String foundKey = null;
        for (java.util.Iterator<java.util.Map.Entry<String, Object>> it = data.entrySet().iterator(); it.hasNext();) {
            java.util.Map.Entry<String, Object> e = it.next();
            if ((e.getKey().equals(KEY_VATGROUPS) || e.getKey().endsWith("." + KEY_VATGROUPS)) && e.getValue() instanceof java.util.List) {
                //the shortest key: the document itself, not a referenced one
                if (foundKey == null || e.getKey().length() < foundKey.length()) {
                    found = (java.util.List<?>) e.getValue();
                    foundKey = e.getKey();
                }
                it.remove();
            }
        }
        return found == null ? new ArrayList<Object>() : found;
    }

    /**
     * @param keys the keys of the template data
     * @return the key of the main table ("item.xtable1", "Journal.xtable1",
     * ...), null if there is none. The reference table
     * (item.reference.xtable1) is not the main table.
     */
    static String mainTableKey(java.util.Collection<String> keys) {
        if (keys.contains("item." + KEY_TABLE + "1")) {
            return "item." + KEY_TABLE + "1";
        }
        for (String k : keys) {
            if (k != null && k.endsWith("." + KEY_TABLE + "1") && !k.contains(".reference.")) {
                return k;
            }
        }
        return null;
    }

    /**
     * Resolves the primary {@code cnumber} of the exported document or record
     * from the template data map (e.g. {@code item.cnumber},
     * {@code contact.cnumber}, {@code product.cnumber},
     * {@code reminder.item.cnumber}). Picks the shallowest {@code cnumber} /
     * {@code *.cnumber} key (preferring non-{@code .reference.} keys) and does
     * not fall back to a deeper nested entity's number if the primary number is
     * blank.
     *
     * @param data the template data map
     * @return trimmed document number, or {@code null} if absent or blank
     */
    public static String documentNumber(java.util.Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return null;
        }
        String bestKey = null;
        int bestDepth = Integer.MAX_VALUE;
        boolean bestIsReference = true;
        for (String key : data.keySet()) {
            if (key == null || (!key.equals("cnumber") && !key.endsWith(".cnumber"))) {
                continue;
            }
            int depth = 0;
            for (int i = 0; i < key.length(); i++) {
                if (key.charAt(i) == '.') {
                    depth++;
                }
            }
            boolean isRef = key.contains(".reference.");
            if (bestKey == null
                    || depth < bestDepth
                    || (depth == bestDepth && !isRef && bestIsReference)
                    || (depth == bestDepth && isRef == bestIsReference && "item.cnumber".equals(key))
                    || (depth == bestDepth && isRef == bestIsReference && !"item.cnumber".equals(bestKey)
                            && (key.length() < bestKey.length()
                                    || (key.length() == bestKey.length() && key.compareTo(bestKey) < 0)))) {
                bestKey = key;
                bestDepth = depth;
                bestIsReference = isRef;
            }
        }
        if (bestKey == null) {
            return null;
        }
        Object value = data.get(bestKey);
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * Resolves the product's default image file ID from the exported
     * {@link Product} record or the {@code product.defaultimage} entry in the
     * template data map.
     *
     * @param dob the exported database object (may be {@code null})
     * @param data the template data map (may be {@code null})
     * @return trimmed file ID in the {@code files} table, or {@code null} if
     *         not a product or no default image is set
     */
    public static String productDefaultImage(DatabaseObject dob, java.util.Map<String, Object> data) {
        if (dob instanceof Product) {
            String img = ((Product) dob).__getDefaultimage();
            if (img != null && !img.trim().isEmpty()) {
                return img.trim();
            }
        }
        if (data != null) {
            Object value = data.get("product.defaultimage");
            if (value != null) {
                String s = String.valueOf(value).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        }
        return null;
    }

    /**
     * Reads an image file (PNG, JPEG, GIF, BMP, ...) and wraps it as an
     * XDocReport {@link IImageProvider} (PNG bytes) that preserves the ODT
     * template frame's dimensions.
     *
     * @param imageFile the image file on disk
     * @return image provider for XDocReport context, or {@code null} if the
     *         file is missing or not a readable image
     * @throws IOException if reading or PNG encoding fails
     */
    public static IImageProvider productImageProvider(File imageFile) throws IOException {
        if (imageFile == null || !imageFile.isFile()) {
            return null;
        }
        BufferedImage img = ImageIO.read(imageFile);
        if (img == null) {
            return null;
        }
        ByteArrayOutputStream os = new ByteArrayOutputStream();
        ImageIO.write(img, "png", os);
        IImageProvider provider = new ByteArrayImageProvider(new ByteArrayInputStream(os.toByteArray()));
        //keeps the size of the frame in the template instead of blowing it up to raw pixel dimensions
        provider.setUseImageSize(false);
        return provider;
    }

    private void filltable(int index, String[] cols, Object tablel, FieldsMetadata metadata, IContext context) {
        //boolean addMeta = true;
        int ix = 0;
        if (tablel instanceof List) {
            List list = (List) tablel;
            List<Map<String, String>> positions = new ArrayList<Map<String, String>>();
            for (Object s : list) {
                ix++;
                String[] tableData = (String[]) s;
                Log.Debug(this, "Table " + index + " row " + ix + ": " + Arrays.asList(tableData));
                int i = 0;
                Map<String, String> xtable = new HashMap<String, String>();
                for (int j = 0; j < 10; j++) {
                    xtable.put("C" + j, " ");
                }
                for (String s1 : cols) {
                    int col = Integer.parseInt(s1) - 1;

                    //Log.Debug(this, "col-> " + col);
                    if (tableData.length > col) {
                        String colname = "C" + i++;
                        xtable.put(colname, tableData[col]);

                        //Log.Debug(this, "colname: " + colname + " tableData[col]: " + tableData[col]);
                        //if (addMeta) {
                        //     metadata.addFieldAsList(KEY_TABLE + index + "." + colname);
                        //metadata.addField(KEY_TABLE + index + "." + colname, true, null, SyntaxKind.Html.name(), false);
                        //}
                    } else {
                        Notificator.raiseNotification("Invalid column definition in " + this.getTemplate().getCname() + ": " + col + ">" + (tableData.length - 1) + ")", false);
                    }
                }
                /*for (int j = i; j < i + 10; j++) {
                    String colname = "C" + j;
                    xtable.put(colname, "");//fill other cols
                    if (addMeta) {
                        metadata.addFieldAsList(KEY_TABLE + index + "." + colname);
                    }
                }*/

                Log.Debug(this, "resolved xtable: " + xtable);
                positions.add(xtable);
                //addMeta = false;
            }
            context.put(KEY_TABLE + index, positions);
        } else {
            Log.Debug(new Exception(String.valueOf(tablel.getClass())));
        }
    }
}
