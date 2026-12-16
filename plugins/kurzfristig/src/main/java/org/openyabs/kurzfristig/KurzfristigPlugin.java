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
package org.openyabs.kurzfristig;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JFileChooser;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.JournalExport;
import mpv5.plugin.api.JournalExportContext;
import mpv5.plugin.api.SearchResult;
import mpv5.plugin.api.YabsExtension;
import org.openyabs.kurzfristig.db.SchemaMigrator;
import org.openyabs.kurzfristig.db.ShortTermRepository;
import org.openyabs.kurzfristig.docs.TemplateFields;
import org.openyabs.kurzfristig.export.DatevLohnExport;
import org.openyabs.kurzfristig.export.PortalHandoverReport;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.service.SettingsStore;
import org.openyabs.kurzfristig.service.ShortTermService;
import org.openyabs.kurzfristig.ui.Assistants;
import org.openyabs.kurzfristig.ui.SettingsPage;
import org.openyabs.kurzfristig.ui.Workbench;

/**
 * Kurzfristige Beschäftigung: employees, contracts,
 * time records, payroll with the flat tax, GoBD-compliant payroll
 * records and hand-over to SV-Meldeportal, Mein ELSTER and DATEV.
 * <p>
 * The plugin transmits nothing itself (no DEÜV/ELSTER interface), so OpenYABS
 * needs no system examination: all values are entered
 * manually in the official portals.
 */
