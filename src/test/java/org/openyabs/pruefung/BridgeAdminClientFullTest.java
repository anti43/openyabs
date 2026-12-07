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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeAdminClient.BridgeInstrumentDto;
import org.openyabs.pruefung.bridge.BridgeAdminClient.ConnectionStatus;
import org.openyabs.pruefung.bridge.BridgeAdminClient.ProvisionedTablet;
import org.openyabs.pruefung.bridge.BridgeAdminClient.PulledOrderBundle;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.bridge.BridgeConfig.AuthMode;
import org.openyabs.pruefung.bridge.BridgeConfig.BridgeType;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore.BridgeSecrets;
import org.openyabs.pruefung.bridge.QrSetupPayload;
import org.openyabs.pruefung.engine.JcsCanonicalizer;

/**
 * Thorough unit/integration tests for {@link BridgeAdminClient}, {@link BridgeConfig},
 * {@link EncryptedCredentialStore}, and {@link QrSetupPayload} covering PostgreSQL and
 * MySQL/MariaDB SQL paths, multi-chunk reassembly, SHA-256 verification failures,
 * reservation override, tablet provisioning/revocation, and remote purge.
 */
public class BridgeAdminClientFullTest {

    @TempDir
    Path tempDir;

    /** H2 alias matching PostgreSQL's pruef_bridge.bridge_purge_order(order_id). */
    public static boolean h2PurgeOrderPg(Connection c, String orderId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE pruef_bridge.bridge_orders SET status = 'bridge_bereinigt', "
                + "payload_json = NULL, manifest_json = NULL, manifest_sha256 = NULL WHERE order_id = ?")) {
            ps.setString(1, orderId);
            return ps.executeUpdate() > 0;
        }
    }

    /** H2 alias matching MySQL's CALL bridge_purge_order(order_id). */
    public static int h2PurgeOrderMysql(Connection c, String orderId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE bridge_orders SET status = 'bridge_bereinigt', "
                + "payload_json = NULL, manifest_json = NULL, manifest_sha256 = NULL WHERE order_id = ?")) {
            ps.setString(1, orderId);
            return ps.executeUpdate();
        }
    }

    private static Connection nonClosingProxy(Connection target) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    if ("prepareStatement".equals(method.getName()) && args != null && args.length >= 1 && args[0] instanceof String sql) {
                        int idx = sql.indexOf(" ON CONFLICT ");
                        if (idx > 0) {
                            args = args.clone();
                            args[0] = sql.substring(0, idx).replaceFirst("^INSERT INTO ", "MERGE INTO ");
                        }
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (java.lang.reflect.InvocationTargetException ite) {
                        throw ite.getCause();
                    }
                });
    }

    private static void createBridgeTables(Connection c, boolean postgresSchema) throws SQLException {
        String p = postgresSchema ? "pruef_bridge." : "";
        String binType = postgresSchema ? "BYTEA" : "BLOB";
        try (Statement st = c.createStatement()) {
            if (postgresSchema) {
                st.execute("CREATE SCHEMA IF NOT EXISTS pruef_bridge");
            }
            st.execute("CREATE TABLE " + p + "bridge_devices ("
                    + "device_id VARCHAR(36) PRIMARY KEY, label VARCHAR(120) NOT NULL, auth_mode VARCHAR(16) NOT NULL, "
                    + "db_login VARCHAR(120), setup_token_hash CHAR(64), setup_expires_at TIMESTAMP, "
                    + "device_token_hash CHAR(64), activated_at TIMESTAMP, revoked_at TIMESTAMP, last_seen_at TIMESTAMP)");
            st.execute("CREATE TABLE " + p + "bridge_rule_packages ("
                    + "paket_uuid VARCHAR(36) PRIMARY KEY, paket_id VARCHAR(80), rules_version VARCHAR(32), "
                    + "katalog_version VARCHAR(16), sha256 CHAR(64), is_draft BOOLEAN, canonical_json TEXT, "
                    + "published_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, active BOOLEAN)");
            st.execute("CREATE TABLE " + p + "bridge_instruments ("
                    + "instrument_id VARCHAR(36) PRIMARY KEY, label VARCHAR(120), manufacturer VARCHAR(120), "
                    + "model VARCHAR(120), serial_number VARCHAR(120), calibration_valid_until DATE, "
                    + "uncertainty_percent DOUBLE PRECISION, active BOOLEAN, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE " + p + "bridge_orders ("
                    + "order_id VARCHAR(36) PRIMARY KEY, assigned_device_id VARCHAR(36), status VARCHAR(32), "
                    + "order_snapshot_json TEXT, payload_json TEXT, manifest_json TEXT, manifest_sha256 CHAR(64), "
                    + "accepted_at TIMESTAMP, purged_at TIMESTAMP, reservation_override_reason VARCHAR(500), "
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE " + p + "bridge_order_chunks ("
                    + "order_id VARCHAR(36), attachment_id VARCHAR(36), chunk_index INT, total_chunks INT, "
                    + "attachment_kind VARCHAR(32), mime_type VARCHAR(80), attachment_sha256 CHAR(64), "
                    + "chunk_sha256 CHAR(64), chunk_data " + binType + ", PRIMARY KEY (order_id, attachment_id, chunk_index))");
            st.execute("CREATE TABLE " + p + "bridge_order_audit_events ("
                    + "event_id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36), device_id VARCHAR(36), "
                    + "occurred_at TIMESTAMP, entity_type VARCHAR(64), entity_id VARCHAR(36), "
                    + "field_name VARCHAR(120), old_value TEXT, new_value TEXT, reason VARCHAR(500))");
            if (postgresSchema) {
                st.execute("CREATE ALIAS pruef_bridge.bridge_purge_order FOR \""
                        + BridgeAdminClientFullTest.class.getName() + ".h2PurgeOrderPg\"");
            } else {
                st.execute("CREATE ALIAS bridge_purge_order FOR \""
                        + BridgeAdminClientFullTest.class.getName() + ".h2PurgeOrderMysql\"");
            }
        }
    }

    private BridgeConfig validConfig(BridgeType type, AuthMode mode) throws Exception {
        Path ca = tempDir.resolve("ca.pem");
        Files.writeString(ca, "-----BEGIN CERTIFICATE-----\nTEST\n-----END CERTIFICATE-----\n");
        BridgeConfig cfg = new BridgeConfig();
        cfg.enabled = true;
        cfg.bridgeType = type;
        cfg.authMode = mode;
        cfg.host = "bridge.example.internal";
        cfg.port = type == BridgeType.POSTGRES ? 5432 : 3306;
        cfg.database = "pruef_bridge";
        cfg.adminUser = "pruef_bridge_admin";
        cfg.tabletTransportUser = "pruef_bridge_tablet";
        cfg.caCertPath = ca.toString();
        cfg.caPinSha256 = "sha256:0123456789abcdef";
        return cfg;
    }

    @Test
    void bridgeConfigUrlValidationAndPropertiesRoundTrip() throws Exception {
        BridgeConfig pg = validConfig(BridgeType.POSTGRES, AuthMode.MODE2);
        String pgUrl = pg.buildJdbcUrl();
        assertTrue(pgUrl.startsWith("jdbc:postgresql://bridge.example.internal:5432/pruef_bridge"));
        assertTrue(pgUrl.contains("sslmode=verify-full"));
        assertTrue(pgUrl.contains("sslrootcert="));

        BridgeConfig my = validConfig(BridgeType.MYSQL, AuthMode.MODE1);
        my.purgeImmediatelyAfterAccept = true;
        String myUrl = my.buildJdbcUrl();
        assertTrue(myUrl.startsWith("jdbc:mysql://bridge.example.internal:3306/pruef_bridge"));
        assertTrue(myUrl.contains("sslMode=VERIFY_IDENTITY"));
        assertTrue(myUrl.contains("trustCertificateKeyStoreUrl="));

        Properties props = my.toNonSecretProperties();
        assertFalse(props.toString().toLowerCase().contains("password"));
        BridgeConfig restored = BridgeConfig.fromProperties(props);
        assertEquals(BridgeType.MYSQL, restored.bridgeType);
        assertEquals(AuthMode.MODE1, restored.authMode);
        assertTrue(restored.purgeImmediatelyAfterAccept);
        assertEquals(3306, restored.port);

        // Invalid / edge configs
        BridgeConfig bad = new BridgeConfig();
        bad.enabled = true;
        bad.host = "";
        assertThrows(IllegalStateException.class, bad::buildJdbcUrl);
        bad.host = "127.0.0.1";
        bad.port = 0;
        bad.database = "";
        bad.allowInsecureLoopbackForTests = true;
        assertTrue(bad.buildJdbcUrl().contains("sslmode=disable"));
        bad.bridgeType = BridgeType.MYSQL;
        bad.host = "localhost";
        assertTrue(bad.buildJdbcUrl().contains("sslMode=DISABLED"));
        bad.host = "::1";
        assertTrue(bad.buildJdbcUrl().contains("sslMode=DISABLED"));

        assertNotNull(BridgeConfig.fromProperties(null));
        Properties badPort = new Properties();
        badPort.setProperty("bridge.port", "not-a-number");
        assertEquals(5432, BridgeConfig.fromProperties(badPort).port);

        assertEquals(BridgeType.POSTGRES, BridgeType.parse("postgres"));
        assertEquals(BridgeType.MYSQL, BridgeType.parse("mysql"));
        assertEquals(BridgeType.MYSQL, BridgeType.parse("mariadb"));
        assertEquals(AuthMode.MODE1, AuthMode.parse("mode1"));
        assertEquals(AuthMode.MODE2, AuthMode.parse("mode2"));
    }

    @Test
    void encryptedCredentialStoreLifecycleAndErrorPaths() throws Exception {
        File encFile = tempDir.resolve("creds.enc").toFile();
        EncryptedCredentialStore store = new EncryptedCredentialStore(encFile);
        assertFalse(store.hasEncryptedFile());
        assertNull(store.getUnlockedSecrets());
        assertThrows(java.io.IOException.class, () -> store.unlock("MasterPass#2026!".toCharArray()));

        assertThrows(IllegalArgumentException.class,
                () -> store.saveEncrypted(new BridgeSecrets("a", "b"), "short".toCharArray()));
        assertThrows(IllegalArgumentException.class,
                () -> store.saveEncrypted(new BridgeSecrets(), null));

        BridgeSecrets sec = new BridgeSecrets("admin-pass-xyz", "tablet-pass-123");
        store.saveEncrypted(sec, "MasterPass#2026!".toCharArray());
        assertTrue(store.hasEncryptedFile());
        assertNotNull(store.getUnlockedSecrets());

        String onDisk = Files.readString(encFile.toPath(), StandardCharsets.ISO_8859_1);
        assertFalse(onDisk.contains("admin-pass-xyz"));
        assertFalse(onDisk.contains("tablet-pass-123"));

        store.lock();
        assertNull(store.getUnlockedSecrets());
        assertThrows(java.security.GeneralSecurityException.class, () -> store.unlock("WrongPass#2026!".toCharArray()));

        BridgeSecrets unlocked = store.unlock("MasterPass#2026!".toCharArray());
        assertEquals("admin-pass-xyz", unlocked.adminPassword);
        assertEquals("tablet-pass-123", unlocked.tabletTransportPassword);

        store.setSessionOnly(new BridgeSecrets("ram-only", "ram-tab"));
        assertEquals("ram-only", store.getUnlockedSecrets().adminPassword);

        // Corrupt file branches: too short + wrong magic header
        File badFile = tempDir.resolve("bad.enc").toFile();
        Files.write(badFile.toPath(), new byte[]{1, 2, 3});
        EncryptedCredentialStore badStore = new EncryptedCredentialStore(badFile);
        assertThrows(java.security.GeneralSecurityException.class, () -> badStore.unlock("MasterPass#2026!".toCharArray()));
        Files.write(badFile.toPath(), new byte[80]);
        assertThrows(java.security.GeneralSecurityException.class, () -> badStore.unlock("MasterPass#2026!".toCharArray()));
    }

    @Test
    void postgresBridgeAdminClientFullLifecycleAndChunkVerification() throws Exception {
        String db = "pgbridge_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection real = DriverManager.getConnection(
                "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "")) {
            createBridgeTables(real, true);

            BridgeConfig cfg = validConfig(BridgeType.POSTGRES, AuthMode.MODE2);
            EncryptedCredentialStore creds = new EncryptedCredentialStore(tempDir.resolve("pg.enc").toFile());

            // Disabled & locked connection checks
            BridgeConfig disabledCfg = new BridgeConfig();
            disabledCfg.enabled = false;
            BridgeAdminClient disabledClient = new BridgeAdminClient(disabledCfg, creds);
            assertFalse(disabledClient.testConnection().online());
            assertThrows(SQLException.class, () -> disabledClient.revokeTablet("d1"));

            BridgeAdminClient client = new BridgeAdminClient(cfg, creds) {
                @Override
                protected Connection openAdminConnection() throws SQLException {
                    if (creds.getUnlockedSecrets() == null) {
                        return super.openAdminConnection();
                    }
                    return nonClosingProxy(real);
                }
            };
            assertFalse(client.testConnection().online());
            assertEquals(cfg, client.config());

            creds.setSessionOnly(new BridgeSecrets("admin-pw", "tablet-pw"));
            ConnectionStatus online = client.testConnection();
            assertTrue(online.online(), online.message());

            // Publish rule package (insert + upsert conflict update)
            client.publishRulePackage("p1", "demo", "1.0", "1.0", "a".repeat(64), true, "{}");
            client.publishRulePackage("p1", "demo", "1.0", "1.0", "a".repeat(64), false, "{\"v\":1}");

            // Sync instruments (with null and non-null dates/uncertainties)
            client.syncInstruments(List.of(
                    new BridgeInstrumentDto("i1", "PROFITEST", "GMC", "MXTRA", "SN1", LocalDate.of(2028, 1, 1), 2.0, true),
                    new BridgeInstrumentDto("i2", "Benning", "Benning", "IT130", "SN2", null, null, false)));

            // Provision Mode 2 & Mode 1 tablets + QR image & PNG
            ProvisionedTablet t2 = client.provisionTablet("Tablet M2", Duration.ofMinutes(15));
            assertNotNull(t2.qrPayload());
            BufferedImage qrImg = t2.qrPayload().renderQrImage(160);
            assertEquals(180, qrImg.getWidth());
            byte[] qrPng = t2.qrPayload().renderQrPng(200);
            assertTrue(qrPng.length > 100);
            String encoded = t2.qrPayload().encode();
            QrSetupPayload decoded = QrSetupPayload.decode(encoded);
            assertEquals(t2.deviceId(), decoded.deviceId);
            assertFalse(decoded.isExpired(Instant.now()));
            assertFalse(decoded.isExpired(null));
            assertTrue(decoded.isExpired(Instant.now().plus(Duration.ofHours(1))));

            // Unsupported QR version
            String badVer = QrSetupPayload.PREFIX + java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString("{\"v\":99}".getBytes(StandardCharsets.UTF_8));
            assertThrows(IllegalArgumentException.class, () -> QrSetupPayload.decode(badVer));
            assertThrows(IllegalArgumentException.class, () -> QrSetupPayload.decode(null));

            // Revoke tablet
            client.revokeTablet(t2.deviceId());

            // Push order (assigned & unassigned) + override reservation
            client.pushOrder("ord-1", t2.deviceId(), "{\"obj\":1}");
            client.pushOrder("ord-2", null, "{\"obj\":2}");
            assertThrows(IllegalArgumentException.class, () -> client.overrideReservation("ord-1", "  "));
            client.overrideReservation("ord-1", "Tablet defekt");

            assertFalse(client.hasUnpurgedOrders(List.of()));
            assertTrue(client.hasUnpurgedOrders(List.of("ord-1")));

            // Populate multi-chunk upload + audit event & pullAndVerifyOrder
            byte[] part0 = "HELLO_CHUNK_0_".getBytes(StandardCharsets.UTF_8);
            byte[] part1 = "WORLD_CHUNK_1".getBytes(StandardCharsets.UTF_8);
            byte[] full = "HELLO_CHUNK_0_WORLD_CHUNK_1".getBytes(StandardCharsets.UTF_8);
            String fullSha = JcsCanonicalizer.sha256Hex(full);
            String payloadJson = "{\"nodes\":[{\"id\":\"n1\"}]}";
            String payloadSha = JcsCanonicalizer.sha256Hex(payloadJson.getBytes(StandardCharsets.UTF_8));
            String manifestJson = "{\"payloadSha256\":\"" + payloadSha
                    + "\",\"attachments\":[{\"attachmentId\":\"att-1\",\"sha256\":\"" + fullSha + "\"}]}";
            String manifestSha = JcsCanonicalizer.sha256Hex(manifestJson.getBytes(StandardCharsets.UTF_8));

            try (PreparedStatement ps = real.prepareStatement(
                    "UPDATE pruef_bridge.bridge_orders SET status='hochgeladen', assigned_device_id=?, "
                    + "payload_json=?, manifest_json=?, manifest_sha256=? WHERE order_id='ord-1'")) {
                ps.setString(1, t2.deviceId());
                ps.setString(2, payloadJson);
                ps.setString(3, manifestJson);
                ps.setString(4, manifestSha);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = real.prepareStatement(
                    "INSERT INTO pruef_bridge.bridge_order_chunks VALUES ('ord-1','att-1',?,2,'photo','image/jpeg',?,?,?)")) {
                ps.setInt(1, 0);
                ps.setString(2, fullSha);
                ps.setString(3, JcsCanonicalizer.sha256Hex(part0));
                ps.setBytes(4, part0);
                ps.executeUpdate();
                ps.setInt(1, 1);
                ps.setString(2, fullSha);
                ps.setString(3, JcsCanonicalizer.sha256Hex(part1));
                ps.setBytes(4, part1);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = real.prepareStatement(
                    "INSERT INTO pruef_bridge.bridge_order_audit_events VALUES ('ev1','ord-1',?,?,?,?,?,?,?,?)")) {
                ps.setString(1, t2.deviceId());
                ps.setTimestamp(2, Timestamp.from(Instant.now()));
                ps.setString(3, "node");
                ps.setString(4, "n1");
                ps.setString(5, "r_iso");
                ps.setString(6, null);
                ps.setString(7, "> 500");
                ps.setString(8, "gemessen");
                ps.executeUpdate();
            }

            PulledOrderBundle bundle = client.pullAndVerifyOrder("ord-1");
            assertEquals("hochgeladen", bundle.status());
            assertEquals(1, bundle.attachments().size());
            assertArrayEquals(full, bundle.attachments().get(0).bytes());
            assertEquals(1, bundle.auditEvents().size());

            // Mark accepted + purge
            client.markOrderAccepted("ord-1");
            assertTrue(client.purgeOrder("ord-1"));
            assertFalse(client.hasUnpurgedOrders(List.of("ord-1")));

            // Error branches in pullAndVerifyOrder
            assertThrows(SQLException.class, () -> client.pullAndVerifyOrder("unknown-order"));
            assertThrows(SQLException.class, () -> client.pullAndVerifyOrder("ord-2")); // missing manifest

            // Corrupt manifest SHA
            try (Statement st = real.createStatement()) {
                st.execute("UPDATE pruef_bridge.bridge_orders SET manifest_json='{}', manifest_sha256='"
                        + "0".repeat(64) + "' WHERE order_id='ord-2'");
            }
            assertThrows(SQLException.class, () -> client.pullAndVerifyOrder("ord-2"));

            // Corrupt payload SHA
            String badMan = "{\"payloadSha256\":\"" + "0".repeat(64) + "\",\"attachments\":[]}";
            try (PreparedStatement ps = real.prepareStatement(
                    "UPDATE pruef_bridge.bridge_orders SET payload_json='{}', manifest_json=?, manifest_sha256=? WHERE order_id='ord-2'")) {
                ps.setString(1, badMan);
                ps.setString(2, JcsCanonicalizer.sha256Hex(badMan.getBytes(StandardCharsets.UTF_8)));
                ps.executeUpdate();
            }
            assertThrows(SQLException.class, () -> client.pullAndVerifyOrder("ord-2"));

            // Missing chunks
            String missMan = "{\"attachments\":[{\"attachmentId\":\"att-missing\",\"sha256\":\"" + "a".repeat(64) + "\"}]}";
            try (PreparedStatement ps = real.prepareStatement(
                    "UPDATE pruef_bridge.bridge_orders SET payload_json=NULL, manifest_json=?, manifest_sha256=? WHERE order_id='ord-2'")) {
                ps.setString(1, missMan);
                ps.setString(2, JcsCanonicalizer.sha256Hex(missMan.getBytes(StandardCharsets.UTF_8)));
                ps.executeUpdate();
            }
            assertThrows(SQLException.class, () -> client.pullAndVerifyOrder("ord-2"));

            // Corrupted chunk SHA
            String badChMan = "{\"attachments\":[{\"attachmentId\":\"att-bad\",\"sha256\":\"" + fullSha + "\"}]}";
            try (PreparedStatement ps = real.prepareStatement(
                    "UPDATE pruef_bridge.bridge_orders SET manifest_json=?, manifest_sha256=? WHERE order_id='ord-2'")) {
                ps.setString(1, badChMan);
                ps.setString(2, JcsCanonicalizer.sha256Hex(badChMan.getBytes(StandardCharsets.UTF_8)));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = real.prepareStatement(
                    "INSERT INTO pruef_bridge.bridge_order_chunks VALUES ('ord-2','att-bad',0,1,'photo','image/jpeg',?,?,?)")) {
                ps.setString(1, fullSha);
                ps.setString(2, "0".repeat(64));
                ps.setBytes(3, full);
                ps.executeUpdate();
            }
            assertThrows(SQLException.class, () -> client.pullAndVerifyOrder("ord-2"));
        }
    }

    @Test
    void mysqlBridgeAdminClientPathsAndMode1Provisioning() throws Exception {
        String db = "mybridge_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection real = DriverManager.getConnection(
                "jdbc:h2:mem:" + db + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "")) {
            createBridgeTables(real, false);

            BridgeConfig cfg = validConfig(BridgeType.MYSQL, AuthMode.MODE1);
            EncryptedCredentialStore creds = new EncryptedCredentialStore(tempDir.resolve("my.enc").toFile());
            creds.setSessionOnly(new BridgeSecrets("admin-pw", "tablet-pw"));

            BridgeAdminClient client = new BridgeAdminClient(cfg, creds) {
                @Override
                protected Connection openAdminConnection() {
                    return nonClosingProxy(real);
                }
            };
            assertTrue(client.testConnection().online());
            client.publishRulePackage("p1", "demo", "1.0", "1.0", "b".repeat(64), false, "{}");
            client.syncInstruments(List.of(
                    new BridgeInstrumentDto("i1", "Fluke", "Fluke", "1664", "SN9", LocalDate.of(2028, 1, 1), 1.5, true)));
            ProvisionedTablet t1 = client.provisionTablet("Tablet M1", null);
            assertTrue(t1.dbLogin().startsWith("pruef_tab_"));
            client.pushOrder("ord-m1", t1.deviceId(), "{}");
            assertTrue(client.purgeOrder("ord-m1"));
            assertFalse(client.hasUnpurgedOrders(List.of("ord-m1")));

            // Invalid QR decoding
            assertThrows(IllegalArgumentException.class, () -> QrSetupPayload.decode("BAD_PREFIX:abc"));
            assertThrows(IllegalArgumentException.class, () -> QrSetupPayload.decode("YABSPRUEF1:!!!"));
        }
    }
}
