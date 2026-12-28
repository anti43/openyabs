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
package org.openyabs.preislisten;

import java.awt.Color;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import mpv5.db.objects.Address;
import mpv5.db.objects.Contact;
import mpv5.globals.CompanyInfo;
import mpv5.handler.ContactService;
import mpv5.logging.Log;
import mpv5.utils.export.SmallBusiness;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.openyabs.preislisten.PriceListService.Line;
import org.openyabs.preislisten.PriceRules.PriceList;

/**
 * The price list as PDF letter to the customer and as CSV file. The PDF is
 * made directly, without LibreOffice.
 */
final class PriceListDocument {

    /**
     * What is printed around the prices
     */
    static final class Letter {

        List<String> sender = new ArrayList<String>();
        List<String> recipient = new ArrayList<String>();
        String customerNumber = "";
        String closing = "";
        /**
         * tax rate of the customer in percent, null: the rate of the product
         */
        BigDecimal taxRate;
        boolean smallBusiness;
        String smallBusinessNote = "";
        File logo;
        LocalDate date = LocalDate.now();
    }

    /**
     * Translates a key with arguments
     */
    interface Texts {

        String tr(String key, Object... args);
    }

    private static final float MARGIN = 50;
    private static final float BOTTOM = 60;
    private static final Color GRAY = new Color(100, 100, 100);
    private static final Color HEAD = new Color(236, 240, 245);

    private final Texts texts;
    private final PriceList list;
    private final Letter letter;
    private PDDocument doc;
    private PDFont font;
    private PDPageContentStream out;
    private float y;
    private final List<PDPage> pages = new ArrayList<PDPage>();
    private float[] x;

    private PriceListDocument(PriceList list, Letter letter, Texts texts) {
        this.list = list;
        this.letter = letter;
        this.texts = texts;
    }

    /**
     * @param contact null: a list without address
     */
    static Letter letter(Contact contact, String closing, File logo) {
        Letter l = new Letter();
        Function<String, String> company = CompanyInfo::getProperty;
        String name = company.apply("business").isEmpty() ? company.apply("name") : company.apply("business");
        add(l.sender, name);
        add(l.sender, company.apply("street"));
        add(l.sender, (company.apply("zip") + " " + company.apply("city")).trim());
        add(l.sender, company.apply("phone"));
        add(l.sender, company.apply("email"));
        l.closing = closing;
        l.logo = logo;
        l.smallBusiness = SmallBusiness.isEnabled();
        if (l.smallBusiness) {
            l.smallBusinessNote = SmallBusiness.note(company);
        }
        if (contact != null) {
            Address a = contact.getDefaultaddress();
            String person = (PriceListService.nn(a.__getPrename()) + " " + PriceListService.nn(a.__getCname())).trim();
            add(l.recipient, a.__getCompany());
            if (!person.equalsIgnoreCase(PriceListService.nn(a.__getCompany()))) {
                add(l.recipient, person);
            }
            add(l.recipient, a.__getDepartment());
            add(l.recipient, a.__getStreet());
            add(l.recipient, (PriceListService.nn(a.__getZip()) + " " + PriceListService.nn(a.__getCity())).trim());
            l.customerNumber = PriceListService.nn(contact.__getCNumber());
            l.taxRate = ContactService.customerTaxRate(contact);
        }
        return l;
    }

    private static void add(List<String> l, String s) {
        if (s != null && !s.trim().isEmpty()) {
            l.add(s.trim());
        }
    }

    static String money(BigDecimal d, int decimals) {
        if (d == null) {
            return "";
        }
        NumberFormat f = NumberFormat.getNumberInstance(Locale.getDefault());
        f.setMinimumFractionDigits(Math.min(2, decimals));
        f.setMaximumFractionDigits(Math.max(2, decimals));
        f.setRoundingMode(java.math.RoundingMode.HALF_UP);
        return f.format(d);
    }

