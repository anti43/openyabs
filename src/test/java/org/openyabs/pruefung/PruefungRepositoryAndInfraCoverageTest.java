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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.SqlDialect;
import mpv5.db.objects.Contact;
import mpv5.plugin.api.LockedDocumentProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.archive.ArchiveEntry;
import org.openyabs.pruefung.archive.ArchiveRequest;
import org.openyabs.pruefung.archive.ArchiveVerificationIssue;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.db.migration.DatabaseDialect;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.db.migration.PluginMigration;
import org.openyabs.pruefung.db.migration.SchemaVersionException;
import org.openyabs.pruefung.importer.MeasurementImporter;
import org.openyabs.pruefung.importer.VendorCsvImporters;
import org.openyabs.pruefung.model.DomainModels.AttachmentRecord;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.ChecklistAnswerRecord;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.MeasuringInstrument;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PaPointRecord;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.DomainModels.RulePackageRecord;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.model.DomainModels.TabletRecord;
import org.openyabs.pruefung.service.PruefungPrivacyContributor;

/**
 * Comprehensive coverage tests for {@link PruefungRepository},
 * {@link PruefungPrivacyContributor}, {@link LocalArchiveService},
 * {@link DatabaseDialect}, {@link PluginMigration}, {@link JdbcMigrationService},
 * and {@link VendorCsvImporters}.
 */
class PruefungRepositoryAndInfraCoverageTest {

    @TempDir
    Path tempDir;

