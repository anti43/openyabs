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
package mpv5.handler;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import mpv5.globals.Constants;
import mpv5.logging.Log;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Detects the column format of an imported ODT template: which field goes
 * into each column of its position table {@code xtable1}.
 * <p>
 * YaBS fills the cells of the first row of {@code xtable1} in order
 * ({@code C0}, {@code C1} ...); the format of the template ("1,2,4,5,7,6")
 * says which field of a position (or of a journal line) goes into each. The
 * number of cells is exact; the fields come from the headings (the one-row
 * table right before {@code xtable1}, as in the bundled templates) by
 * keywords in German and English.
 * Headings that are not recognised get a default for the number of columns.
 */
public final class TemplateColumns {

    static final String NS_TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0";
    /**
     * the most columns a template can have (ODTFile2 fills C0 ... C9)
     */
    static final int MAX_COLUMNS = 10;

    /**
     * The result
     */
    public static final class Detected {

        /**
         * the number of columns of xtable1
         */
        public final int columns;
        /**
         * the headings (empty if there are none)
         */
        public final List<String> headings;
        /**
         * the format, e.g. "1,2,4,5,7,6"
         */
        public final String format;
        /**
         * how many columns were recognised by their heading
         */
        public final int recognised;

        Detected(int columns, List<String> headings, String format, int recognised) {
            this.columns = columns;
            this.headings = headings;
            this.format = format;
            this.recognised = recognised;
        }

        @Override
        public String toString() {
            return columns + " columns " + headings + " -> " + format + " (" + recognised + " recognised)";
        }
    }

    private TemplateColumns() {
    }

    /**
     * @param odt the template
     * @param type the type of the template ({@code Constants.TYPE_*}), null
     * if not known
     * @return the detected columns, null if the template has no position
     * table (or cannot be read)
     */
    public static Detected detect(File odt, Integer type) {
        if (odt == null || !odt.isFile()) {
            return null;
        }
        try (ZipFile zip = new ZipFile(odt)) {
            ZipEntry e = zip.getEntry("content.xml");
            if (e == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(e)) {
                return detect(in.readAllBytes(), type);
            }
        } catch (IOException | RuntimeException ex) {
            Log.Debug(TemplateColumns.class, "Columns of " + odt.getName() + " not detected: " + ex.getMessage());
            return null;
        }
    }

