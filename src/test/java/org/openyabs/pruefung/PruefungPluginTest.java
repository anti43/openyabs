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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.swing.JComponent;
import mpv5.db.common.DatabaseObjectModifier;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.handler.Activity;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.LockedDocumentProvider;
import mpv5.plugin.api.PluginSettings;
import mpv5.plugin.api.PrivacyContributor;
import mpv5.plugin.api.SearchResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.archive.ArchiveRequest;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;

/**
 * Tests {@link PruefungPlugin} metadata, lifecycle wiring, search provider,
 * locked document provider, privacy contributor, and offline-tolerant bridge
 * startup check.
 */
class PruefungPluginTest {

    @TempDir
    Path tempDir;

    static final class StubSettings implements PluginSettings {
        final Map<String, String> values = new LinkedHashMap<String, String>();

        @Override
        public String get(String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }

        @Override
        public void set(String key, String value) {
            if (value == null) {
                values.remove(key);
            } else {
                values.put(key, value);
            }
        }
    }

    static final class StubExtensionContext implements ExtensionContext {
        final File dataDir;
        final StubSettings settings = new StubSettings();
        final Map<String, Runnable> commands = new LinkedHashMap<String, Runnable>();
        final Map<String, Supplier<JComponent>> settingsPages = new LinkedHashMap<String, Supplier<JComponent>>();
        final List<Function<String, List<SearchResult>>> searchProviders = new ArrayList<Function<String, List<SearchResult>>>();
        final List<PrivacyContributor> privacyContributors = new ArrayList<PrivacyContributor>();
        final List<LockedDocumentProvider> lockedProviders = new ArrayList<LockedDocumentProvider>();
        final List<String> notifications = new ArrayList<String>();
        final List<String> openedTabs = new ArrayList<String>();

        StubExtensionContext(File dataDir) {
            this.dataDir = dataDir;
        }

        @Override
        public void addCommand(String title, String description, Runnable action) {
            commands.put(title, action);
        }

        @Override
        public void addSettingsPage(String title, String description, Supplier<JComponent> page) {
            settingsPages.put(title, page);
        }

        @Override
        public void addSearchProvider(Function<String, List<SearchResult>> provider) {
            searchProviders.add(provider);
        }

        @Override
        public void onActivity(Consumer<Activity.Entry> listener) {
        }

        @Override
        public void addRecordModifier(DatabaseObjectModifier modifier) {
        }

        @Override
        public void addPrivacyContributor(PrivacyContributor contributor) {
            privacyContributors.add(contributor);
        }

        @Override
        public void addLockedDocumentProvider(LockedDocumentProvider provider) {
            lockedProviders.add(provider);
        }

        @Override
        public void openTab(String title, JComponent content) {
            openedTabs.add(title);
            assertNotNull(content);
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
            T val = work.get();
            if (then != null) {
                then.accept(val);
            }
        }
    }

    @Test
    void pluginMetadataAndFullStartupWiring() throws Exception {
        PruefungPlugin plugin = new PruefungPlugin();
        assertEquals(PruefungPlugin.ID, plugin.id());
        assertTrue(plugin.name().contains("Prüf-System"));
        assertTrue(plugin.description().contains("PDF/A-3b"));
        assertNotNull(plugin.version());
        assertEquals("openYabs", plugin.author());
        assertEquals("2.0.10", plugin.minYabsVersion());

        String db = "plugintest_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            StubExtensionContext ctx = new StubExtensionContext(tempDir.toFile());
            // Enable bridge without unlocked credentials to exercise offline-tolerant startup notification
            ctx.settings.set("bridge.enabled", "true");
            ctx.settings.set("bridge.host", "bridge.offline.invalid");

            plugin.start(ctx, () -> conn);

            assertEquals(1, ctx.privacyContributors.size());
            assertEquals(1, ctx.lockedProviders.size());
            assertEquals(1, ctx.searchProviders.size());
            assertFalse(ctx.commands.isEmpty());
            assertFalse(ctx.settingsPages.isEmpty());
            assertTrue(ctx.notifications.stream().anyMatch(m -> m.contains("Offline-Modus")));

            // Populate an object, finalized order with linked item + archived PDF
            PruefungRepository repo = new PruefungRepository(() -> conn);
            LocalArchiveService archive = new LocalArchiveService(PruefungPlugin.ID, new File(tempDir.toFile(), "archive"), () -> conn);

            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 7;
            obj.bezeichnung = "Werkhalle Alpha";
            obj.standortOrt = "Hamburg";
            repo.saveObject(obj);

            var entry = archive.store(ArchiveRequest.builder("report.pdf",
                    "application/pdf", "%PDF-1.4\n".getBytes(StandardCharsets.UTF_8))
                    .entity("order_pdf", "ord-item-1")
                    .yabsContactId(7).yabsItemId(42).retentionUntil(LocalDate.now().plusYears(10)).build());

            InspectionOrder ord = new InspectionOrder();
            ord.orderId = "ord-item-1";
            ord.objektId = obj.objektId;
            ord.yabsContactId = 7;
            ord.yabsItemId = 42;
            ord.protokollTyp = ProtocolType.BESTANDSAUFNAHME;
            ord.erfassungsmodus = CaptureMode.LOKAL_DIREKT;
            ord.status = OrderStatus.FINAL;
            ord.protokollnummer = "BA-2026-00001";
            ord.pdfArchiveId = entry.archiveId();
            repo.saveOrder(ord);

            // Exercise LockedDocumentProvider (non-Item, Item id<=0, Item without order, Item with finalized order)
            LockedDocumentProvider ldp = ctx.lockedProviders.get(0);
            assertNull(ldp.lockedDocument(new Contact()));
            Item zeroItem = new Item() {
                @Override
                public Integer __getIDS() {
                    return 0;
                }
            };
            assertNull(ldp.lockedDocument(zeroItem));
            Item missingItem = new Item() {
                @Override
                public Integer __getIDS() {
                    return 999;
                }
            };
            assertNull(ldp.lockedDocument(missingItem));
            Item linkedItem = new Item() {
                @Override
                public Integer __getIDS() {
                    return 42;
                }
            };
            File lockedFile = ldp.lockedDocument(linkedItem);
            assertNotNull(lockedFile);
            assertTrue(lockedFile.isFile());

            // Exercise SearchProvider (short query, matching order, matching object, clicking result action)
            var search = ctx.searchProviders.get(0);
            assertTrue(search.apply(null).isEmpty());
            assertTrue(search.apply("a").isEmpty());
            List<SearchResult> orderHits = search.apply("ba-2026");
            assertEquals(1, orderHits.size());
            orderHits.get(0).open.run();
            List<SearchResult> objHits = search.apply("werkhalle");
            assertEquals(1, objHits.size());
            objHits.get(0).open.run();

            // Exercise registered commands & setup page
            for (Runnable cmd : ctx.commands.values()) {
                cmd.run();
            }
            for (Supplier<JComponent> page : ctx.settingsPages.values()) {
                assertNotNull(page.get());
            }
            assertFalse(ctx.openedTabs.isEmpty());
        }
    }
}
