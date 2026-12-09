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
package org.openyabs.kurzfristig.docs;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Fills the flat OpenDocument templates (.fodt) of the plugin:
 * {@code [group.key]} is replaced by the XML-escaped value; a table row that
 * contains {@code [list.key]} is repeated for each entry of the list. Also
 * converts a filled flat document into a packaged .odt (for the PDF
 * converter of YaBS).
 */
public final class TemplateRenderer {

    private static final Pattern ROW = Pattern.compile("<table:table-row\\b[^>]*>.*?</table:table-row>", Pattern.DOTALL);

    private final Set<String> missing = new LinkedHashSet<>();

    /**
     * @param template the .fodt text
     * @param fields single values
     * @param lists repeated table rows by list name
     * @return the filled document
     */
    public String render(String template, Map<String, ?> fields, Map<String, List<Map<String, ?>>> lists) {
        String out = template;
        if (lists != null) {
            for (Map.Entry<String, List<Map<String, ?>>> l : lists.entrySet()) {
                out = repeatRows(out, l.getKey(), l.getValue());
            }
        }
        return replace(out, fields);
    }

    /**
     * @return placeholders that had no value in the last render
     */
    public Set<String> missing() {
        return missing;
    }

    private String repeatRows(String doc, String list, List<Map<String, ?>> rows) {
        Matcher m = ROW.matcher(doc);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String row = m.group();
            if (row.contains("[" + list + ".")) {
                StringBuilder rep = new StringBuilder();
                for (Map<String, ?> r : rows) {
                    rep.append(replace(row, prefixed(list, r)));
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(rep.toString()));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static Map<String, Object> prefixed(String list, Map<String, ?> r) {
        Map<String, Object> out = new java.util.HashMap<>();
        for (Map.Entry<String, ?> e : r.entrySet()) {
            out.put(list + "." + e.getKey(), e.getValue());
        }
        return out;
    }

    private String replace(String text, Map<String, ?> fields) {
        Matcher m = PlaceholderCatalog.SYNTAX.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1);
            Object v = fields == null ? null : fields.get(key);
            if (v == null) {
                missing.add(key);
                v = "";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(xml(String.valueOf(v))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * Escapes XML; line breaks become ODF line breaks.
     */
    public static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("\r\n", "\n").replace("\n", "<text:line-break/>");
    }

    /**
     * Packs a flat ODF text document into an .odt package (mimetype,
     * manifest, content.xml, styles.xml).
     *
     * @param fodt the flat document
     * @return the bytes of the .odt
     * @throws IOException
     */
    public static byte[] toOdt(String fodt) throws IOException {
        //indentation between elements (whitespace with a line break) is layout of the file, not text; the PDF converter
        //fails on such text nodes outside of paragraphs (e.g. in the master styles)
        fodt = fodt.replaceAll(">[ \\t]*\\r?\\n\\s*<", "><");
        Matcher root = Pattern.compile("<office:document\\b([^>]*)>", Pattern.DOTALL).matcher(fodt);
        if (!root.find()) {
            throw new IOException("Keine flache ODF-Datei (office:document fehlt)");
        }
        String attrs = root.group(1).replaceAll("\\s+office:mimetype=\"[^\"]*\"", "");
        String fonts = section(fodt, "office:font-face-decls");
        String styles = section(fodt, "office:styles");
        String auto = section(fodt, "office:automatic-styles");
        String master = section(fodt, "office:master-styles");
        String body = section(fodt, "office:body");
        String head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";
        String content = head + "<office:document-content" + attrs + ">" + fonts + auto + body + "</office:document-content>";
        //styles.xml needs the automatic styles too: the page layout of the master page is one (and the PDF converter expects the section)
        String stylesXml = head + "<office:document-styles" + attrs + ">" + fonts + styles
                + (auto.isEmpty() ? "<office:automatic-styles/>" : auto) + master + "</office:document-styles>";
        String manifest = head + "<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" manifest:version=\"1.2\">"
                + "<manifest:file-entry manifest:full-path=\"/\" manifest:media-type=\"application/vnd.oasis.opendocument.text\"/>"
                + "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"styles.xml\" manifest:media-type=\"text/xml\"/>"
                + "</manifest:manifest>";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            byte[] mt = "application/vnd.oasis.opendocument.text".getBytes(StandardCharsets.US_ASCII);
            ZipEntry e = new ZipEntry("mimetype");
            e.setMethod(ZipEntry.STORED);
            e.setSize(mt.length);
            CRC32 crc = new CRC32();
            crc.update(mt);
            e.setCrc(crc.getValue());
            zip.putNextEntry(e);
            zip.write(mt);
            zip.closeEntry();
            put(zip, "META-INF/manifest.xml", manifest);
            put(zip, "content.xml", content);
            put(zip, "styles.xml", stylesXml);
        }
        return bos.toByteArray();
    }

    /**
     * Converts a flat document to PDF with the ODF converter shipped with
     * YaBS.
     *
     * @param fodt the filled flat document
     * @param out the PDF
     * @throws Exception if the conversion fails
     */
    public static void toPdf(String fodt, OutputStream out) throws Exception {
        byte[] odt = toOdt(fodt);
        try (org.odftoolkit.odfdom.doc.OdfTextDocument doc = org.odftoolkit.odfdom.doc.OdfTextDocument.loadDocument(new ByteArrayInputStream(odt))) {
            fr.opensagres.odfdom.converter.pdf.PdfOptions options = fr.opensagres.odfdom.converter.pdf.PdfOptions.create();
            fr.opensagres.odfdom.converter.pdf.PdfConverter.getInstance().convert(doc, out, options);
        }
    }

    private static void put(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String section(String doc, String tag) {
        Matcher m = Pattern.compile("<" + tag + "\\b.*?</" + tag + ">|<" + tag + "\\b[^>]*/>", Pattern.DOTALL).matcher(doc);
        return m.find() ? m.group() : "";
    }

    /**
     * @return the keys used in a template (for checks)
     */
    public static List<String> keys(String template) {
        return new ArrayList<>(PlaceholderCatalog.keysIn(template));
    }
}
