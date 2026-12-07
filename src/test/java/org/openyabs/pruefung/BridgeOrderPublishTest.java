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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.bridge.BridgeOrderSnapshot;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.VisualSurvey;
import org.openyabs.pruefung.pdfa.FopPdfAService;
import org.openyabs.pruefung.service.InspectionWorkflowService;

/**
 * Publishing an order on the bridge: the snapshot carries the protocol type to the tablet and
 * matches the contract example in plugins/pruefung/specs/bridge_order_snapshot_example.json,
 * which the tablet app parses in its own test.
 */
class BridgeOrderPublishTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void publishesOrderWithProtocolTypeInTheSnapshotContract() throws Exception {
        String db = "bp_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            new JdbcMigrationService(PruefungPlugin.ID, () -> c).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> c);
            LocalArchiveService archive = new LocalArchiveService(PruefungPlugin.ID, tempDir.resolve("archive").toFile(), () -> c);

            AtomicReference<String[]> pushed = new AtomicReference<String[]>();
            BridgeConfig cfg = new BridgeConfig();
            cfg.enabled = true;
            BridgeAdminClient bridge = new BridgeAdminClient(cfg, null) {
                @Override
                public void pushOrder(String orderId, String assignedDeviceId, String snapshotJson) {
                    pushed.set(new String[]{orderId, assignedDeviceId, snapshotJson});
                }
            };
            InspectionWorkflowService wf = new InspectionWorkflowService(repo, archive, new FopPdfAService(),
                    VariableCatalog.loadBundled(), bridge);

            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 12;
            obj.bezeichnung = "Einfamilienhaus (Kaufobjekt)";
            obj.standortStrasse = "Lindenweg 3";
            obj.standortPlz = "12345";
            obj.standortOrt = "Musterstadt";
            obj.ansprechpartnerName = "Frau Muster";
            obj.ansprechpartnerTelefon = "0123 456789";
            obj.gebaeudetyp = "Wohngebäude";
            obj.netzsystem = "TN-C-S";
            obj.nennspannungGegenErde = 230.0;
            obj.netzfrequenz = 50.0;
            obj.errichtungsjahr = 1978;
            obj.errichtungsjahrGeschaetzt = true;
            repo.saveObject(obj);

            InspectionOrder order = wf.createReportWithoutMeasurements(ProtocolType.KAUFBERATUNG, obj.objektId, null,
                    CaptureMode.TABLET_BRIDGE, "Erika Elektro");
            assertEquals(OrderStatus.LOKAL_VORBEREITET, order.status);

            InspectionOrder published = wf.publishOrderToBridge(order.orderId, " tablet-7 ", "Erika Elektro");
            assertEquals(OrderStatus.BEREITGESTELLT, published.status);
            assertEquals(OrderStatus.BEREITGESTELLT, repo.findOrder(order.orderId).orElseThrow().status);
            assertEquals(order.orderId, pushed.get()[0]);
            assertEquals("tablet-7", pushed.get()[1]);

            JsonNode snap = MAPPER.readTree(pushed.get()[2]);
            assertEquals(BridgeOrderSnapshot.VERSION, snap.path("snapshotVersion").asInt());
            assertEquals("kaufberatung", snap.path("protokollTyp").asText());
            assertEquals(VisualSurvey.TITEL_KAUFBERATUNG, snap.path("titel").asText());
            assertEquals(VisualSurvey.HINWEIS, snap.path("hinweis").asText());
            assertEquals("Lindenweg 3, 12345 Musterstadt", snap.path("objekt").path("standortAdresse").asText());
            assertEquals(1, snap.path("knoten").size());
            assertEquals("objekt", snap.path("knoten").get(0).path("ebene").asText());

            // same structure as the contract example the app is tested against
            JsonNode example = MAPPER.readTree(Files.readString(
                    Path.of("plugins", "pruefung", "specs", "bridge_order_snapshot_example.json")));
            assertEquals(keys(example), keys(snap));
            assertEquals(keys(example.get("objekt")), keys(snap.get("objekt")));
            assertEquals(keys(example.get("knoten").get(0)), keys(snap.get("knoten").get(0)));
            assertEquals(VisualSurvey.HINWEIS, example.path("hinweis").asText(), "Beispiel-Hinweis veraltet");

            // publishing again while still bereitgestellt replaces the snapshot (any tablet)
            wf.publishOrderToBridge(order.orderId, "", "Erika Elektro");
            assertNull(pushed.get()[1]);

            // a locally captured order is not for the bridge
            InspectionOrder local = wf.createReportWithoutMeasurements(ProtocolType.BESTANDSAUFNAHME, obj.objektId, null,
                    CaptureMode.LOKAL_DIREKT, "Erika Elektro");
            assertThrows(IllegalStateException.class, () -> wf.publishOrderToBridge(local.orderId, null, "Erika Elektro"));
        }
    }

    private static Set<String> keys(JsonNode n) {
        Set<String> out = new TreeSet<String>();
        n.fieldNames().forEachRemaining(out::add);
        return out;
    }
}