    private static Connection openH2() throws SQLException {
        String db = "infra_" + UUID.randomUUID().toString().replace("-", "");
        return DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Test
    void repositoryFullCrudImmutabilityAuditChainAndContactDeletion() throws Exception {
        try (Connection conn = openH2()) {
            new JdbcMigrationService("org.openyabs.pruefung", () -> conn).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> conn);

            // Rule packages: draft unverified -> blocked release, verified -> release, second release archives first
            RulePackageRecord rp1 = new RulePackageRecord();
            rp1.paketUuid = "uuid-rp-1";
            rp1.paketId = "pkg-1";
            rp1.rulesVersion = "1.0";
            rp1.katalogVersion = "1.0";
            rp1.titel = "Entwurf 1";
            rp1.sha256 = "a".repeat(64);
            rp1.canonicalJson = "{}";
            rp1.status = "entwurf";
            rp1.unverifiedCount = 2;
            repo.insertRulePackage(rp1);
            assertThrows(IllegalStateException.class, () -> repo.releaseRulePackage(rp1.paketUuid, "Prüfer", Instant.now()));
            assertThrows(IllegalArgumentException.class, () -> repo.releaseRulePackage("non-existent", "Prüfer", Instant.now()));

            RulePackageRecord rp2 = new RulePackageRecord();
            rp2.paketUuid = "uuid-rp-2";
            rp2.paketId = "pkg-1";
            rp2.rulesVersion = "1.1";
            rp2.katalogVersion = "1.0";
            rp2.vorgaengerPaketId = rp1.paketUuid;
            rp2.titel = "Verifiziert 1";
            rp2.sha256 = "b".repeat(64);
            rp2.canonicalJson = "{}";
            rp2.status = "entwurf";
            rp2.unverifiedCount = 0;
            repo.insertRulePackage(rp2);
            repo.releaseRulePackage(rp2.paketUuid, "Prüfer", Instant.now());
            assertEquals(rp2.paketUuid, repo.findActiveReleasedRulePackage().orElseThrow().paketUuid);
            assertThrows(IllegalStateException.class, () -> repo.releaseRulePackage(rp2.paketUuid, "Prüfer", Instant.now()));

            RulePackageRecord rp3 = new RulePackageRecord();
            rp3.paketUuid = "uuid-rp-3";
            rp3.paketId = "pkg-1";
            rp3.rulesVersion = "1.2";
            rp3.katalogVersion = "1.0";
            rp3.titel = "Verifiziert 2";
            rp3.sha256 = "c".repeat(64);
            rp3.canonicalJson = "{}";
            rp3.status = "entwurf";
            rp3.unverifiedCount = 0;
            repo.insertRulePackage(rp3);
            repo.releaseRulePackage(rp3.paketUuid, "Prüfer", Instant.now());
            assertEquals("archiviert", repo.findRulePackage(rp2.paketUuid).orElseThrow().status);
            assertEquals(3, repo.listRulePackages().size());

            // Object insert + update with all fields
            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 55;
            obj.bezeichnung = "Objekt A";
            obj.standortStrasse = "Hauptstr. 1";
            obj.standortPlz = "10115";
            obj.standortOrt = "Berlin";
            obj.ansprechpartnerName = "Erika Muster";
            obj.ansprechpartnerTelefon = "030-1234";
            obj.gebaeudetyp = "Gewerbe";
            obj.netzsystem = "TN-S";
            obj.nennspannungGegenErde = 230.0;
            obj.nennspannungAussenleiter = 400.0;
            obj.netzfrequenz = 50.0;
            obj.errichtungsjahr = 2010;
            obj.errichtungsjahrGeschaetzt = true;
            obj.errichtungsnorm = "SYNTH";
            obj.hauptabsicherungArt = "NH00";
            obj.hauptabsicherungNennstrom = 63.0;
            obj.notizen = "Notiz 1";
            repo.saveObject(obj);
            obj.bezeichnung = "Objekt A (aktualisiert)";
            obj.errichtungsjahr = null;
            obj.nennspannungGegenErde = null;
            obj.nennspannungAussenleiter = null;
            obj.netzfrequenz = null;
            obj.hauptabsicherungNennstrom = null;
            repo.saveObject(obj);
            assertEquals("Objekt A (aktualisiert)", repo.findObject(obj.objektId).orElseThrow().bezeichnung);
            assertEquals(1, repo.listObjects().size());

            // Instrument insert + update + active filter + expiration helper
            MeasuringInstrument inst = new MeasuringInstrument();
            inst.label = "PROFITEST";
            inst.manufacturer = "GMC";
            inst.model = "MXTRA";
            inst.serialNumber = "SN-1";
            inst.calibrationValidUntil = LocalDate.of(2025, 1, 1);
            inst.uncertaintyPercent = 2.5;
            inst.isDefault = true;
            inst.active = true;
            repo.saveInstrument(inst);
            assertTrue(inst.isCalibrationExpired(LocalDate.of(2026, 1, 1)));
            assertFalse(inst.isCalibrationExpired(LocalDate.of(2024, 1, 1)));
            inst.calibrationValidUntil = null;
            inst.uncertaintyPercent = null;
            inst.active = false;
            repo.saveInstrument(inst);
            assertFalse(inst.isCalibrationExpired(null));
            assertTrue(repo.listInstruments(true).isEmpty());
            assertEquals(1, repo.listInstruments(false).size());
            assertTrue(repo.findInstrument(inst.instrumentId).isPresent());

            // Tablet insert + update
            TabletRecord tab = new TabletRecord();
            tab.deviceId = "dev-repo-1";
            tab.label = "Tab 1";
            tab.authMode = "mode2";
            tab.dbLogin = "tab_user";
            tab.status = "setup_offen";
            tab.setupExpiresAt = Instant.now().plusSeconds(600);
            repo.saveTablet(tab);
            tab.status = "aktiv";
            tab.activatedAt = Instant.now();
            tab.lastSeenAt = Instant.now();
            tab.revokedAt = Instant.now();
            repo.saveTablet(tab);
            assertEquals(1, repo.listTablets().size());

            // Order insert + update + child entities (insert & update)
            InspectionOrder ord = new InspectionOrder();
            ord.objektId = obj.objektId;
            ord.yabsContactId = 55;
            ord.yabsItemId = 777;
            ord.protokollTyp = ProtocolType.HAUPTPRUEFUNG;
            ord.paketUuid = rp3.paketUuid;
            ord.rechtsrahmenId = "rr-1";
            ord.status = OrderStatus.IN_BEARBEITUNG;
            ord.erfassungsmodus = CaptureMode.TABLET_BRIDGE;
            ord.pruefbeginn = LocalDate.of(2026, 5, 1);
            ord.pruefende = LocalDate.of(2026, 5, 2);
            ord.empfohleneFristMonate = 48;
            ord.fristBegruendung = "Standard";
            ord.gesamtergebnis = "Ohne Mängel";
            ord.gesamtergebnisBestaetigt = true;
            repo.saveOrder(ord);
            ord.versionGrund = "Entwurf";
            repo.saveOrder(ord);

            PlantNodeRecord node = new PlantNodeRecord();
            node.orderId = ord.orderId;
            node.ebene = "stromkreis";
            node.bezeichnung = "SK 1";
            node.nummer = "F1";
            node.istRcbo = true;
            node.datenJson = "{}";
            repo.saveNode(node);
            node.bezeichnung = "SK 1 aktualisiert";
            node.ausgeschlossen = true;
            node.ausschlussGrund = "Nicht zugänglich";
            repo.saveNode(node);

            PaPointRecord pa = new PaPointRecord();
            pa.orderId = ord.orderId;
            pa.nodeId = node.nodeId;
            pa.art = "HPA";
            pa.bezeichnung = "Wasserleitung";
            pa.messwertOhm = 0.08;
            pa.qualifikator = "=";
            pa.instrumentId = inst.instrumentId;
            pa.status = "io";
            repo.savePaPoint(pa);
            pa.messwertOhm = null;
            pa.notiz = "geprüft";
            repo.savePaPoint(pa);

            ChecklistAnswerRecord ca = new ChecklistAnswerRecord();
            ca.orderId = ord.orderId;
            ca.nodeId = node.nodeId;
            ca.checklisteId = "cl-1";
            ca.punktId = "p-1";
            ca.status = "io";
            repo.saveChecklistAnswer(ca);
            ca.status = "np";
            ca.begruendung = "Verdeckt";
            repo.saveChecklistAnswer(ca);

            DefectRecord def = new DefectRecord();
            def.orderId = ord.orderId;
            def.nodeId = node.nodeId;
            def.titel = "Abdeckung lose";
            def.beschreibung = "Schraube fehlt";
            def.klasseVorschlagTablet = "K1";
            def.klasseFinal = "K1";
            def.erzeugtGefahrenhinweis = true;
            repo.saveDefect(def);
            def.altmangelStatus = "behoben";
            repo.saveDefect(def);

            AttachmentRecord att = new AttachmentRecord();
            att.orderId = ord.orderId;
            att.nodeId = node.nodeId;
            att.defectId = def.defectId;
            att.kind = "photo";
            att.mimeType = "image/jpeg";
            att.sha256 = "d".repeat(64);
            att.archiveId = "arch-1";
            repo.saveAttachment(att);

            SignatureRecord sig = new SignatureRecord();
            sig.orderId = ord.orderId;
            sig.rolle = "pruefer";
            sig.signerName = "Max Prüfer";
            sig.ort = "Berlin";
            sig.signedAt = Instant.now();
            repo.saveSignature(sig);
            sig.ort = "Potsdam";
            repo.saveSignature(sig);

            OrderAggregate agg = repo.loadAggregate(ord.orderId);
            assertEquals(1, agg.nodes.size());
            assertEquals(1, agg.paPoints.size());
            assertEquals(1, agg.checklistAnswers.size());
            assertEquals(1, agg.defects.size());
            assertEquals(1, agg.attachments.size());
            assertEquals(1, agg.signatures.size());
            assertThrows(IllegalArgumentException.class, () -> repo.loadAggregate("missing-order"));

            // Protocol numbers across prefixes and years
            assertEquals("PR-2026-00001", repo.allocateProtocolNumber("PR", 2026));
            assertEquals("PR-2026-00002", repo.allocateProtocolNumber("PR", 2026));
            assertEquals("BA-2027-00001", repo.allocateProtocolNumber("BA", 2027));

            // Immutability guards: FINAL -> only FINAL -> BRIDGE_BEREINIGT allowed; node update blocked
            ord.status = OrderStatus.FINAL;
            ord.protokollnummer = "PR-2026-00001";
            ord.finalizedAt = Instant.now();
            ord.finalizedBy = "Max Prüfer";
            repo.saveOrder(ord);
            assertTrue(repo.findFinalizedOrderByItemId(777).isPresent());
            assertThrows(IllegalStateException.class, () -> repo.saveNode(node));
            ord.gesamtergebnis = "Manipuliert";
            assertThrows(IllegalStateException.class, () -> repo.saveOrder(ord));

            ord.status = OrderStatus.BRIDGE_BEREINIGT;
            ord.bridgePurgedAt = Instant.now();
            repo.saveOrder(ord);
            assertThrows(IllegalStateException.class, () -> repo.saveOrder(ord));

            // Audit chain: valid, tampered row_hash, tampered prev_hash
            repo.appendAudit(ord.orderId, "plugin", "Max", Instant.now(), "auftrag", ord.orderId, "CREATE", null, null, "ok", "init");
            repo.appendAudit(ord.orderId, "plugin", "Max", Instant.now(), "auftrag", ord.orderId, "FINALIZE", "status", "in_bearbeitung", "final", "done");
            assertEquals(2, repo.listAuditForOrder(ord.orderId).size());
            assertTrue(repo.verifyAuditChain());

            try (Statement st = conn.createStatement()) {
                st.execute("UPDATE pruef_audit_log SET new_value = 'TAMPERED' WHERE chain_seq = 2");
            }
            assertFalse(repo.verifyAuditChain());
            try (Statement st = conn.createStatement()) {
                st.execute("UPDATE pruef_audit_log SET prev_hash = '" + "f".repeat(64) + "' WHERE chain_seq = 2");
            }
            assertFalse(repo.verifyAuditChain());

            // Delete contact data cleans up orders & objects
            repo.deleteContactData(55);
            assertTrue(repo.listOrdersByContact(55).isEmpty());
            assertTrue(repo.listObjects().isEmpty());

            // Enum fromDb fallbacks
            assertEquals(OrderStatus.LOKAL_VORBEREITET, OrderStatus.fromDb("unknown"));
            assertEquals(CaptureMode.LOKAL_DIREKT, CaptureMode.fromDb("lokal_direkt"));
            assertEquals(ProtocolType.HAUPTPRUEFUNG, ProtocolType.fromDb("unknown"));
            assertTrue(ProtocolType.BESTANDSAUFNAHME.ohneMessungen());
            assertTrue(ProtocolType.KAUFBERATUNG.ohneMessungen());
            assertFalse(ProtocolType.HAUPTPRUEFUNG.ohneMessungen());
        }
    }

