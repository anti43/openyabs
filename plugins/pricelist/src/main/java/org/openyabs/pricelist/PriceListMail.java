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
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import mpv5.db.objects.Contact;
import mpv5.db.objects.User;
import mpv5.globals.GlobalSettings;
import mpv5.logging.Log;
import mpv5.mail.MailConfiguration;
import mpv5.mail.SimpleMail;
import mpv5.plugin.api.ExtensionContext;
import mpv5.utils.export.Export;
import org.openyabs.pricelist.PriceListService.Line;
import org.openyabs.pricelist.PriceListStore.Settings;
import org.openyabs.pricelist.PriceRules.PriceList;

/**
 * A price list on its way to one customer: the PDF, the e-mail, the record
 */
final class PriceListMail {

    static final String LOGO = "logo";

    final PriceList list;
    final Contact contact;
    final List<Line> lines;
    final String digest;
    private final ExtensionContext yabs;

    /**
     * @param contact null: the list without address
     */
    PriceListMail(ExtensionContext yabs, PriceList list, Contact contact, List<Line> lines) {
        this.yabs = yabs;
        this.list = list;
        this.contact = contact;
        this.lines = lines;
        this.digest = PriceListService.digest(list, lines);
    }

    File pdf() throws Exception {
        return renderFile("pdf");
    }

    File odt() throws Exception {
        return renderFile("odt");
    }

    private File renderFile(String ext) throws Exception {
        mpv5.db.objects.Template template = PriceListDocument.resolveTemplate();
        if (template == null) {
            throw new IOException(yabs.tr("problem.noTemplate"));
        }
        File dir = Files.createTempDirectory("yabs-pricelist").toFile();
        dir.deleteOnExit();
        File f = new File(dir, fileName() + "." + ext);
        f.deleteOnExit();
        PriceListDocument.render(f, template, list, lines, letter(), yabs::tr);
        return f;
    }

    PriceListDocument.Letter letter() {
        return PriceListDocument.letter(contact, Settings.load().closing, null);
    }

    String fileName() {
        String s = yabs.tr("pdf.title", list.name) + (contact == null ? "" : " " + PriceListService.nn(contact.__getCNumber()));
        return s.trim().replaceAll("[^\\p{L}\\p{N} ._-]", "_").replaceAll("\\s+", "_");
    }

    // ------------------------------------------------------------- e-mail
    static boolean isMailConfigured() {
        try {
            MailConfiguration m = User.getCurrentUser().getMailConfiguration();
            return m != null && m.getSmtpHost() != null && !m.getSmtpHost().trim().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    static String address(Contact c) {
        String m = c == null ? "" : PriceListService.nn(c.__getMailaddress());
        return m.indexOf('@') > 0 ? m : "";
    }

    SimpleMail mail(List<String> log) {
        User u = User.getCurrentUser();
        SimpleMail m = new SimpleMail(log);
        m.setMailConfiguration(u.getMailConfiguration());
        m.setSenderName(u.__getFullname());
        m.setRecipientsAddress(address(contact));
        m.setCCAddress(setting(Export.KEY_MAIL_CC));
        m.setBccAddress(setting(Export.KEY_MAIL_BCC));
        Settings s = Settings.load();
        m.setSubject(fill(s.mailSubject.isEmpty() ? yabs.tr("mail.subject.default") : s.mailSubject));
        m.setText(fill(s.mailText.isEmpty() ? yabs.tr("mail.text.default") : s.mailText));
        return m;
    }

    private static String setting(String key) {
        return GlobalSettings.hasProperty(key) ? GlobalSettings.getProperty(key) : null;
    }

    private String fill(String text) {
        String company = mpv5.globals.CompanyInfo.getProperty("business");
        return fill(text, list.name, PriceListDocument.validity(list, yabs::tr), contact == null ? "" : PriceListService.name(contact),
                company.isEmpty() ? mpv5.globals.CompanyInfo.getProperty("name") : company);
    }

    /**
     * The placeholders work in both languages
     */
    static String fill(String text, String list, String validity, String customer, String company) {
        return text.replace("{liste}", list).replace("{list}", list)
                .replace("{g\u00fcltigkeit}", validity).replace("{validity}", validity)
                .replace("{kunde}", customer).replace("{customer}", customer)
                .replace("{firma}", company).replace("{company}", company);
    }

    /**
     * Records the shipping with a copy of the PDF
     */
    void record(File pdf, String recipient) throws Exception {
        PriceListService.recordSent(PriceListStore.connection(), yabs.dataFolder(), list, contact.__getIDS(), recipient, digest, pdf);
    }

    /**
     * Sends without asking and records it
     *
     * @return null if it was sent, else the reason
     */
    String send() {
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        try {
            SimpleMail m = mail(log);
            File pdf = pdf();
            m.set(pdf, null);
            if (m.isSent()) {
                record(pdf, m.getRecipientsAddress());
                return null;
            }
        } catch (Exception e) {
            Log.Debug(PriceListMail.class, e);
            log.add(String.valueOf(e.getMessage()));
        }
        return log.isEmpty() ? yabs.tr("send.failed") : String.join(" ", log).trim();
    }

    /**
     * @param cache list id to its entries, see {@link PriceListService#lines}
     */
    static PriceListMail of(ExtensionContext yabs, Connection c, PriceList list, Contact contact, PriceListService.Catalog catalog,
            Map<Integer, Map<Integer, List<PriceRules.Entry>>> cache) throws java.sql.SQLException {
        return new PriceListMail(yabs, list, contact, PriceListService.lines(c, list, contact == null ? 0 : contact.__getIDS(), catalog, cache));
    }
}