public final class KurzfristigPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.kurzfristig";
    private ExtensionContext ctx;
    private ShortTermService service;
    private Connection serviceConnection;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Kurzfristige Beschäftigung";
    }

    @Override
    public String description() {
        return "Aushilfen: Zeitgrenzen 70 Tage / 3 Monate, Mindestlohn, Pauschalsteuer 25 %,"
                + " Umlagen U1/U2/U3, Entgeltabrechnung, Arbeitszeitnachweis, GoBD-Archiv und Übergabe an SV-Meldeportal, ELSTER und DATEV";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "OpenYaBS Community";
    }

    @Override
    public String minYabsVersion() {
        return "2.0.10";
    }

    @Override
    public String license() {
        return GPL_3;
    }

    @Override
    public java.util.List<String> screenshots() {
        return java.util.Arrays.asList(
                "https://raw.githubusercontent.com/wiki/anti43/openyabs/images/kurzfristig-uebersicht.png",
                "https://raw.githubusercontent.com/wiki/anti43/openyabs/images/kurzfristig-vertraege.png",
                "https://raw.githubusercontent.com/wiki/anti43/openyabs/images/kurzfristig-arbeitszeiten.png",
                "https://raw.githubusercontent.com/wiki/anti43/openyabs/images/kurzfristig-abrechnungen.png");
    }

    @Override
    public void start(ExtensionContext yabs) throws Exception {
        this.ctx = yabs;
        Connection c = connection();
        if (c == null) {
            mpv5.logging.Log.Debug(KurzfristigPlugin.class, "Kurzfristige Beschäftigung: keine Datenbankverbindung, nicht aktiv");
            return;
        }
        int v = SchemaMigrator.migrate(c);
        mpv5.logging.Log.Debug(KurzfristigPlugin.class, "Kurzfristige Beschäftigung: Schema-Version " + v);

        yabs.addSetup("Kurzfristige Beschäftigung", "Arbeitgeberdaten, Betriebsnummer, Kirchensteuerverfahren, BG und DATEV-Konten",
                () -> SettingsPage.create(yabs, this::service));
        yabs.addCommand("Kurzfristige Beschäftigung", "Beschäftigte, Arbeitszeiten, Abrechnungen und Entgeltunterlagen", () -> open(() -> {
            yabs.openTab("Kurzfristige Beschäftigung", Workbench.create(yabs, service()));
        }));
        yabs.addCommand("Kurzfristig: Aushilfe einstellen", "Assistent: Stammdaten, Statusprüfung, Vertrag, Meldungen und Personalfragebogen",
                () -> open(() -> Assistants.onboarding(yabs, service())));
        yabs.addCommand("Kurzfristig: Monat abrechnen", "Assistent: Arbeitszeiten erfassen, berechnen, prüfen und festschreiben",
                () -> open(() -> Assistants.payroll(yabs, service())));
        yabs.addCommand("Kurzfristig: Monatsabschluss", "Assistent: DEÜV-Meldungen, Beitragsnachweis, Lohnsteuer-Anmeldung und DATEV-Export",
                () -> open(() -> Assistants.monthEnd(yabs, service())));

        yabs.addCommand("Kurzfristig: Jahresabschluss", "Assistent: UV-Jahresmeldungen, Lohnnachweis an die BG, Abgleich Lohnsteuer, Lohnkonten",
                () -> open(() -> Assistants.yearEnd(yabs, service())));

        yabs.addTemplateFields(this::templateFields);
        yabs.addSearchProvider(this::search);
        yabs.addJournalExport(new JournalExport() {
            @Override
            public String title() {
                return "DATEV Aushilfslöhne (kurzfristig Beschäftigte)";
            }

            @Override
            public String tooltip() {
                return "Buchungsstapel der festgeschriebenen Abrechnungen im Zeitraum (EXTF, SKR03/SKR04)";
            }

            @Override
            public void export(JournalExportContext context) {
                exportJournal(context);
            }

            @Override
            public Map<String, byte[]> adviserPackageEntries(JournalExportContext context) throws Exception {
                return adviserEntries(context);
            }
        });
        yabs.onStop(() -> service = null);
    }

    @Override
    public void stop() {
        service = null;
    }

    private void open(Runnable r) {
        try {
            if (!SettingsStore.isConfigured()) {
                ctx.popup("Kurzfristige Beschäftigung: Bitte zuerst die Arbeitgeberdaten einrichten (Einstellungen › Plugins).");
            }
            r.run();
        } catch (Exception e) {
            ctx.error("Kurzfristige Beschäftigung: " + e.getMessage());
            mpv5.logging.Log.Debug(KurzfristigPlugin.class, e);
        }
    }

    private static Connection connection() {
        try {
            mpv5.db.common.DatabaseConnection dc = mpv5.db.common.DatabaseConnection.getConnector();
            return dc == null ? null : dc.getConnection();
        } catch (Throwable t) {
            return null;
        }
    }

    static String currentUser() {
        try {
            mpv5.db.objects.User u = mpv5.db.objects.User.getCurrentUser();
            String n = u == null ? null : u.__getCname();
            return n == null || n.isBlank() ? System.getProperty("user.name", "system") : n;
        } catch (Exception | LinkageError e) {
            return System.getProperty("user.name", "system");
        }
    }

    /**
     * @return the service on the current YaBS connection (recreated after a
     * reconnect)
     */
    synchronized ShortTermService service() {
        Connection c = connection();
        boolean closed;
        try {
            closed = c == null || c.isClosed();
        } catch (SQLException e) {
            closed = true;
        }
        if (closed) {
            throw new IllegalStateException("Keine Datenbankverbindung.");
        }
        if (service == null || serviceConnection != c) {
            service = new ShortTermService(new ShortTermRepository(c, currentUser()), ctx.dataFolder(), SettingsStore::load);
            serviceConnection = c;
        }
        return service;
    }

    /**
     * employee.* fields for YaBS templates of a contact (or of a document of
     * the contact) that is a short-term employee
     */
    private Map<String, Object> templateFields(mpv5.db.common.DatabaseObject obj) {
        int contactId = 0;
        if (obj instanceof mpv5.db.objects.Contact) {
            contactId = obj.__getIDS();
        } else if (obj instanceof mpv5.db.objects.Item i) {
            contactId = i.__getContactsids();
        }
        if (contactId <= 0) {
            return Map.of();
        }
        try {
            Employee e = service().repo().findEmployeeByContact(contactId);
            return e == null ? Map.of() : TemplateFields.employee(e);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private List<SearchResult> search(String q) {
        List<SearchResult> out = new ArrayList<>();
        if (q == null || q.trim().length() < 2) {
            return out;
        }
        String s = q.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            for (Employee e : service().repo().listEmployees(false)) {
                if (e.fullName().toLowerCase(java.util.Locale.ROOT).contains(s) || s.equalsIgnoreCase(e.personnelNumber)
                        || s.equalsIgnoreCase(e.svNumber.replace(" ", ""))) {
                    out.add(new SearchResult(e.fullName(), "Kurzfristig Beschäftigte(r), Pers.-Nr. " + e.personnelNumber,
                            () -> open(() -> Assistants.employee(ctx, service(), e))));
                }
            }
        } catch (Exception ignored) {
            //no search results without the plugin tables
        }
        return out;
    }

    static List<YearMonth> months(Date from, Date to) {
        List<YearMonth> out = new ArrayList<>();
        if (from == null || to == null) {
            return out;
        }
        YearMonth a = YearMonth.from(toLocal(from));
        YearMonth b = YearMonth.from(toLocal(to));
        for (YearMonth m = a; !m.isAfter(b) && out.size() < 120; m = m.plusMonths(1)) {
            out.add(m);
        }
        return out;
    }

    private static LocalDate toLocal(Date d) {
        return d instanceof java.sql.Date s ? s.toLocalDate() : d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }

    private Map<String, byte[]> adviserEntries(JournalExportContext context) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        ShortTermService svc = service();
        for (YearMonth m : months(context.from, context.to)) {
            if (!svc.datevBookings(m.getYear(), m.getMonthValue()).isEmpty()) {
                out.put("Lohn/" + DatevLohnExport.fileName(m.getYear(), m.getMonthValue()),
                        DatevLohnExport.encode(svc.datevCsv(m.getYear(), m.getMonthValue())));
                PortalHandoverReport r = svc.handover(m.getYear(), m.getMonthValue());
                out.put("Lohn/" + r.fileName(), r.toCsvBytes());
            }
        }
        return out;
    }

    private void exportJournal(JournalExportContext context) {
        try {
            Map<String, byte[]> files = adviserEntries(context);
            if (files.isEmpty()) {
                ctx.popup("Im Zeitraum gibt es keine festgeschriebenen Abrechnungen kurzfristig Beschäftigter.");
                return;
            }
            JFileChooser fc = new JFileChooser();
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle("Zielordner für den DATEV-Export");
            if (fc.showSaveDialog(context.parent) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            File dir = fc.getSelectedFile();
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                File target = new File(dir, f.getKey().substring(f.getKey().indexOf('/') + 1));
                Files.write(target.toPath(), f.getValue());
                if (context.onExported != null) {
                    context.onExported.accept(target);
                }
            }
            ctx.notify(files.size() + " Dateien exportiert nach " + dir.getAbsolutePath());
        } catch (Exception e) {
            ctx.error("DATEV-Export Aushilfslöhne: " + e.getMessage());
        }
    }
}