    @Test
    void privacyContributorCoversAllFailClosedAndExportAndDeleteBranches() throws Exception {
        try (Connection conn = openH2()) {
            new JdbcMigrationService("org.openyabs.pruefung", () -> conn).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> conn);
            LocalArchiveService archive = new LocalArchiveService("org.openyabs.pruefung", tempDir.resolve("priv-arch").toFile(), () -> conn);

            PruefungPrivacyContributor nullBridgePriv = new PruefungPrivacyContributor(repo, archive, () -> null);

            // Null & invalid contact
            assertNull(nullBridgePriv.retentionUntil(null));
            assertNull(nullBridgePriv.deletionBlockedReason(null));
            assertTrue(nullBridgePriv.exportData(null).isEmpty());
            nullBridgePriv.onDeleteFinally(null);

            Contact zero = new Contact();
            zero.setIDS(0);
            assertNull(nullBridgePriv.retentionUntil(zero));
            assertNull(nullBridgePriv.deletionBlockedReason(zero));
            assertTrue(nullBridgePriv.exportData(zero).isEmpty());
            nullBridgePriv.onDeleteFinally(zero);

            // Contact with no orders
            Contact c1 = new Contact();
            c1.setIDS(10);
            assertNull(nullBridgePriv.retentionUntil(c1));
            assertTrue(nullBridgePriv.exportData(c1).isEmpty());

            // Bridge order in UEBERNOMMEN + null bridge -> Fail-Closed
            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 10;
            obj.bezeichnung = "Haus 1";
            repo.saveObject(obj);
            InspectionOrder ord = new InspectionOrder();
            ord.objektId = obj.objektId;
            ord.yabsContactId = 10;
            ord.erfassungsmodus = CaptureMode.TABLET_BRIDGE;
            ord.status = OrderStatus.UEBERNOMMEN;
            ord.pruefbeginn = LocalDate.of(2026, 1, 1);
            ord.pruefende = LocalDate.of(2026, 1, 2);
            repo.saveOrder(ord);

            assertNotNull(nullBridgePriv.deletionBlockedReason(c1));
            assertTrue(nullBridgePriv.deletionBlockedReason(c1).contains("keine Bridge konfiguriert"));
            assertNotNull(nullBridgePriv.retentionUntil(c1));
            Map<String, String> exported = nullBridgePriv.exportData(c1);
            assertTrue(exported.containsKey("pruef_system_auftraege.json"));
            assertTrue(exported.get("pruef_system_auftraege.json").contains(ord.orderId));

            // Bridge reports no remote orders -> deletion allowed + purges expired archive + deletes contact data
            archive.store(ArchiveRequest.builder("old.pdf", "application/pdf",
                    "old".getBytes(StandardCharsets.UTF_8))
                    .entity("pdf", ord.orderId)
                    .yabsContactId(10).retentionUntil(LocalDate.now().minusDays(1)).build());
            BridgeAdminClient cleanBridge = new BridgeAdminClient(new BridgeConfig(), null) {
                @Override
                public boolean hasUnpurgedOrders(Collection<String> orderIds) {
                    return false;
                }
            };
            PruefungPrivacyContributor cleanPriv = new PruefungPrivacyContributor(repo, archive, () -> cleanBridge);
            assertNull(cleanPriv.deletionBlockedReason(c1));
            cleanPriv.onDeleteFinally(c1);
            assertTrue(repo.listOrdersByContact(10).isEmpty());
            assertTrue(archive.findByContact(10).isEmpty());

            // RuntimeException inside retentionUntil -> Fail-Closed (returns tomorrow, never throws)
            PruefungPrivacyContributor failingPriv = new PruefungPrivacyContributor(repo, archive, () -> {
                throw new RuntimeException("boom");
            });
            InspectionObject obj2 = new InspectionObject();
            obj2.yabsContactId = 11;
            obj2.bezeichnung = "Haus 2";
            repo.saveObject(obj2);
            InspectionOrder ord2 = new InspectionOrder();
            ord2.objektId = obj2.objektId;
            ord2.yabsContactId = 11;
            ord2.erfassungsmodus = CaptureMode.TABLET_BRIDGE;
            ord2.status = OrderStatus.UEBERNOMMEN;
            repo.saveOrder(ord2);
            Contact c2 = new Contact();
            c2.setIDS(11);
            assertNotNull(failingPriv.retentionUntil(c2));
        }
    }

    @Test
    void localArchiveServiceCoversAllVerificationPurgeAndLockedDocumentBranches() throws Exception {
        try (Connection conn = openH2()) {
            assertThrows(IllegalArgumentException.class,
                    () -> new LocalArchiveService("  ", tempDir.toFile(), () -> conn));
            LocalArchiveService archive = new LocalArchiveService("org.openyabs.pruefung",
                    tempDir.resolve("arch-cov").toFile(), () -> conn);

            byte[] data = "PDF-BYTES-12345".getBytes(StandardCharsets.UTF_8);
            String sha = LocalArchiveService.sha256Hex(data);

            // Wrong expected SHA throws
            assertThrows(IllegalArgumentException.class, () -> archive.store(
                    ArchiveRequest.builder("test.pdf", "application/pdf", data)
                            .entity("pdf", "e1").expectedSha256("0".repeat(64)).build()));

            // Long filename sanitization + custom archiveId + all getters
            String longName = "a".repeat(150) + " äöü.pdf";
            ArchiveEntry e1 = archive.store(ArchiveRequest.builder(longName, "application/pdf", data)
                    .entity("pdf", "e1").archiveId("fixed-id-1").expectedSha256(sha)
                    .yabsContactId(42).yabsItemId(7).retentionUntil(LocalDate.now().plusYears(5)).build());
            assertEquals("fixed-id-1", e1.archiveId());
            assertEquals("org.openyabs.pruefung", e1.pluginId());
            assertEquals("pdf", e1.entityType());
            assertEquals("e1", e1.entityId());
            assertEquals(42, e1.yabsContactId());
            assertEquals(7, e1.yabsItemId());
            assertEquals(longName, e1.originalName());
            assertEquals("application/pdf", e1.mimeType());
            assertEquals(data.length, e1.sizeBytes());
            assertEquals(sha, e1.sha256());
            assertNotNull(e1.relativePath());
            assertNotNull(e1.createdAt());

            // Duplicate archiveId throws
            assertThrows(IllegalStateException.class, () -> archive.store(
                    ArchiveRequest.builder("dup.pdf", "application/pdf", data)
                            .entity("pdf", "e1").archiveId("fixed-id-1").build()));

            // Lookups
            assertTrue(archive.findById(null).isEmpty());
            assertTrue(archive.findById("  ").isEmpty());
            assertFalse(archive.verify("does-not-exist"));
            assertTrue(archive.verify("fixed-id-1"));
            assertEquals(1, archive.findByEntity("pdf", "e1").size());
            assertEquals(LocalDate.now().plusYears(5), archive.latestRetentionForContact(42));

            // Path traversal guard
            ArchiveEntry badEntry = new ArchiveEntry("x", "org.openyabs.pruefung", "pdf", "e1", null, null,
                    "x", "application/pdf", 1, sha, "../../etc/passwd", null, Instant.now());
            assertThrows(SecurityException.class, () -> archive.resolveFile(badEntry));

            // LockedDocumentProvider: null id, missing id, valid, checksum tampered
            LockedDocumentProvider ldp = archive.asLockedDocumentProvider(rec -> rec == null ? null : rec.__getCname());
            Contact recNull = new Contact();
            recNull.setCname("");
            assertNull(ldp.lockedDocument(recNull));
            assertNull(ldp.duplicateRefused(recNull));
            Contact recMiss = new Contact();
            recMiss.setCname("missing-arch-id");
            assertNull(ldp.lockedDocument(recMiss));
            assertNotNull(ldp.duplicateRefused(recMiss));
            Contact recOk = new Contact();
            recOk.setCname("fixed-id-1");
            assertNotNull(ldp.lockedDocument(recOk));
            assertNull(ldp.duplicateRefused(recOk));

            // Retention active -> purge refused
            assertThrows(IllegalStateException.class, () -> archive.purgeExpiredByContact(42, LocalDate.now()));

            // Tamper same size -> CHECKSUM_MISMATCH
            File f1 = archive.resolveFile(e1);
            f1.setWritable(true);
            Files.write(f1.toPath(), "XXX-BYTES-12345".getBytes(StandardCharsets.UTF_8));
            assertFalse(archive.verify("fixed-id-1"));
            assertNotNull(ldp.duplicateRefused(recOk));
            List<ArchiveVerificationIssue> issues1 = archive.verifyAll();
            assertEquals(1, issues1.size());
            assertEquals(ArchiveVerificationIssue.Kind.CHECKSUM_MISMATCH, issues1.get(0).kind());

            // Tamper different size -> SIZE_MISMATCH
            Files.write(f1.toPath(), "SHORT".getBytes(StandardCharsets.UTF_8));
            assertEquals(ArchiveVerificationIssue.Kind.SIZE_MISMATCH, archive.verifyAll().get(0).kind());

            // Delete file -> MISSING_FILE
            Files.delete(f1.toPath());
            assertEquals(ArchiveVerificationIssue.Kind.MISSING_FILE, archive.verifyAll().get(0).kind());

            // Purge after retention expired succeeds
            assertEquals(1, archive.purgeExpiredByContact(42, LocalDate.now().plusYears(10)));
            assertTrue(archive.findByContact(42).isEmpty());
        }
    }

    @Test
    void dialectMigrationAndPluginMigrationCoverAllDialectsAndErrorPaths() throws Exception {
        // DatabaseDialect mappings & templates
        assertEquals(DatabaseDialect.DERBY, DatabaseDialect.fromSqlDialect(null));
        assertEquals(DatabaseDialect.H2, DatabaseDialect.fromSqlDialect(SqlDialect.H2));
        assertEquals(DatabaseDialect.POSTGRES, DatabaseDialect.fromSqlDialect(SqlDialect.POSTGRES));
        assertEquals(DatabaseDialect.MYSQL, DatabaseDialect.fromSqlDialect(SqlDialect.MYSQL));
        assertEquals(DatabaseDialect.H2, DatabaseDialect.fromDriverType(null));
        assertEquals(DatabaseDialect.DERBY, DatabaseDialect.fromDriverType(ConnectionTypeHandler.DERBY));
        assertEquals(DatabaseDialect.H2, DatabaseDialect.fromDriverType(ConnectionTypeHandler.H2));

        String tpl = "CREATE TABLE t (a ${TEXT}, b ${BLOB}, c ${TIMESTAMP}, d ${BOOLEAN})${TABLE_SUFFIX}";
        assertTrue(DatabaseDialect.DERBY.renderTemplate(tpl).contains("CLOB"));
        assertTrue(DatabaseDialect.MYSQL.renderTemplate(tpl).contains("LONGTEXT"));
        assertTrue(DatabaseDialect.MYSQL.renderTemplate(tpl).contains("LONGBLOB"));
        assertTrue(DatabaseDialect.MYSQL.renderTemplate(tpl).contains("DATETIME(3)"));
        assertTrue(DatabaseDialect.MYSQL.renderTemplate(tpl).contains("TINYINT(1)"));
        assertTrue(DatabaseDialect.MYSQL.renderTemplate(tpl).contains("InnoDB"));
        assertTrue(DatabaseDialect.POSTGRES.renderTemplate(tpl).contains("BYTEA"));
        assertEquals("", DatabaseDialect.H2.renderTemplate(null));

        assertThrows(SQLException.class, () -> DatabaseDialect.detect(null));
        for (Map.Entry<String, DatabaseDialect> entry : Map.of(
                "H2", DatabaseDialect.H2,
                "Apache Derby", DatabaseDialect.DERBY,
                "MySQL", DatabaseDialect.MYSQL,
                "MariaDB", DatabaseDialect.MYSQL,
                "PostgreSQL", DatabaseDialect.POSTGRES).entrySet()) {
            assertEquals(entry.getValue(), DatabaseDialect.detect(mockProductConnection(entry.getKey())));
        }
        assertThrows(SQLException.class, () -> DatabaseDialect.detect(mockProductConnection("Oracle")));

        // PluginMigration validation + dialect override
        assertThrows(IllegalArgumentException.class, () -> PluginMigration.builder(0, "bad").sql("SELECT 1").build());
        assertThrows(IllegalArgumentException.class, () -> PluginMigration.builder(1, "  ").sql("SELECT 1").build());
        assertThrows(IllegalStateException.class, () -> PluginMigration.builder(1, "empty").build());
        PluginMigration custom = PluginMigration.builder(1, "custom")
                .sql("CREATE TABLE x (id INT, txt ${TEXT})")
                .forDialect(DatabaseDialect.MYSQL, "CREATE TABLE x (id INT, txt LONGTEXT)")
                .build();
        assertEquals("CREATE TABLE x (id INT, txt LONGTEXT)", custom.statements(DatabaseDialect.MYSQL).get(0));
        assertEquals("CREATE TABLE x (id INT, txt TEXT)", custom.statements(DatabaseDialect.H2).get(0));

        // JdbcMigrationService error & edge paths
        assertThrows(IllegalArgumentException.class, () -> new JdbcMigrationService("  ", () -> null));
        JdbcMigrationService nullConnSvc = new JdbcMigrationService("p", () -> null);
        assertThrows(SchemaVersionException.class, nullConnSvc::dialect);
        assertThrows(SchemaVersionException.class, nullConnSvc::currentVersion);

        try (Connection conn = openH2()) {
            JdbcMigrationService svc = new JdbcMigrationService("test.plugin", () -> conn);
            assertEquals(DatabaseDialect.H2, svc.dialect());
            assertEquals(0, svc.currentVersion());
            assertEquals(0, svc.migrate(null));

            PluginMigration m1 = PluginMigration.builder(1, "init").sql("CREATE TABLE t_mig (id INT)").build();
            PluginMigration m1Dup = PluginMigration.builder(1, "dup").sql("CREATE TABLE t_mig2 (id INT)").build();
            assertThrows(SchemaVersionException.class, () -> svc.migrate(Arrays.asList(m1, null)));
            assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of(m1, m1Dup)));

            assertEquals(1, svc.migrate(List.of(m1)));
            assertEquals(1, svc.currentVersion());
            // Checksum mismatch
            assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of(m1Dup)));
            // Downgrade (DB at v1, declared empty)
            assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of()));
            // Failing SQL rolls back
            PluginMigration m2Bad = PluginMigration.builder(2, "bad sql").sql("THIS IS NOT SQL").build();
            assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of(m1, m2Bad)));
            assertEquals(1, svc.currentVersion());
        }
    }

    @Test
    void vendorCsvImportersCoversEdgeCasesUnitsAndApplyToOrder() throws Exception {
        assertNull(VendorCsvImporters.detect(null));
        assertNull(VendorCsvImporters.detect("a;b;c\n1;2;3\n"));

        // Short / single-line CSV returns empty
        MeasurementImporter benning = new VendorCsvImporters.BenningCsvImporter();
        assertTrue(benning.parseCsv("Benning;Stromkreis;R_ISO;Z_S\n").isEmpty());

        // Quoted commas/semicolons + unit scaling (mOhm, kOhm, GOhm, kA, s -> ms) + n.p.
        String csv = "Benning;Stromkreis;Bezeichnung;Geraet_SN;R_LO;R_ISO;U_ISO;Z_S;Z_I;I_K;t_A;I_A;U_B\n"
                + "1;F1;\"Licht; Flur\";SN1;150 mOhm;1,5 GOhm;500 V;0,002 kOhm;0,35 Ohm;1,2 kA;0,025 s;22 mA;12 V\n"
                + "2;F2;\"Steckdose\";SN1;n.p.;500 kOhm;500 V;0,5 Ohm;0,4 Ohm;400 A;18 ms;21 mA;10 V\n"
                + "3;;;SN1;;;;;;;;;;\n";
        assertNotNull(VendorCsvImporters.detect(csv));
        List<MeasurementImporter.ImportedMeasurement> rows = benning.parseCsv(csv);
        assertEquals(2, rows.size());
        assertEquals(0.15, rows.get(0).rLoOhm, 1e-6);
        assertEquals(1500.0, rows.get(0).rIsoMOhm, 1e-6);
        assertEquals(2.0, rows.get(0).zSOhm, 1e-6);
        assertEquals(1200.0, rows.get(0).iKA, 1e-6);
        assertEquals(25.0, rows.get(0).rcdTaMs, 1e-6);
        assertNull(rows.get(1).rLoOhm);
        assertEquals(0.5, rows.get(1).rIsoMOhm, 1e-6);

        // Apply to order: matching circuit with corrupt prior JSON, unmatched circuit skipped
        try (Connection conn = openH2()) {
            new JdbcMigrationService("org.openyabs.pruefung", () -> conn).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> conn);
            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 1;
            obj.bezeichnung = "Test";
            repo.saveObject(obj);
            InspectionOrder ord = new InspectionOrder();
            ord.objektId = obj.objektId;
            ord.yabsContactId = 1;
            repo.saveOrder(ord);
            PlantNodeRecord n1 = new PlantNodeRecord();
            n1.orderId = ord.orderId;
            n1.ebene = "stromkreis";
            n1.bezeichnung = "Licht";
            n1.nummer = "F1";
            n1.datenJson = "{not-valid-json";
            repo.saveNode(n1);

            int applied = VendorCsvImporters.applyToOrder(repo, ord.orderId, rows, benning.vendorName(), "Prüfer");
            assertEquals(1, applied);
        }
    }

    private static Connection mockProductConnection(String productName) {
        DatabaseMetaData md = (DatabaseMetaData) Proxy.newProxyInstance(
                DatabaseMetaData.class.getClassLoader(),
                new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, args) -> "getDatabaseProductName".equals(method.getName()) ? productName : null);
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> "getMetaData".equals(method.getName()) ? md : null);
    }
}
