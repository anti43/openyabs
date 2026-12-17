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
package org.openyabs.gobd;

import static org.openyabs.gobd.GobdUtil.str;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JOptionPane;
import mpv5.db.objects.Item;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.SearchResult;
import mpv5.plugin.api.YabsExtension;

/**
 * GoBD compliance for YaBS (Germany): finalizing (Festschreibung) of invoices
 * on export with a SHA-256 hash chain, the allowed payment / dunning workflow,
 * protection against deleting, master data snapshots, cancellation invoices,
 * e-invoices as income, receipts of expenses, integrity checks, the Z1 auditor
 * view and the Z3 export (GDPdU / IDEA).
 * <p>
 * The Java version of the former Groovy plugin gobd_compliance.groovy. It keeps
 * the id of the script, so the settings, the archive folder and the database
 * tables stay; a copy of the script with the same id is not started twice.
 */
public final class GobdCompliance implements YabsExtension {

    /**
     * The id of the Groovy version (settings and data folder are named by it)
     */
    public static final String ID = "groovy.gobd-compliance";
    private Gobd gobd;
    private ExtensionContext ctx;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return GobdI18n.tr(ctx, "plugin.name");
    }

    @Override
    public String description() {
        return GobdI18n.tr(ctx, "plugin.description");
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "2.1.0");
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
    public boolean enabledByDefault() {
        return false;
    }

    @Override
    public String license() {
        return GPL_3;
    }

    @Override
    public java.util.List<String> screenshots() {
        return java.util.Arrays.asList(
                "https://raw.githubusercontent.com/wiki/anti43/openyabs/images/plugin-gobd.png",
                "https://raw.githubusercontent.com/wiki/anti43/openyabs/images/plugin-gobd-overview.png");
    }

    @Override
    public void start(ExtensionContext yabs) throws Exception {
        this.ctx = yabs;
        GobdI18n.register(yabs);
        if (!hasDatabase()) {
            //YaBS starts the plugins after login; without a database (tests, tools) the plugin stays inactive
            mpv5.logging.Log.Debug(GobdCompliance.class, "GoBD: no database connection, not active");
            return;
        }
        final Gobd g = new Gobd(yabs);
        gobd = g;
        g.archiveRoot();
        g.initSchema();
        g.inventory.initSchema();
        g.logStarted(version());
        final Audit audit = new Audit(g);
        final Pages pages = new Pages(g);
        //from the message "archived original not found": set up the archive folder
        g.openSettings = () -> javax.swing.SwingUtilities.invokeLater(() -> yabs.openTab(g.tr("tab.settings"), pages.settingsPage()));
        final Views views = new Views(g);

        yabs.addRecordModifier(g.modifier());
        yabs.onActivity(g::onActivity);
        yabs.addLockedDocumentProvider(g.lockedDocuments());
        yabs.addPrivacyContributor(g.privacyContributor());

        //the settings: under Settings › Plugins and from the overview (the menu keeps the three steps)
        yabs.addSettingsPage(g.tr("settings.title"),
                g.tr("settings.desc"),
                pages::settingsPage);

        yabs.addCommand(g.tr("cmd.finalize"), g.tr("cmd.finalize.desc"), () -> {
            Item doc = g.selectInvoice(g.tr("cmd.finalize"), false);
            if (doc != null) {
                g.finalizeDocument(doc, null);
            }
        });
        yabs.addCommand(g.tr("cmd.storno"), g.tr("cmd.storno.desc"), () -> {
            Item original = g.selectInvoice(g.tr("cmd.storno"), true);
            if (original != null) {
                g.stornoDocument(original);
            }
        });
        Overview.Actions actions = new Overview.Actions();
        actions.checkArchive = () -> yabs.background(() -> {
            try {
                return audit.checkArchive();
            } catch (Exception e) {
                return g.tr("audit.check.failPrefix", e.getMessage());
            }
        }, this::report);
        actions.checkReceipts = () -> yabs.background(() -> {
            try {
                return audit.checkReceipts();
            } catch (Exception e) {
                return g.tr("audit.check.receiptFailPrefix", e.getMessage());
            }
        }, this::report);
        actions.exportZ3 = () -> {
            String defaultYear = String.valueOf(LocalDate.now().getYear());
            String input = JOptionPane.showInputDialog(null, g.tr("dialog.exportZ3.prompt"), defaultYear);
            if (input == null || input.isBlank()) {
                return;
            }
            String trimmed = input.trim();
            final LocalDate fromDate;
            final LocalDate toDate;
            final int auditYear;
            if (GobdUtil.isInteger(trimmed)) {
                auditYear = Integer.parseInt(trimmed);
                fromDate = LocalDate.of(auditYear, 1, 1);
                toDate = LocalDate.of(auditYear, 12, 31);
            } else {
                String[] parts = trimmed.split("\\.\\.|\\s+to\\s+|\\s+bis\\s+", 2);
                if (parts.length != 2) {
                    g.error(g.tr("dialog.exportZ3.invalidDate", trimmed, trimmed));
                    return;
                }
                try {
                    fromDate = LocalDate.parse(parts[0].trim());
                    toDate = LocalDate.parse(parts[1].trim());
                } catch (Exception ex) {
                    g.error(g.tr("dialog.exportZ3.invalidDate", parts[0].trim(), parts[1].trim()));
                    return;
                }
                if (fromDate.isAfter(toDate)) {
                    g.error(g.tr("dialog.exportZ3.invalidDate", fromDate.toString(), toDate.toString()));
                    return;
                }
                auditYear = toDate.getYear();
            }
            yabs.background(() -> {
                try {
                    return audit.exportAuditArchive(fromDate, toDate);
                } catch (Exception e) {
                    throw new IllegalStateException(g.tr("error.exportFailed", e.getMessage()), e);
                }
            }, zip -> {
                g.logAudit("EXPORT", auditYear, "Z3_EXPORTED", fromDate + ".." + toDate, zip.getFileName().toString(), null,
                        g.tr("audit.msg.z3Exported", zip.getFileName()));
                g.notifyQuiet(g.tr("notify.z3Exported", zip), null);
                yabs.openFile(zip.getParent().toFile());
            });
        };
        actions.openSettings = () -> yabs.openTab(g.tr("tab.settings"), pages.settingsPage());
        yabs.addCommand(g.tr("cmd.overview"),
                g.tr("cmd.overview.desc"),
                () -> yabs.openTab(g.tr("tab.overview"), new Overview(g, pages, actions).build()));

        //Search anything (Shift Shift): finalized invoices and income by number
        yabs.addSearchProvider(text -> {
            List<SearchResult> results = new ArrayList<SearchResult>();
            if (text == null || text.trim().length() < 2) {
                return results;
            }
            String q = "%" + GobdUtil.likeEscape(text.trim().toLowerCase()) + "%";
            for (Object[] r : g.q("SELECT document_id, document_number, status, finalized_at, archive_path FROM gobd_document_lock"
                    + " WHERE LOWER(document_number) LIKE ? ESCAPE '!' ORDER BY chain_seq DESC, finalized_at DESC", q)) {
                results.add(new SearchResult(g.tr("search.doc.title", r[1], r[2]), g.tr("search.doc.sub", r[3]),
                        () -> g.openArchived(str(r[4]))));
            }
            for (Object[] r : g.q("SELECT revenue_id, document_number, status, imported_at, archive_path FROM gobd_income_lock"
                    + " WHERE LOWER(document_number) LIKE ? ESCAPE '!' ORDER BY chain_seq DESC, imported_at DESC", q)) {
                results.add(new SearchResult(g.tr("search.inc.title", r[1], r[2]), g.tr("search.inc.sub", r[3]),
                        () -> g.openArchived(str(r[4]))));
            }
            return results;
        });

        yabs.onView(views::decorate);
        //receipts of expenses attached without the plugin (or before): into the hash chain
        //then the inventory seal: what existed before the plugin or was changed without it
        yabs.background(() -> {
            int n = g.chainReceipts();
            if (n > 0) {
                g.status(g.tr("status.receiptsChained", n));
            }
            try {
                return g.inventory.sealAtStart();
            } catch (Exception e) {
                throw new IllegalStateException(g.tr("error.sealFailed", e.getMessage()), e);
            }
        }, this::reportSeal);
        yabs.onStop(g::stop);
        g.status(g.tr("status.pluginLoaded", version()));
    }

    private static boolean hasDatabase() {
        try {
            return mpv5.db.common.DatabaseConnection.getConnector() != null
                    && mpv5.db.common.DatabaseConnection.getConnector().getConnection() != null;
        } catch (Throwable e) {
            return false;
        }
    }

    private void report(String text) {
        if (gobd == null) {
            return;
        }
        if (text != null && (text.startsWith("FEHLER") || text.startsWith("ERROR"))) {
            gobd.error(text);
        } else {
            gobd.popup(text);
        }
    }

    /**
     * Changes without the plugin are shown (dialog), else only a note
     */
    private void reportSeal(Inventory.Result r) {
        if (gobd == null) {
            return;
        }
        if (r.suspicious()) {
            gobd.error(r.message());
        } else {
            gobd.notifyQuiet(r.message(), null);
        }
    }

    @Override
    public void stop() {
        //the context runs Gobd.stop (onStop)
        gobd = null;
        ctx = null;
    }

    /**
     * @return the archive folder (for tests and other plugins)
     */
    Path archiveRoot() {
        return gobd == null ? null : gobd.archiveRoot();
    }
}
