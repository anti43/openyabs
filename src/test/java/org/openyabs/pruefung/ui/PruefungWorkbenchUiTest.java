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
package org.openyabs.pruefung.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import mpv5.db.common.DatabaseObjectModifier;
import mpv5.handler.Activity;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.PluginSettings;
import mpv5.plugin.api.SearchResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.bridge.BridgeConfig.AuthMode;
import org.openyabs.pruefung.bridge.BridgeConfig.BridgeType;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore;
import org.openyabs.pruefung.bridge.QrSetupPayload;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.pdfa.FopPdfAService;
import org.openyabs.pruefung.service.InspectionWorkflowService;

/**
 * End-to-end headless Swing UI tests for {@link PruefungWorkbenchUi} driving
 * all four workbench tabs, setup page, every toolbar action, dialogs, and
 * settings persistence via the package-private {@link PruefungWorkbenchUi.UiPrompts}
 * test seam.
 */
class PruefungWorkbenchUiTest {

    @TempDir
    Path tempDir;

    private static final class RecordingPrompts implements PruefungWorkbenchUi.UiPrompts {
        final List<String> messages = new ArrayList<String>();
        final Deque<Integer> confirmAnswers = new ArrayDeque<Integer>();
        final Deque<Integer> optionAnswers = new ArrayDeque<Integer>();
        final Deque<String> inputAnswers = new ArrayDeque<String>();
        final Deque<File> fileAnswers = new ArrayDeque<File>();
        Consumer<Object> confirmHook;

        @Override
        public void showMessage(Component parent, Object message, String title, int messageType) {
            messages.add(title + ": " + String.valueOf(message));
        }

        @Override
        public int showConfirm(Component parent, Object message, String title, int optionType, int messageType) {
            if (confirmHook != null) {
                confirmHook.accept(message);
            }
            return confirmAnswers.isEmpty() ? JOptionPane.OK_OPTION : confirmAnswers.removeFirst();
        }

        @Override
        public String showInput(Component parent, String message) {
            return inputAnswers.isEmpty() ? null : inputAnswers.removeFirst();
        }

        @Override
        public int showOption(Component parent, Object message, String title, Object[] options, Object initialValue) {
            return optionAnswers.isEmpty() ? 1 : optionAnswers.removeFirst();
        }

        @Override
        public File chooseOpenFile(Component parent) {
            return fileAnswers.isEmpty() ? null : fileAnswers.removeFirst();
        }
    }

    private static final class InMemorySettings implements PluginSettings {
        final Map<String, String> map = new LinkedHashMap<String, String>();

        @Override
        public String get(String key, String fallback) {
            return map.getOrDefault(key, fallback);
        }

        @Override
        public void set(String key, String value) {
            if (value == null) {
                map.remove(key);
            } else {
                map.put(key, value);
            }
        }
    }

    private static final class SyncContext implements ExtensionContext {
        final File dataDir;
        final InMemorySettings settings = new InMemorySettings();
        final List<String> notifications = new ArrayList<String>();
        final List<Throwable> backgroundErrors = new ArrayList<Throwable>();

        SyncContext(File dataDir) {
            this.dataDir = dataDir;
        }

        @Override
        public void addCommand(String title, String description, Runnable action) {
        }

        @Override
        public void addSettingsPage(String title, String description, Supplier<JComponent> page) {
        }

        @Override
        public void addSearchProvider(Function<String, List<SearchResult>> provider) {
        }

        @Override
        public void onActivity(Consumer<Activity.Entry> listener) {
        }

        @Override
        public void addRecordModifier(DatabaseObjectModifier modifier) {
        }

        @Override
        public void openTab(String title, JComponent content) {
        }

        @Override
        public void notify(String message) {
            notifications.add(message);
        }

        @Override
        public PluginSettings settings() {
            return settings;
        }

        @Override
        public File dataFolder() {
            return dataDir;
        }

        @Override
        public <T> void background(Supplier<T> work, Consumer<T> then) {
            try {
                T res = work.get();
                if (then != null) {
                    then.accept(res);
                }
            } catch (Throwable t) {
                backgroundErrors.add(t);
            }
        }
    }

