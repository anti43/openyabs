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
package org.openyabs.pricelist;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import javax.swing.JTable;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Address;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Template;
import mpv5.globals.CompanyInfo;
import mpv5.globals.Constants;
import mpv5.handler.ContactService;
import mpv5.handler.TemplateImportService;
import mpv5.logging.Log;
import mpv5.utils.export.Export;
import mpv5.utils.export.ODTFile2;
import mpv5.utils.export.SmallBusiness;
import mpv5.utils.files.TableHtmlWriter;
import org.openyabs.pricelist.PriceListService.Line;
import org.openyabs.pricelist.PriceRules.PriceList;

/**
 * Renders a price list through OpenYaBS's standard ODT template pipeline
 * ({@link Template}, {@link Export}, {@link ODTFile2} — pure Java via
 * xdocreport/ODFDOM/iText, no LibreOffice required), exports tables as HTML via
 * {@link TableHtmlWriter}, and generates CSV files.
 */
final class PriceListDocument {

    static final String TEMPLATE_RESOURCE = "/org/openyabs/pricelist/templates/pricelist.odt";
    static final String DEFAULT_TEMPLATE_NAME = "Preisliste (Standard)";
    static final String SETTING_TEMPLATE = "pricelists.template";

    /**
     * What is printed around the prices
     */
    static final class Letter {

        Contact contact;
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
        LocalDate date = LocalDate.now();
    }

    /**
     * Translates a key with arguments
     */
    interface Texts {

        String tr(String key, Object... args);
    }

    private final Texts texts;
    private final PriceList list;
    private final Letter letter;

    private PriceListDocument(PriceList list, Letter letter, Texts texts) {
        this.list = list;
        this.letter = letter;
        this.texts = texts;
    }

    // ------------------------------------------------------------- template management
    static Template resolveTemplate() {
        String configured = mpv5.globals.GlobalSettings.hasProperty(SETTING_TEMPLATE)
                ? PriceListService.nn(mpv5.globals.GlobalSettings.getProperty(SETTING_TEMPLATE)) : "";
        if (!configured.isEmpty() && !"null".equals(configured)) {
            Template t = TemplateImportService.findTemplateByName(configured);
            if (t != null) {
                if (DEFAULT_TEMPLATE_NAME.equals(PriceListService.nn(t.__getCname())) && isOutdatedTemplate(t)) {
                    try {
                        return importDefaultTemplate();
                    } catch (Exception e) {
                        Log.Debug(PriceListDocument.class, e);
                    }
                }
                return t;
            }
        }
        Template def = TemplateImportService.findTemplateByName(DEFAULT_TEMPLATE_NAME);
        if (def != null && !isOutdatedTemplate(def)) {
            return def;
        }
        try {
            return importDefaultTemplate();
        } catch (Exception e) {
            Log.Debug(PriceListDocument.class, e);
            return def;
        }
    }

    static Template importDefaultTemplate() throws Exception {
        Template existing = TemplateImportService.findTemplateByName(DEFAULT_TEMPLATE_NAME);
        if (existing != null && isOutdatedTemplate(existing) && existing.getFile() != null) {
            try (java.io.InputStream in = PriceListDocument.class.getResourceAsStream(TEMPLATE_RESOURCE)) {
                if (in != null) {
                    java.nio.file.Files.copy(in, existing.getFile().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    mpv5.handler.TemplateHandler.clearCache();
                }
            }
            return existing;
        }
        TemplateImportService.PluginTemplateResult r = TemplateImportService.importPluginTemplate(
                PriceListDocument.class,
                TEMPLATE_RESOURCE,
                DEFAULT_TEMPLATE_NAME,
                Constants.TYPE_JOURNAL,
                "1,2,3,4,5,6,7",
                "Standard price list ODT template");
        return r.template;
    }

    private static boolean isOutdatedTemplate(Template t) {
        if (t == null) {
            return false;
        }
        try {
            File odt = t.getFile();
            if (odt == null || !odt.isFile()) {
                return false;
            }
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(odt)) {
                java.util.zip.ZipEntry entry = z.getEntry("content.xml");
                if (entry == null) {
                    return false;
                }
                try (java.io.InputStream in = z.getInputStream(entry)) {
                    String xml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    if (xml.contains("table:table-header-rows")
                            || !xml.contains("office:font-face-decls")
                            || xml.contains("<office:text>\n")
                            || xml.contains("<office:text>\r")
                            || xml.contains("<office:text> ")) {
                        return true;
                    }
                }
                java.util.zip.ZipEntry styles = z.getEntry("styles.xml");
                if (styles != null) {
                    try (java.io.InputStream in = z.getInputStream(styles)) {
                        String sxml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        if (sxml.contains("style:print-orientation=\"landscape\"")) {
                            return true;
                        }
                    }
                }
                return false;
            }
        } catch (Exception e) {
            Log.Debug(PriceListDocument.class, e);
            return false;
        }
    }