    static String number(BigDecimal d) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.getDefault());
        f.setMaximumFractionDigits(4);
        return d == null ? "" : f.format(d);
    }

    static String day(LocalDate d) {
        return d == null ? "" : d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
    }

    static String validity(PriceList l, Texts t) {
        return l.validTo == null ? t.tr("valid.from", day(l.validFrom)) : t.tr("valid.range", day(l.validFrom), day(l.validTo));
    }

    private BigDecimal shown(BigDecimal net, Line l) {
        return list.gross && !letter.smallBusiness
                ? PriceListService.gross(net, letter.taxRate != null ? letter.taxRate : l.article.tax, list.decimals) : net;
    }

    // ------------------------------------------------------------- PDF
    static void pdf(File target, PriceList list, List<Line> lines, Letter letter, Texts texts) throws IOException {
        new PriceListDocument(list, letter, texts).write(target, lines);
    }

    private void write(File target, List<Line> lines) throws IOException {
        try (PDDocument d = new PDDocument(); InputStream ttf = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            doc = d;
            font = PDType0Font.load(d, ttf, true);
            d.getDocumentInformation().setTitle(texts.tr("pdf.title", list.name));
            try {
                head();
                table(lines);
                closing();
            } finally {
                if (out != null) {
                    out.close();
                }
            }
            footers();
            d.save(target);
        }
    }

    private void page() throws IOException {
        if (out != null) {
            out.close();
        }
        PDPage p = new PDPage(PDRectangle.A4);
        doc.addPage(p);
        pages.add(p);
        out = new PDPageContentStream(doc, p);
        y = PDRectangle.A4.getHeight() - MARGIN;
    }

    private void head() throws IOException {
        page();
        float right = PDRectangle.A4.getWidth() - MARGIN;
        float top = y;
        float sy = top;
        if (letter.logo != null && letter.logo.isFile()) {
            try {
                PDImageXObject img = PDImageXObject.createFromFileByContent(letter.logo, doc);
                float f = Math.min(150f / img.getWidth(), 60f / img.getHeight());
                out.drawImage(img, right - img.getWidth() * f, top - img.getHeight() * f + 10, img.getWidth() * f, img.getHeight() * f);
                sy = top - img.getHeight() * f - 4;
            } catch (Exception e) {
                //an unreadable logo must not stop the document
                Log.Debug(PriceListDocument.class, e);
            }
        }
        for (int i = 0; i < letter.sender.size(); i++) {
            text(letter.sender.get(i), right, sy - i * 12, i == 0 ? 11 : 9, i == 0, i == 0 ? Color.BLACK : GRAY, 1);
        }
        float ay = top - 90;
        if (!letter.recipient.isEmpty()) {
            text(String.join(" \u00b7 ", letter.sender.subList(0, Math.min(3, letter.sender.size()))), MARGIN, ay + 14, 7, false, GRAY, 0);
        }
        for (String s : letter.recipient) {
            text(s, MARGIN, ay, 11, false, Color.BLACK, 0);
            ay -= 14;
        }
        y = Math.min(letter.recipient.isEmpty() ? top - 70 : top - 185, sy - letter.sender.size() * 12 - 10);
        text(day(letter.date), right, y, 10, false, Color.BLACK, 1);
        y -= 4;
        for (String s : wrap(texts.tr("pdf.title", list.name), right - MARGIN - 90, 16)) {
            text(s, MARGIN, y, 16, true, Color.BLACK, 0);
            y -= 20;
        }
        text(validity(list, texts), MARGIN, y, 10, false, Color.BLACK, 0);
        if (!letter.customerNumber.isEmpty()) {
            text(texts.tr("pdf.customerNumber", letter.customerNumber), right, y, 10, false, Color.BLACK, 1);
        }
        y -= 22;
        paragraph(list.note);
    }

    private void paragraph(String s) throws IOException {
        if (s == null || s.trim().isEmpty()) {
            return;
        }
        for (String p : s.trim().split("\\R")) {
            for (String l : wrap(p, PDRectangle.A4.getWidth() - 2 * MARGIN, 10)) {
                if (y < BOTTOM + 14) {
                    page();
                }
                text(l, MARGIN, y, 10, false, Color.BLACK, 0);
                y -= 14;
            }
        }
        y -= 8;
    }

    private void table(List<Line> lines) throws IOException {
        //number, name, unit, from quantity, standard price, discount, price: right edges of the last ones
        float right = PDRectangle.A4.getWidth() - MARGIN;
        x = list.showStandard ? new float[]{MARGIN, MARGIN + 80, right - 235, right - 155, right - 100, right - 60, right}
                : new float[]{MARGIN, MARGIN + 80, right - 165, right - 75, 0, 0, right};
        if (y < BOTTOM + 80) {
            page();
        }
        columns();
        String group = null;
        for (Line l : lines) {
            List<String> name = wrap(l.article.name, x[2] - x[1] - 8, 9);
            List<String> number = wrap(l.article.number, x[1] - x[0] - 6, 9);
            int rows = Math.max(Math.max(name.size(), number.size()), l.prices.size());
            boolean newGroup = group == null || !group.equals(l.article.group);
            //a product stays on one page, unless it alone is longer than a page
            float need = Math.min(rows * 12 + (newGroup ? 22 : 0) + 6, 500);
            if (y - need < BOTTOM) {
                page();
                columns();
            }
            if (newGroup) {
                group = l.article.group;
                if (!group.isEmpty()) {
                    y -= 4;
                    text(fit(group, right - MARGIN, 10), MARGIN, y, 10, true, Color.BLACK, 0);
                    y -= 15;
                }
            }
            List<Map.Entry<BigDecimal, BigDecimal>> prices = new ArrayList<Map.Entry<BigDecimal, BigDecimal>>(l.prices.entrySet());
            for (int i = 0; i < rows; i++) {
                if (y < BOTTOM) {
                    page();
                    columns();
                }
                if (i < number.size()) {
                    text(number.get(i), x[0], y, 9, false, Color.BLACK, 0);
                }
                if (i < name.size()) {
                    text(name.get(i), x[1], y, 9, false, Color.BLACK, 0);
                }
                if (i == 0) {
                    text(fit(l.article.unit, 45, 9), x[2], y, 9, false, Color.BLACK, 0);
                }
                if (i < prices.size()) {
                    price(l, prices.get(i));
                }
                y -= 12;
            }
            out.setStrokingColor(new Color(225, 225, 225));
            out.setLineWidth(0.4f);
            out.moveTo(MARGIN, y + 8);
            out.lineTo(right, y + 8);
            out.stroke();
            y -= 3;
        }
    }

    private void price(Line l, Map.Entry<BigDecimal, BigDecimal> p) throws IOException {
        if (p.getKey().compareTo(BigDecimal.ONE) > 0) {
            text(number(p.getKey()), x[3], y, 9, false, Color.BLACK, 1);
        }
        BigDecimal price = shown(p.getValue(), l);
        if (list.showStandard) {
            BigDecimal standard = l.article.standard(p.getKey());
            BigDecimal percent = PriceRules.percent(standard, p.getValue());
            //a price above the standard price is no reason to show the standard price
            if (percent != null && percent.signum() > 0) {
                text(money(shown(standard, l), list.decimals), x[4], y, 9, false, GRAY, 1);
                text(number(percent.setScale(1, java.math.RoundingMode.HALF_UP)) + " %", x[5], y, 9, false, GRAY, 1);
            }
        }
        text(money(price, list.decimals), x[6], y, 9, true, Color.BLACK, 1);
    }

    private void columns() throws IOException {
        float right = PDRectangle.A4.getWidth() - MARGIN;
        out.setNonStrokingColor(HEAD);
        out.addRect(MARGIN - 4, y - 5, right - MARGIN + 8, 16);
        out.fill();
        text(texts.tr("pdf.col.number"), x[0], y, 8, true, Color.BLACK, 0);
        text(texts.tr("pdf.col.name"), x[1], y, 8, true, Color.BLACK, 0);
        text(texts.tr("pdf.col.unit"), x[2], y, 8, true, Color.BLACK, 0);
        text(texts.tr("pdf.col.from"), x[3], y, 8, true, Color.BLACK, 1);
        if (list.showStandard) {
            text(texts.tr("pdf.col.standard"), x[4], y, 8, true, Color.BLACK, 1);
            text(texts.tr("pdf.col.discount"), x[5], y, 8, true, Color.BLACK, 1);
        }
        text(texts.tr("pdf.col.price", currency()), x[6], y, 8, true, Color.BLACK, 1);
        y -= 20;
    }

    static String currency() {
        java.util.Currency c = NumberFormat.getCurrencyInstance().getCurrency();
        return c == null || "XXX".equals(c.getCurrencyCode()) ? "EUR" : c.getCurrencyCode();
    }

    private void closing() throws IOException {
        y -= 8;
        paragraph(letter.smallBusiness ? letter.smallBusinessNote : texts.tr(list.gross ? "pdf.gross" : "pdf.net"));
        paragraph(letter.closing);
    }

    private void footers() throws IOException {
        for (int i = 0; i < pages.size(); i++) {
            try (PDPageContentStream s = new PDPageContentStream(doc, pages.get(i), PDPageContentStream.AppendMode.APPEND, true, true)) {
                out = s;
                String left = letter.sender.isEmpty() ? list.name : letter.sender.get(0) + " \u00b7 " + list.name;
                text(fit(left, 380, 8), MARGIN, 32, 8, false, GRAY, 0);
                text(texts.tr("pdf.page", String.valueOf(i + 1), String.valueOf(pages.size())), PDRectangle.A4.getWidth() - MARGIN, 32, 8, false, GRAY, 1);
            }
        }
    }

    /**
     * @param align 0: starts at x, 1: ends at x
     */
    private void text(String s, float at, float ty, float size, boolean bold, Color color, int align) throws IOException {
        String t = clean(s);
        if (t.isEmpty()) {
            return;
        }
        out.saveGraphicsState();
        out.beginText();
        out.setFont(font, size);
        out.setNonStrokingColor(color);
        if (bold) {
            //PDFBox brings only the regular font: drawn with an outline it is bold
            out.setStrokingColor(color);
            out.setLineWidth(size * 0.035f);
            out.setRenderingMode(RenderingMode.FILL_STROKE);
        }
        out.newLineAtOffset(align == 1 ? at - width(t, size) : at, ty);
        out.showText(t);
        out.endText();
        out.restoreGraphicsState();
    }

    private float width(String clean, float size) throws IOException {
        return font.getStringWidth(clean) / 1000 * size;
    }

    /**
     * Characters the font does not have would stop the document
     */
    private String clean(String s) {
        StringBuilder b = new StringBuilder();
        String t = s == null ? "" : s;
        t.codePoints().forEach(c -> {
            String ch = Character.isWhitespace(c) || c == 0xA0 || c == 0x202F ? " " : new String(Character.toChars(c));
            if (Character.isISOControl(c) && !ch.equals(" ")) {
                return;
            }
            try {
                font.encode(ch);
                b.append(ch);
            } catch (IOException | IllegalArgumentException e) {
                b.append('?');
            }
        });
        return b.toString();
    }

    private String fit(String s, float max, float size) throws IOException {
        String t = clean(s);
        if (width(t, size) <= max) {
            return t;
        }
        while (!t.isEmpty() && width(t + "\u2026", size) > max) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "\u2026";
    }

    private List<String> wrap(String s, float max, float size) throws IOException {
        List<String> l = new ArrayList<String>();
        String line = "";
        for (String word : clean(s).trim().split("\\s+")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (width(next, size) > max && !line.isEmpty()) {
                l.add(line);
                next = word;
            }
            //a word longer than the column
            while (width(next, size) > max && next.length() > 1) {
                int n = next.length() - 1;
                while (n > 1 && width(next.substring(0, n), size) > max) {
                    n--;
                }
                l.add(next.substring(0, n));
                next = next.substring(n);
            }
            line = next;
        }
        l.add(line);
        return l;
    }

    // ------------------------------------------------------------- CSV
    static String csv(PriceList list, List<Line> lines, Letter letter, Texts texts) {
        PriceListDocument d = new PriceListDocument(list, letter, texts);
        StringBuilder b = new StringBuilder("\uFEFF");
        for (String k : new String[]{"pdf.col.number", "pdf.col.name", "col.group", "pdf.col.unit", "pdf.col.from"}) {
            b.append(cell(texts.tr(k))).append(';');
        }
        b.append(cell(texts.tr("pdf.col.price", currency()))).append("\r\n");
        for (Line l : lines) {
            for (Map.Entry<BigDecimal, BigDecimal> p : l.prices.entrySet()) {
                b.append(cell(l.article.number)).append(';').append(cell(l.article.name)).append(';').append(cell(l.article.group)).append(';')
                        .append(cell(l.article.unit)).append(';').append(plainNumber(p.getKey())).append(';')
                        .append(plainNumber(d.shown(p.getValue(), l))).append("\r\n");
            }
        }
        return b.toString();
    }

    private static String plainNumber(BigDecimal d) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.getDefault());
        f.setGroupingUsed(false);
        f.setMaximumFractionDigits(6);
        return f.format(d);
    }

    private static String cell(String s) {
        String t = s == null ? "" : s;
        //a text starting like a formula must not run in the spreadsheet of the customer
        if (!t.isEmpty() && "=+-@".indexOf(t.charAt(0)) >= 0) {
            t = "'" + t;
        }
        return t.matches("(?s).*[;\"\r\n].*") ? "\"" + t.replace("\"", "\"\"") + "\"" : t;
    }
}