    private static String syntheticUnverifiedRulePackage(String version) {
        return """
        {
          "formatVersion": "1.2",
          "paket": {
            "id": "ui-synth",
            "rulesVersion": "%s",
            "titel": "UI Test Regelpaket",
            "beschreibung": "Synthetisch",
            "benoetigtKatalogVersion": "1.0",
            "gueltigAb": "2026-01-01",
            "gueltigBis": null,
            "vorgaengerPaketId": null,
            "autor": "Test",
            "erstelltAm": "2026-01-01",
            "aenderungsnotiz": null
          },
          "quellen": [
            {"id": "src-1", "art": "Eigene_Festlegung", "kennung": "UI-1", "ausgabe": "2026",
             "aenderungen": [], "titel": "UI Quelle", "bezug": null, "abgerufenAm": null}
          ],
          "begriffe": [],
          "auswahllisten": [],
          "parameter": [
            {"id": "p-zs", "bezeichnung": "Z_S max", "symbol": "Z_max", "wert": 2.0, "einheit": "Ohm",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}},
            {"id": "p-frist", "bezeichnung": "Frist", "symbol": "T", "wert": 48, "einheit": "Monate",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 2", "verified": true, "verifiedBy": "Admin", "verifiedAt": "2026-01-01"}}
          ],
          "tabellen": [],
          "formeln": [
            {"id": "f-zs", "bezeichnung": "Z_S <= Z_max", "ergebnisTyp": "bedingung", "ergebnisEinheit": null,
             "berechnung": {"ausdruck": "Z_S <= Z_max", "variablen": [
               {"name": "Z_S", "herkunft": "katalog", "ref": "stromkreis.schleifenimpedanz_ZS", "einheit": "Ohm"},
               {"name": "Z_max", "herkunft": "parameter", "ref": "p-zs", "einheit": "Ohm"}
             ]},
             "darstellung": "Z_S <= Z_max",
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "pruefregeln": [
            {"id": "r-zs", "bezeichnung": "Z_S Pruefung", "ebene": "stromkreis",
             "messgroesse": "stromkreis.schleifenimpedanz_ZS", "ersatzverfahrenFuer": null,
             "anwendbarWenn": null, "formelId": "f-zs", "pflichtmessung": true,
             "beiNichtErfuellt": {"mangelklasseVorschlaege": [{"mangelschemaId": "ms-1", "klasseCode": "K1"}], "meldung": "Hoch"},
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 1", "verified": false, "verifiedBy": null, "verifiedAt": null}}
          ],
          "plausibilitaet": [],
          "mangelschemata": [
            {"id": "ms-1", "bezeichnung": "Schema", "klassen": [
              {"code": "K1", "bezeichnung": "Mangel", "rang": 1, "istMangel": true, "konsequenz": "Beheben",
               "erzeugtGefahrenhinweisBlatt": false,
               "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 3", "verified": true, "verifiedBy": "Admin", "verifiedAt": "2026-01-01"}}
            ], "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 3", "verified": true, "verifiedBy": "Admin", "verifiedAt": "2026-01-01"}}
          ],
          "rechtsrahmen": [
            {"id": "rr-1", "bezeichnung": "RR", "beschreibung": null, "quellenIds": ["src-1"],
             "mangelschemaId": "ms-1", "prueffristRichtwertParameterId": "p-frist",
             "prueffristVorschlaege": [], "pdfHinweisTextbausteinIds": [],
             "nachweis": {"quelleId": "src-1", "fundstelle": "Abs. 2", "verified": true, "verifiedBy": "Admin", "verifiedAt": "2026-01-01"}}
          ],
          "checklisten": [],
          "textbausteine": []
        }
        """.formatted(version);
    }

    private static <T extends Component> List<T> findAll(Component root, Class<T> type) {
        List<T> result = new ArrayList<T>();
        if (type.isInstance(root)) {
            result.add(type.cast(root));
        }
        if (root instanceof Container c) {
            for (Component child : c.getComponents()) {
                result.addAll(findAll(child, type));
            }
        }
        return result;
    }

    private static JButton buttonByPrefix(Component root, String prefix) {
        return findAll(root, JButton.class).stream()
                .filter(b -> b.getText() != null && b.getText().startsWith(prefix))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Button not found: " + prefix));
    }