    static List<Template> availableTemplates() {
        List<Template> result = new ArrayList<Template>();
        try {
            for (DatabaseObject o : DatabaseObject.getObjects(Context.getTemplate())) {
                Template t = (Template) o;
                if (t.getFile() != null && t.getFile().getName().toLowerCase(Locale.ROOT).endsWith(".odt")) {
                    result.add(t);
                }
            }
            result.sort((a, b) -> PriceListService.nn(a.__getCname()).compareToIgnoreCase(PriceListService.nn(b.__getCname())));
        } catch (Exception e) {
            Log.Debug(PriceListDocument.class, e);
        }
        return result;
    }

    // ------------------------------------------------------------- letter data
    /**
     * @param contact null: a list without address
     */
    static Letter letter(Contact contact, String closing, File ignoredLogo) {
        Letter l = new Letter();
        l.contact = contact;
        Function<String, String> company = CompanyInfo::getProperty;
        String name = company.apply("business").isEmpty() ? company.apply("name") : company.apply("business");
        add(l.sender, name);
        add(l.sender, company.apply("street"));
        add(l.sender, (company.apply("zip") + " " + company.apply("city")).trim());
        add(l.sender, company.apply("phone"));
        add(l.sender, company.apply("email"));
        l.closing = closing;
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

    private static String currency() {
        return mpv5.globals.GlobalSettings.hasProperty("org.openyabs.exportproperty.currency")
                ? mpv5.globals.GlobalSettings.getProperty("org.openyabs.exportproperty.currency") : "\u20ac";
    }

    // ------------------------------------------------------------- ODT / PDF via OpenYaBS template engine
    /**
     * Renders the price list using OpenYaBS's standard {@link Template} +
     * {@link Export} + {@link ODTFile2} engine. If {@code target} ends with
     * {@code .pdf}, xdocreport converts it to PDF in pure Java; otherwise a
     * filled {@code .odt} file is written.
     */
    static void render(File target, Template template, PriceList list, List<Line> lines, Letter letter, Texts texts) throws Exception {
        if (template == null || template.getFile() == null || !template.getFile().isFile()) {
            throw new IOException(texts.tr("problem.noTemplate"));
        }
        PriceListDocument d = new PriceListDocument(list, letter, texts);
        Export ex = new Export(template);
        ex.putAll(d.fields());
        ex.put("pricelist." + ODTFile2.KEY_TABLE + "1", d.tableRows(lines));
        ex.setTemplate(new ODTFile2(template.getFile().getPath()));
        ex.setTargetFile(target);
        Exception failure = ex.waitFor();
        if (failure != null) {
            throw failure;
        }
    }

    Map<String, Object> fields() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        Function<String, String> co = CompanyInfo::getProperty;
        String companyName = co.apply("business").isEmpty() ? co.apply("name") : co.apply("business");
        map.put("companyinfo.company", companyName);
        map.put("companyinfo.business", co.apply("business"));
        map.put("companyinfo.name", co.apply("name"));
        map.put("companyinfo.street", co.apply("street"));
        map.put("companyinfo.zip", co.apply("zip"));
        map.put("companyinfo.city", co.apply("city"));
        map.put("companyinfo.phone", co.apply("phone"));
        map.put("companyinfo.email", co.apply("email"));

        if (letter.contact != null) {
            Address a = letter.contact.getDefaultaddress();
            map.put("contact.company", PriceListService.nn(a.__getCompany()));
            map.put("contact.prename", PriceListService.nn(a.__getPrename()));
            map.put("contact.cname", PriceListService.nn(a.__getCname()));
            map.put("contact.department", PriceListService.nn(a.__getDepartment()));
            map.put("contact.street", PriceListService.nn(a.__getStreet()));
            map.put("contact.zip", PriceListService.nn(a.__getZip()));
            map.put("contact.city", PriceListService.nn(a.__getCity()));
            map.put("contact.cnumber", letter.customerNumber);
        } else {
            for (String k : new String[]{"company", "prename", "cname", "department", "street", "zip", "city", "cnumber"}) {
                map.put("contact." + k, "");
            }
        }

        map.put("pricelist.title", texts.tr("pdf.title", list.name));
        map.put("pricelist.name", list.name);
        map.put("pricelist.validity", validity(list, texts));
        map.put("pricelist.date", day(letter.date));
        map.put("pricelist.customernumber", letter.customerNumber.isEmpty() ? "" : texts.tr("pdf.customerNumber", letter.customerNumber));
        map.put("pricelist.note", list.note == null ? "" : list.note);
        map.put("pricelist.closing", letter.closing == null ? "" : letter.closing);
        map.put("pricelist.taxnote", letter.smallBusiness ? letter.smallBusinessNote : texts.tr(list.gross ? "pdf.gross" : "pdf.net"));
        map.put("pricelist.col.number", texts.tr("pdf.col.number"));
        map.put("pricelist.col.name", texts.tr("pdf.col.name"));
        map.put("pricelist.col.unit", texts.tr("pdf.col.unit"));
        map.put("pricelist.col.from", texts.tr("pdf.col.from"));
        map.put("pricelist.col.standard", list.showStandard ? texts.tr("pdf.col.standard") : "");
        map.put("pricelist.col.discount", list.showStandard ? texts.tr("pdf.col.discount") : "");
        map.put("pricelist.col.price", texts.tr("pdf.col.price", currency()));
        return map;
    }