    /**
     * @param contentXml the content.xml of the template
     * @param type the type of the template, null if not known
     * @return the detected columns, null if there is no table xtable1
     */
    public static Detected detect(byte[] contentXml, Integer type) {
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            doc = b.parse(new ByteArrayInputStream(contentXml));
        } catch (Exception ex) {
            Log.Debug(TemplateColumns.class, "content.xml not readable: " + ex.getMessage());
            return null;
        }
        NodeList tables = doc.getElementsByTagNameNS(NS_TABLE, "table");
        Element xtable = null;
        int xtableIndex = -1;
        for (int i = 0; i < tables.getLength(); i++) {
            Element t = (Element) tables.item(i);
            if ("xtable1".equals(t.getAttributeNS(NS_TABLE, "name"))) {
                xtable = t;
                xtableIndex = i;
                break;
            }
        }
        if (xtable == null) {
            return null;
        }
        //the last table before xtable1 that does not enclose it
        Element before = null;
        for (int i = xtableIndex - 1; i >= 0; i--) {
            Element t = (Element) tables.item(i);
            if (!contains(t, xtable)) {
                before = t;
                break;
            }
        }
        List<Element> rows = rows(xtable);
        if (rows.isEmpty()) {
            return null;
        }
        //YaBS fills the cells of the first row (YabsODTContentHandler): its number of cells is the number of columns
        Element data = rows.get(0);
        int columns = cells(data).size();
        if (columns == 0) {
            return null;
        }
        Element header = null;
        if (before != null) {
            List<Element> r = rows(before);
            if (r.size() == 1 && cells(r.get(0)).size() == columns && hasText(r.get(0))) {
                header = r.get(0);
            }
        }
        List<String> headings = new ArrayList<String>();
        if (header != null) {
            for (Element c : cells(header)) {
                headings.add(text(c));
            }
        }
        return resolve(columns, headings, type);
    }

    /**
     * The format of the columns from their headings, a default where a
     * heading is not recognised
     *
     * @param columns the number of columns
     * @param headings the headings (as many as columns, or none)
     * @param type the type of the template, null if not known
     * @return the result
     */
    static Detected resolve(int columns, List<String> headings, Integer type) {
        if (type != null && isSequentialReport(type)) {
            int n = Math.min(columns, MAX_COLUMNS);
            List<Integer> seq = new ArrayList<Integer>(n);
            for (int i = 1; i <= n; i++) {
                seq.add(i);
            }
            return new Detected(columns, headings, join(seq), n);
        }
        boolean journal = type != null && type == Constants.TYPE_JOURNAL;
        boolean activity = type != null && type == Constants.TYPE_ACTIVITY;
        int n = Math.min(columns, MAX_COLUMNS);
        Integer[] fields = new Integer[n];
        Set<Integer> used = new LinkedHashSet<Integer>();
        int recognised = 0;
        if (headings.size() == columns) {
            for (int i = 0; i < n; i++) {
                fields[i] = journal ? journalField(headings.get(i)) : itemField(headings.get(i));
                if (fields[i] != null && !used.add(fields[i])) {
                    fields[i] = null;
                }
                if (fields[i] != null) {
                    recognised++;
                }
            }
            //"Gesamt" / "Total" without net or gross: gross on activity lists,
            //else the net total (other documents show the VAT separately)
            for (int i = 0; i < n && !journal; i++) {
                if (fields[i] != null && fields[i] == 6 && activity && !norm(headings.get(i)).contains("netto")
                        && !norm(headings.get(i)).matches(".*\\bnet\\b.*") && !used.contains(9)) {
                    used.remove(6);
                    used.add(9);
                    fields[i] = 9;
                }
            }
        }
        List<Integer> fallback = defaults(n, type);
        if (recognised == 0) {
            return new Detected(columns, headings, join(fallback), 0);
        }
        //the columns without a recognised heading: the defaults not used yet, in their order
        List<Integer> free = new ArrayList<Integer>(fallback);
        free.removeAll(used);
        int next = 1;
        for (int i = 0; i < n; i++) {
            if (fields[i] == null) {
                if (!free.isEmpty()) {
                    fields[i] = free.remove(0);
                } else {
                    while (used.contains(next)) {
                        next++;
                    }
                    fields[i] = next;
                }
                used.add(fields[i]);
            }
        }
        List<Integer> l = new ArrayList<Integer>();
        Collections.addAll(l, fields);
        return new Detected(columns, headings, join(l), recognised);
    }

    private static boolean isSequentialReport(int type) {
        return type == Constants.TYPE_RECEIPT_LIST
                || type == Constants.TYPE_CONTACT_LIST
                || type == Constants.TYPE_PRODUCT_LIST_REPORT
                || type == Constants.TYPE_WAREHOUSE_STOCK
                || type == Constants.TYPE_WAREHOUSE_MOVES
                || type == Constants.TYPE_SALES_STATS
                || type == Constants.TYPE_HISTORY;
    }

    /**
     * @param n the number of columns
     * @param type the type of the template
     * @return the columns when nothing is known but their number
     */
    static List<Integer> defaults(int n, Integer type) {
        String f;
        if (type != null && type == Constants.TYPE_JOURNAL) {
            f = FirstStartSetup.JOURNAL_FORMAT + ",2,3,4,5,7,16,17";
        } else if (type != null && isSequentialReport(type)) {
            List<Integer> seq = new ArrayList<Integer>(n);
            for (int i = 1; i <= n; i++) {
                seq.add(i);
            }
            return seq;
        } else {
            switch (n) {
                case 1:
                    f = "4";
                    break;
                case 2:
                    f = "4,6";
                    break;
                case 3:
                    f = "2,4,6";
                    break;
                case 4:
                    f = "2,4,5,6";
                    break;
                case 5:
                    f = type != null && type == Constants.TYPE_ACTIVITY ? FirstStartSetup.ACTIVITY_FORMAT : FirstStartSetup.POSITIONS_FORMAT;
                    break;
                case 6:
                    f = FirstStartSetup.ITEM_FORMAT;
                    break;
                case 7:
                    f = "1,2,3,4,5,7,6";
                    break;
                case 8:
                    f = "1,2,3,4,5,7,8,6";
                    break;
                case 9:
                    f = "1,2,3,4,5,7,6,8,9";
                    break;
                default:
                    f = "1,2,3,4,5,12,7,6,8,9";
            }
        }
        List<Integer> l = new ArrayList<Integer>();
        for (String s : f.split(",")) {
            if (l.size() < n) {
                l.add(Integer.valueOf(s.trim()));
            }
        }
        return l;
    }

    /**
     * @param heading
     * @return the field of a position ({@code SubItem#toStringArray}, 1 based)
     * the heading names, null if not recognised
     */
    static Integer itemField(String heading) {
        String h = norm(heading);
        if (h.isEmpty()) {
            return null;
        }
        if (has(h, "artikelnummer", "artikel-nr", "artikel nr", "art-nr", "art nr", "artnr", "produktnummer", "sku", "item no",
                "article no", "product no", "part no", "bestellnummer", "bestell nr")) {
            return 11;
        }
        if (word(h, "pos", "nr", "no", "lfd", "position", "#")) {
            return 1;
        }
        if (has(h, "zolltarif", "warennummer", "hs code", "hs-code", "tariff")) {
            return 14;
        }
        if (has(h, "ursprung", "herkunft", "origin")) {
            return 15;
        }
        if (has(h, "gewicht", "weight")) {
            return 16;
        }
        if (has(h, "rabatt", "nachlass", "discount", "skonto")) {
            return 12;
        }
        boolean tax = has(h, "ust", "mwst", "mehrwertsteuer", "umsatzsteuer", "steuer", "vat", "tax");
        if (tax && has(h, "betrag", "amount", "summe", "wert", "value")) {
            return 8;
        }
        if (tax && !has(h, "inkl", "incl", "zzgl", "excl", "ohne", "brutto", "gross", "netto", "net")) {
            return 7;
        }
        if (has(h, "brutto", "gross")) {
            return 9;
        }
        if (has(h, "gesamt", "summe", "total", "betrag", "amount")) {
            return 6;
        }
        if (has(h, "preis", "price", "stundensatz", "tagessatz", "verrechnungssatz") || word(h, "ep", "rate", "einzel")) {
            return 5;
        }
        if (has(h, "anzahl", "menge", "stueck", "stk", "quantity", "qty", "anz") || word(h, "std", "h", "stunden", "hours")) {
            return 2;
        }
        if (has(h, "einheit", "unit") || word(h, "me")) {
            return 3;
        }
        if (has(h, "link", "url")) {
            return 10;
        }
        if (has(h, "bezeichnung", "beschreibung", "text", "produkt", "artikel", "leistung", "taetigkeit", "description",
                "product", "service", "item", "article", "activity", "titel", "title", "name")) {
            return 4;
        }
        if (word(h, "netto", "net")) {
            return 6;
        }
        return null;
    }

    /**
     * @param heading
     * @return the column of the journal table (1 based, without the id) the
     * heading names, null if not recognised
     */
    static Integer journalField(String heading) {
        String h = norm(heading);
        if (h.isEmpty()) {
            return null;
        }
        if (has(h, "vorname", "surname", "first name", "firstname")) {
            return 2;
        }
        if (has(h, "strasse", "street")) {
            return 3;
        }
        if (has(h, "datum", "date")) {
            return 6;
        }
        if (has(h, "gruppe", "group")) {
            return 7;
        }
        if (has(h, "konto", "account")) {
            return 8;
        }
        if (has(h, "nummer", "number", "beleg") || word(h, "nr", "no")) {
            return 9;
        }
        if (has(h, "typ", "type") || word(h, "art")) {
            return 10;
        }
        if (has(h, "status")) {
            return 11;
        }
        if (has(h, "gewinn", "profit", "ergebnis", "result")) {
            return 15;
        }
        if (has(h, "rabatt", "discount")) {
            return 16;
        }
        if (has(h, "steuer", "ust", "mwst", "vat", "tax")) {
            return 13;
        }
        if (has(h, "brutto", "gross")) {
            return 14;
        }
        if (has(h, "netto", "net")) {
            return 12;
        }
        if (has(h, "ort", "stadt", "city")) {
            return 4;
        }
        if (has(h, "land", "country")) {
            return 5;
        }
        if (has(h, "beschreibung", "description", "text")) {
            return 17;
        }
        if (has(h, "name", "kunde", "lieferant", "kontakt", "customer", "contact")) {
            return 1;
        }
        return null;
    }

    /**
     * @return lower case, umlauts as ae/oe/ue, ss, no accents, punctuation
     * as space (but #), single spaces
     */
    static String norm(String s) {
        if (s == null) {
            return "";
        }
        String t = s.toLowerCase(Locale.GERMAN).replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        t = t.replaceAll("[^a-z0-9#-]+", " ").replace('-', ' ').trim();
        return t.replaceAll("\\s+", " ");
    }

    private static boolean has(String h, String... words) {
        String padded = " " + h + " ";
        for (String w : words) {
            String n = norm(w);
            //short words (up to 3 letters) only as a word of their own, longer ones also inside words
            if (n.length() <= 3 ? padded.contains(" " + n + " ") : h.contains(n)) {
                return true;
            }
        }
        return false;
    }

    private static boolean word(String h, String... words) {
        String padded = " " + h + " ";
        for (String w : words) {
            if (padded.contains(" " + w + " ")) {
                return true;
            }
        }
        return false;
    }

    private static String join(List<Integer> l) {
        StringBuilder b = new StringBuilder();
        for (Integer i : l) {
            b.append(b.length() == 0 ? "" : ",").append(i);
        }
        return b.toString();
    }

    private static boolean contains(Element outer, Element inner) {
        for (Node n = inner; n != null; n = n.getParentNode()) {
            if (n == outer) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the rows of the table, not those of tables inside it (also in
     * header rows and row groups)
     */
    private static List<Element> rows(Element table) {
        List<Element> out = new ArrayList<Element>();
        NodeList all = table.getElementsByTagNameNS(NS_TABLE, "table-row");
        for (int i = 0; i < all.getLength(); i++) {
            Element r = (Element) all.item(i);
            if (owner(r) == table) {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * @return the cells of the row as YaBS fills them: every table-cell
     * element (a repeated cell is one)
     */
    private static List<Element> cells(Element row) {
        List<Element> out = new ArrayList<Element>();
        for (Node n = row.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && NS_TABLE.equals(n.getNamespaceURI()) && "table-cell".equals(n.getLocalName())) {
                out.add((Element) n);
            }
        }
        return out;
    }

    private static Element owner(Element row) {
        for (Node n = row.getParentNode(); n != null; n = n.getParentNode()) {
            if (n instanceof Element && NS_TABLE.equals(n.getNamespaceURI()) && "table".equals(n.getLocalName())) {
                return (Element) n;
            }
        }
        return null;
    }

    private static boolean hasText(Element row) {
        for (Element c : cells(row)) {
            if (!text(c).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static String text(Element cell) {
        return cell.getTextContent() == null ? "" : cell.getTextContent().replace('\u00a0', ' ').trim();
    }
}