    @Test
    void drivesAllFourWorkbenchTabsAndSetupPageEndToEnd() throws Exception {
        String db = "uitest_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            new JdbcMigrationService("org.openyabs.pruefung", () -> conn).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> conn);
            LocalArchiveService archive = new LocalArchiveService("org.openyabs.pruefung", tempDir.resolve("archive").toFile(), () -> conn);
            BridgeConfig cfg = new BridgeConfig();
            cfg.enabled = true;
            cfg.host = "bridge.local";
            cfg.port = 5432;
            EncryptedCredentialStore credStore = new EncryptedCredentialStore(tempDir.resolve("ui-creds.enc").toFile());
            SyncContext ctx = new SyncContext(tempDir.toFile());
            RecordingPrompts prompts = new RecordingPrompts();

            List<String> publishedPackages = new ArrayList<String>();
            List<String> revokedTablets = new ArrayList<String>();
            BridgeAdminClient stubBridge = new BridgeAdminClient(cfg, credStore) {
                @Override
                public ConnectionStatus testConnection() {
                    return new ConnectionStatus(true, "Online (Stub)");
                }

                @Override
                public void publishRulePackage(String paketUuid, String paketId, String rulesVersion,
                        String katalogVersion, String sha256, boolean isDraft, String canonicalJson) {
                    publishedPackages.add(paketUuid);
                }

                @Override
                public void pushOrder(String orderId, String assignedDeviceId, String snapshotJson) {
                }

                @Override
                public PulledOrderBundle pullAndVerifyOrder(String orderId) throws SQLException {
                    String payload = "{\"knoten\":[],\"paMesspunkte\":[],\"checklistenAntworten\":[],\"maengel\":[],\"unterschriften\":[]}";
                    String manifest = "{\"attachments\":[]}";
                    String sha = JcsCanonicalizer.sha256Hex(manifest.getBytes(StandardCharsets.UTF_8));
                    return new PulledOrderBundle(orderId, "hochgeladen", "tab-1", payload, manifest, sha, List.of(), List.of());
                }

                @Override
                public void markOrderAccepted(String orderId) {
                }

                @Override
                public boolean purgeOrder(String orderId) {
                    return true;
                }

                @Override
                public ProvisionedTablet provisionTablet(String label, Duration setupTtl) {
                    Instant exp = Instant.now().plus(Duration.ofMinutes(15));
                    QrSetupPayload qr = new QrSetupPayload("postgres", "bridge.local", 5432, "pruef_bridge",
                            "mode2", "tablet", "pw", "dev-ui-1", "tok-1", exp, "");
                    return new ProvisionedTablet("dev-ui-1", label, AuthMode.MODE2, "tablet", exp, qr);
                }

                @Override
                public void revokeTablet(String deviceId) {
                    revokedTablets.add(deviceId);
                }
            };

            InspectionWorkflowService wf = new InspectionWorkflowService(repo, archive, new FopPdfAService(),
                    VariableCatalog.loadBundled(), stubBridge);
            PruefungWorkbenchUi ui = new PruefungWorkbenchUi(ctx, repo, wf, cfg, credStore, prompts);
            JComponent workbench = ui.createMainWorkbench();
            assertNotNull(workbench);

            // Reconnect button in header
            buttonByPrefix(workbench, "Bridge neu verbinden").doClick();

            JTabbedPane tabs = findAll(workbench, JTabbedPane.class).get(0);
            assertEquals(4, tabs.getTabCount());
            Component ordersTab = tabs.getComponentAt(0);
            Component rpTab = tabs.getComponentAt(1);
            Component objTab = tabs.getComponentAt(2);
            Component bridgeTab = tabs.getComponentAt(3);

            // --- Empty-state guards on Orders tab ---
            buttonByPrefix(ordersTab, "Neu (Lokal").doClick();
            buttonByPrefix(ordersTab, "Neu: Visuelle Bestandsaufnahme").doClick();
            buttonByPrefix(ordersTab, "Gate prüfen").doClick(); // no order selected
            assertTrue(prompts.messages.stream().anyMatch(m -> m.contains("Objekt")));
            assertTrue(prompts.messages.stream().anyMatch(m -> m.contains("Auftrag auswählen")));

            // --- Tab 3: Objects & Instruments ---
            prompts.inputAnswers.add("Halle Nord");
            buttonByPrefix(objTab, "Prüfobjekt anlegen").doClick();
            prompts.inputAnswers.add("PROFITEST MXTRA");
            buttonByPrefix(objTab, "Messmittel anlegen").doClick();
            assertEquals(1, repo.listObjects().size());
            assertEquals(1, repo.listInstruments(false).size());

            // --- Tab 2: Rule Packages (Import, Filter, Batch-Verify, Release, Publish) ---
            Path rpFile = tempDir.resolve("ui-rp.json");
            Files.writeString(rpFile, syntheticUnverifiedRulePackage("2026.1"), StandardCharsets.UTF_8);
            prompts.fileAnswers.add(rpFile.toFile());
            buttonByPrefix(rpTab, "Regelpaket JSON importieren").doClick();

            JTable rpTable = findAll(rpTab, JTable.class).get(0);
            assertEquals(1, rpTable.getRowCount());
            rpTable.setRowSelectionInterval(0, 0);

            // Toggle "only unverified" filter
            JCheckBox onlyUnver = findAll(rpTab, JCheckBox.class).get(0);
            onlyUnver.doClick();
            onlyUnver.doClick();

            // Attempt release while unverified -> error dialog
            buttonByPrefix(rpTab, "Freigeben").doClick();
            assertTrue(prompts.messages.stream().anyMatch(m -> m.startsWith("Fehler:")));

            // Batch verify as 2026.2, select it, release it, publish to bridge
            prompts.inputAnswers.add("2026.2");
            buttonByPrefix(rpTab, "Stapel-Verifizierung").doClick();
            assertEquals(2, rpTable.getRowCount());
            int v2Row = -1;
            for (int r = 0; r < rpTable.getRowCount(); r++) {
                if ("2026.2".equals(rpTable.getValueAt(r, 2))) {
                    v2Row = r;
                }
            }
            assertTrue(v2Row >= 0);
            rpTable.setRowSelectionInterval(v2Row, v2Row);
            buttonByPrefix(rpTab, "Freigeben").doClick();
            for (int r = 0; r < rpTable.getRowCount(); r++) {
                if ("2026.2".equals(rpTable.getValueAt(r, 2))) {
                    rpTable.setRowSelectionInterval(r, r);
                    break;
                }
            }
            buttonByPrefix(rpTab, "Auf Bridge veröffentlichen").doClick();
            assertEquals(1, publishedPackages.size());

            // Import a second version to cover diff summary lines
            Path rpFile3 = tempDir.resolve("ui-rp3.json");
            Files.writeString(rpFile3, syntheticUnverifiedRulePackage("2026.3"), StandardCharsets.UTF_8);
            prompts.fileAnswers.add(rpFile3.toFile());
            buttonByPrefix(rpTab, "Regelpaket JSON importieren").doClick();

            // --- Tab 1: Orders & Evaluation ---
            // Cancel survey confirm, cancel mode option, then create survey (Bridge) & purchase consultation (Local)
            prompts.confirmAnswers.add(JOptionPane.CANCEL_OPTION);
            buttonByPrefix(ordersTab, "Neu: Visuelle Bestandsaufnahme").doClick();
            prompts.confirmAnswers.add(JOptionPane.OK_OPTION);
            prompts.optionAnswers.add(-1); // cancelled mode choice
            buttonByPrefix(ordersTab, "Neu: Visuelle Bestandsaufnahme").doClick();
            prompts.confirmAnswers.add(JOptionPane.OK_OPTION);
            prompts.optionAnswers.add(0); // Tablet (Bridge)
            buttonByPrefix(ordersTab, "Neu: Visuelle Bestandsaufnahme").doClick();
            prompts.confirmAnswers.add(JOptionPane.OK_OPTION);
            prompts.optionAnswers.add(1); // Direkt lokal
            buttonByPrefix(ordersTab, "Neu: Technische Kaufberatung").doClick();

            // Local & Bridge inspection orders
            buttonByPrefix(ordersTab, "Neu (Lokal").doClick();
            buttonByPrefix(ordersTab, "Neu (Tablet-Bridge)").doClick();

            JTable orderTable = findAll(ordersTab, JTable.class).get(0);
            assertEquals(4, orderTable.getRowCount());

            // Find the hauptpruefung bridge order row & exercise Push to Bridge, Pull, CSV import, Batch confirm green, Gate, Finalize, v2, Reinspection, Follow-up
            int bridgeRow = -1;
            String bridgeOrderId = null;
            for (int r = 0; r < orderTable.getRowCount(); r++) {
                if ("hauptpruefung".equals(orderTable.getValueAt(r, 2))
                        && "tablet_bridge".equals(orderTable.getValueAt(r, 4))) {
                    bridgeRow = r;
                    bridgeOrderId = String.valueOf(orderTable.getValueAt(r, 0));
                    break;
                }
            }
            assertNotNull(bridgeOrderId);
            orderTable.setRowSelectionInterval(bridgeRow, bridgeRow);

            // Publish order to bridge ("Auf Bridge bereitstellen")
            prompts.inputAnswers.add("tablet-ui-1");
            buttonByPrefix(ordersTab, "Auf Bridge bereitstellen").doClick();
            assertEquals(OrderStatus.BEREITGESTELLT, repo.findOrder(bridgeOrderId).orElseThrow().status);
            for (int r = 0; r < orderTable.getRowCount(); r++) {
                if (bridgeOrderId.equals(orderTable.getValueAt(r, 0))) {
                    orderTable.setRowSelectionInterval(r, r);
                    break;
                }
            }

            // Pull from bridge
            buttonByPrefix(ordersTab, "Von Bridge holen").doClick();
            assertEquals(OrderStatus.UEBERNOMMEN, repo.findOrder(bridgeOrderId).orElseThrow().status);
            for (int r = 0; r < orderTable.getRowCount(); r++) {
                if (bridgeOrderId.equals(orderTable.getValueAt(r, 0))) {
                    orderTable.setRowSelectionInterval(r, r);
                    break;
                }
            }

            // Add a circuit node so CSV import & batchConfirmGreen work
            PlantNodeRecord circuit = new PlantNodeRecord();
            circuit.orderId = bridgeOrderId;
            circuit.ebene = "stromkreis";
            circuit.bezeichnung = "F1";
            circuit.nummer = "F1";
            repo.saveNode(circuit);

            // Invalid CSV -> message
            Path badCsv = tempDir.resolve("bad.csv");
            Files.writeString(badCsv, "foo;bar\n1;2\n", StandardCharsets.UTF_8);
            prompts.fileAnswers.add(badCsv.toFile());
            buttonByPrefix(ordersTab, "Messgeräte-CSV importieren").doClick();
            assertTrue(prompts.messages.stream().anyMatch(m -> m.contains("CSV-Format nicht erkannt")));

            // Valid GMC CSV -> applies Z_S
            Path gmcCsv = tempDir.resolve("gmc.csv");
            Files.writeString(gmcCsv, "PROFITEST;Stromkreis-Nr;Bezeichnung;RLO;RISO;ZL-PE;tA;IA\n1;F1;Licht;0,12 Ohm;>500 MOhm;0,45 Ohm;20 ms;22 mA\n",
                    StandardCharsets.UTF_8);
            prompts.fileAnswers.add(gmcCsv.toFile());
            buttonByPrefix(ordersTab, "Messgeräte-CSV importieren").doClick();

            // Batch confirm green circuits
            buttonByPrefix(ordersTab, "Alle grünen bestätigen").doClick();

            // Check gate (fails first because missing signature / overall result)
            buttonByPrefix(ordersTab, "Gate prüfen").doClick();
            assertTrue(prompts.messages.stream().anyMatch(m -> m.contains("Finalisierung gesperrt")));

            // Prepare order for finalization
            InspectionOrder ready = repo.findOrder(bridgeOrderId).orElseThrow();
            ready.empfohleneFristMonate = 48;
            ready.fristBegruendung = "Standard";
            ready.gesamtergebnis = "Ohne Mängel";
            ready.gesamtergebnisBestaetigt = true;
            repo.saveOrder(ready);
            SignatureRecord sig = new SignatureRecord();
            sig.orderId = bridgeOrderId;
            sig.rolle = "pruefer";
            sig.signerName = "Max Prüfer";
            sig.ort = "Berlin";
            repo.saveSignature(sig);

            // Gate passes now
            buttonByPrefix(ordersTab, "Gate prüfen").doClick();
            assertTrue(prompts.messages.stream().anyMatch(m -> m.contains("Vollständigkeits-Gate bestanden")));

            // Finalize
            buttonByPrefix(ordersTab, "Finalisieren").doClick();
            assertEquals(OrderStatus.BRIDGE_BEREINIGT, repo.findOrder(bridgeOrderId).orElseThrow().status);

            // Re-select finalized order and trigger Correction v2, Reinspection, and Follow-up
            for (int r = 0; r < orderTable.getRowCount(); r++) {
                if (bridgeOrderId.equals(orderTable.getValueAt(r, 0))) {
                    orderTable.setRowSelectionInterval(r, r);
                    break;
                }
            }
            prompts.inputAnswers.add("Tippfehler korrigiert");
            buttonByPrefix(ordersTab, "Korrektur v2").doClick();
            for (int r = 0; r < orderTable.getRowCount(); r++) {
                if (bridgeOrderId.equals(orderTable.getValueAt(r, 0))) {
                    orderTable.setRowSelectionInterval(r, r);
                    break;
                }
            }
            buttonByPrefix(ordersTab, "Nachprüfungsprotokoll").doClick();
            for (int r = 0; r < orderTable.getRowCount(); r++) {
                if (bridgeOrderId.equals(orderTable.getValueAt(r, 0))) {
                    orderTable.setRowSelectionInterval(r, r);
                    break;
                }
            }
            buttonByPrefix(ordersTab, "Folgeprüfung").doClick();

            // --- Tab 4: Bridge & Tablets (and createSetupPage) ---
            // Provision tablet + QR code
            prompts.inputAnswers.add("Tablet Baustelle 1");
            buttonByPrefix(bridgeTab, "Neues Tablet + QR-Code").doClick();
            JTable tabTable = findAll(bridgeTab, JTable.class).get(0);
            assertEquals(1, tabTable.getRowCount());
            tabTable.setRowSelectionInterval(0, 0);
            buttonByPrefix(bridgeTab, "Ausgewähltes Tablet sperren").doClick();
            assertEquals(List.of("dev-ui-1"), revokedTablets);

            // Test connection button
            buttonByPrefix(bridgeTab, "Verbindung testen").doClick();

            // Save credentials (RAM-only first, then AES-256-GCM encrypted)
            prompts.confirmHook = msg -> {
                List<JPasswordField> pws = findAll((Component) msg, JPasswordField.class);
                pws.get(0).setText("admin-pw");
                pws.get(1).setText("tab-pw");
                pws.get(2).setText(""); // RAM-only
            };
            prompts.confirmAnswers.add(JOptionPane.OK_OPTION);
            buttonByPrefix(bridgeTab, "Passwörter verschlüsselt").doClick();
            assertEquals("admin-pw", credStore.getUnlockedSecrets().adminPassword);

            prompts.confirmHook = msg -> {
                List<JPasswordField> pws = findAll((Component) msg, JPasswordField.class);
                pws.get(0).setText("admin-pw-2");
                pws.get(1).setText("tab-pw-2");
                pws.get(2).setText("MasterPass#2026!");
            };
            prompts.confirmAnswers.add(JOptionPane.OK_OPTION);
            buttonByPrefix(bridgeTab, "Passwörter verschlüsselt").doClick();
            assertTrue(credStore.hasEncryptedFile());
            prompts.confirmHook = null;

            // Save bridge non-secret config + reload settings
            List<JTextField> fields = findAll(bridgeTab, JTextField.class);
            fields.get(0).setText("db.example.internal");
            fields.get(1).setText("5433");
            buttonByPrefix(bridgeTab, "Konfiguration speichern").doClick();
            BridgeConfig reloaded = PruefungWorkbenchUi.loadBridgeNonSecretSettings(ctx.settings);
            assertEquals("db.example.internal", reloaded.host);
            assertEquals(5433, reloaded.port);
            assertEquals(BridgeType.POSTGRES, reloaded.bridgeType);
            assertFalse(ctx.settings.map.toString().contains("admin-pw"));

            // Setup page returns valid component
            assertNotNull(ui.createSetupPage());
        }
    }
}