    List<String[]> tableRows(List<Line> lines) {
        List<String[]> rows = new ArrayList<String[]>();
        String lastGroup = null;
        for (Line l : lines) {
            String g = PriceListService.nn(l.article.group);
            if (!g.isEmpty() && !g.equals(lastGroup)) {
                rows.add(new String[]{"", g, "", "", "", "", ""});
                lastGroup = g;
            }
            boolean first = true;
            for (Map.Entry<BigDecimal, BigDecimal> p : l.prices.entrySet()) {
                BigDecimal stdNet = l.article.standard(p.getKey());
                BigDecimal stdShown = shown(stdNet, l);
                BigDecimal priceShown = shown(p.getValue(), l);
                BigDecimal pct = PriceRules.percent(stdNet, p.getValue());
                rows.add(new String[]{
                    first ? l.article.number : "",
                    first ? l.article.name : "",
                    first ? l.article.unit : "",
                    p.getKey().signum() == 0 ? "" : number(p.getKey()),
                    list.showStandard ? money(stdShown, list.decimals) : "",
                    list.showStandard && pct != null ? number(pct) + " %" : "",
                    money(priceShown, list.decimals)
                });
                first = false;
            }
        }
        return rows;
    }

    // ------------------------------------------------------------- HTML export (same as JournalPanel)
    static File html(File target, JTable table) {
        return new TableHtmlWriter(table, target, table.getShowHorizontalLines(), table.getShowVerticalLines()).createHtml();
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
