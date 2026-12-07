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
package org.openyabs.pruefung;

import java.io.File;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.objects.Item;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.SearchResult;
import mpv5.plugin.api.YabsExtension;
import org.openyabs.pruefung.archive.ArchiveService;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.pdfa.FopPdfAService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.service.InspectionWorkflowService;
import org.openyabs.pruefung.service.PruefungPrivacyContributor;
import org.openyabs.pruefung.ui.PruefungWorkbenchUi;

/**
 * openYabs plugin for periodic inspection of fixed electrical installations
 * (ortsfeste elektrische Anlagen). Local openYabs is the System of Record; an
 * optional ephemeral PostgreSQL or MySQL/MariaDB bridge synchronizes field
 * tablets.
 */
public final class PruefungPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.pruefung";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Prüf-System (Ortsfeste Anlagen)";
    }

    @Override
    public String description() {
        return "Wiederkehrende Prüfung ortsfester elektrischer Anlagen: Regelpakete (Format 1.2), "
                + "Auftrags- und Anlagenverwaltung, Bewertung, PDF/A-3b-Prüfberichte und Tablet-Sync.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "openYabs";
    }

    @Override
    public String minYabsVersion() {
        return "2.0.10";
    }

    @Override
    public void start(ExtensionContext ctx) throws Exception {
        start(ctx, PruefungPlugin::currentConnection);
    }

    void start(ExtensionContext ctx, java.util.function.Supplier<Connection> connectionSupplier) throws Exception {
        // The plugin owns its tables (pruef_*): it creates and migrates them itself on the
        // existing openYabs database connection, like the other bundled plugins. A failure
        // here makes start() fail, so openYabs shows the plugin as failed.
        new JdbcMigrationService(ID, connectionSupplier).migrate(PruefungMigrations.all());
        PruefungRepository repo = new PruefungRepository(connectionSupplier);
        ArchiveService archive = new LocalArchiveService(ID, new File(ctx.dataFolder(), "archive"), connectionSupplier);
        VariableCatalog catalog = VariableCatalog.loadBundled();

        BridgeConfig bridgeConfig = PruefungWorkbenchUi.loadBridgeNonSecretSettings(ctx.settings());
        EncryptedCredentialStore credStore = new EncryptedCredentialStore(new File(ctx.dataFolder(), "bridge-credentials.enc"));
        BridgeAdminClient bridgeClient = new BridgeAdminClient(bridgeConfig, credStore);

        InspectionWorkflowService workflow = new InspectionWorkflowService(repo, archive, new FopPdfAService(), catalog, bridgeClient);
        PruefungWorkbenchUi ui = new PruefungWorkbenchUi(ctx, repo, workflow, bridgeConfig, credStore);

        // Fail-Closed GDPR PrivacyContributor
        ctx.addPrivacyContributor(new PruefungPrivacyContributor(repo, archive, workflow::bridgeClient));

        // LockedDocumentProvider for finalized protocols linked to openYabs items
        ctx.addLockedDocumentProvider(archive.asLockedDocumentProvider(record -> {
            if (!(record instanceof Item) || record.__getIDS() <= 0) {
                return null;
            }
            try {
                return repo.findFinalizedOrderByItemId(record.__getIDS())
                        .map(o -> o.pdfArchiveId)
                        .orElse(null);
            } catch (Exception ignored) {
                return null;
            }
        }));

        // Setup page (Bridge, TLS, Tablets) + main workbench command
        ctx.addSetup("Prüf-System: Setup & Bridge", "Prüf-System",
                "Remote-SQL-Brücke (PostgreSQL/MySQL), geschützte Zugangsdaten und Tablet-Verwaltung",
                ui::createSetupPage);
        ctx.addCommand("Prüf-System: Aufträge & Prüfungen",
                "Übersicht über Prüfaufträge, Regelpakete (Format 1.2), Objekte, Bewertung und PDF/A-3b-Berichte",
                () -> ctx.openTab("Prüf-System (Ortsfeste Anlagen)", ui.createMainWorkbench()));

        // Search anything integration (Shift-Shift)
        ctx.addSearchProvider(query -> {
            List<SearchResult> results = new ArrayList<SearchResult>();
            if (query == null || query.trim().length() < 2) {
                return results;
            }
            String needle = query.trim().toLowerCase(Locale.ROOT);
            try {
                for (InspectionOrder o : repo.listOrders()) {
                    String nr = o.protokollnummer == null ? o.orderId : o.protokollnummer;
                    if (nr.toLowerCase(Locale.ROOT).contains(needle) || o.status.dbValue.contains(needle)) {
                        results.add(new SearchResult("Prüfauftrag " + nr, o.status.dbValue + " (v" + o.versionNr + ")",
                                () -> ctx.openTab("Prüf-System (Ortsfeste Anlagen)", ui.createMainWorkbench())));
                    }
                }
                for (InspectionObject obj : repo.listObjects()) {
                    if (obj.bezeichnung != null && obj.bezeichnung.toLowerCase(Locale.ROOT).contains(needle)) {
                        results.add(new SearchResult("Prüfobjekt " + obj.bezeichnung,
                                obj.standortOrt == null ? "" : obj.standortOrt,
                                () -> ctx.openTab("Prüf-System (Ortsfeste Anlagen)", ui.createMainWorkbench())));
                    }
                }
            } catch (Exception ignored) {
            }
            return results;
        });

        // Offline-tolerant background bridge check (never blocks EDT, never fails startup if offline)
        if (bridgeConfig.enabled) {
            ctx.background(() -> workflow.bridgeClient().testConnection(), status -> {
                if (!status.online()) {
                    ctx.notify("Prüf-System gestartet (Offline-Modus – " + status.message() + ")");
                }
            });
        }
    }

    private static Connection currentConnection() {
        DatabaseConnection dc = DatabaseConnection.getConnector();
        return dc == null ? null : dc.getConnection();
    }
}
