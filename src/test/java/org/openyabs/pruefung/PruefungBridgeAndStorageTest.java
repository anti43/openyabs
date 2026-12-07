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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.bridge.BridgeConfig.AuthMode;
import org.openyabs.pruefung.bridge.BridgeConfig.BridgeType;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore.BridgeSecrets;
import org.openyabs.pruefung.bridge.QrSetupPayload;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.util.UuidV7;

class PruefungBridgeAndStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void uuidV7GeneratesValidVersion7OrderedIds() {
        UUID a = UuidV7.generate();
        UUID b = UuidV7.generate();
        assertEquals(7, a.version());
        assertEquals(2, a.variant());
        assertNotEquals(a, b);
        assertEquals(36, a.toString().length());
    }

    @Test
    void localPruefSchemaMigratesCleanlyOnH2() throws Exception {
        String db = "pruef_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            JdbcMigrationService mig = new JdbcMigrationService(PruefungPlugin.ID, () -> c);
            int version = mig.migrate(PruefungMigrations.all());
            assertEquals(PruefungMigrations.LATEST_VERSION, version);

            String[] tables = {
                "pruef_regelpaket", "pruef_objekt", "pruef_messmittel", "pruef_tablet",
                "pruef_auftrag", "pruef_knoten", "pruef_pa_messpunkt", "pruef_checkliste_antwort",
                "pruef_mangel", "pruef_anhang", "pruef_unterschrift", "pruef_audit_log", "pruef_nummernkreis"
            };
            try (Statement st = c.createStatement()) {
                for (String t : tables) {
                    try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t)) {
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1));
                    }
                }
            }
        }
    }

    @Test
    void bridgeConfigEnforcesStrictTlsAndNoPlaintextSecrets() {
        BridgeConfig pg = new BridgeConfig();
        pg.enabled = true;
        pg.bridgeType = BridgeType.POSTGRES;
        pg.host = "bridge.example.internal";
        pg.port = 5432;
        pg.database = "pruef_bridge";
        String pgUrl = pg.buildJdbcUrl();
        assertTrue(pgUrl.contains("sslmode=verify-full"), pgUrl);
        assertFalse(pgUrl.contains("disable"));

        BridgeConfig my = new BridgeConfig();
        my.enabled = true;
        my.bridgeType = BridgeType.MYSQL;
        my.host = "bridge.example.internal";
        my.port = 3306;
        my.database = "pruef_bridge";
        String myUrl = my.buildJdbcUrl();
        assertTrue(myUrl.contains("sslMode=VERIFY_IDENTITY"), myUrl);

        Properties nonSecret = pg.toNonSecretProperties();
        assertFalse(nonSecret.stringPropertyNames().stream().anyMatch(k -> k.toLowerCase().contains("pass")));
    }

    @Test
    void encryptedCredentialStoreProtectsSecretsAndRejectsWrongMasterPassword() throws Exception {
        Path encPath = tempDir.resolve("bridge-credentials.enc");
        EncryptedCredentialStore store = new EncryptedCredentialStore(encPath.toFile());
        BridgeSecrets secrets = new BridgeSecrets("TopSecretAdmin!42", "TransportSecret#99");

        store.saveEncrypted(secrets, "MasterPassphrase123!".toCharArray());
        assertTrue(Files.isRegularFile(encPath));
        String rawText = new String(Files.readAllBytes(encPath), StandardCharsets.ISO_8859_1);
        assertFalse(rawText.contains("TopSecretAdmin!42"));
        assertFalse(rawText.contains("TransportSecret#99"));

        store.lock();
        assertThrows(GeneralSecurityException.class, () -> store.unlock("WrongPassphrase!".toCharArray()));

        BridgeSecrets unlocked = store.unlock("MasterPassphrase123!".toCharArray());
        assertEquals("TopSecretAdmin!42", unlocked.adminPassword);
        assertEquals("TransportSecret#99", unlocked.tabletTransportPassword);
    }

    @Test
    void qrSetupPayloadRoundTripsAndRendersPngViaZxing() throws Exception {
        Instant exp = Instant.now().plusSeconds(900);
        QrSetupPayload orig = new QrSetupPayload(
                "postgres", "bridge.lan", 5432, "pruef_bridge", AuthMode.MODE2.wireName,
                "pruef_bridge_tablet", "pw-123", UuidV7.nextId(), "setup-tok-xyz", exp, "deadbeef");

        String encoded = orig.encode();
        assertTrue(encoded.startsWith(QrSetupPayload.PREFIX));
        QrSetupPayload decoded = QrSetupPayload.decode(encoded);
        assertEquals(orig.bridgeType, decoded.bridgeType);
        assertEquals(orig.host, decoded.host);
        assertEquals(orig.port, decoded.port);
        assertEquals(orig.deviceId, decoded.deviceId);
        assertEquals(orig.setupToken, decoded.setupToken);
        assertEquals(orig.setupExpiresAt, decoded.setupExpiresAt);
        assertFalse(decoded.isExpired(Instant.now()));
        assertTrue(decoded.isExpired(exp.plusSeconds(1)));

        byte[] png = orig.renderQrPng(240);
        assertTrue(png.length > 200);
        // PNG magic bytes
        assertEquals((byte) 0x89, png[0]);
        assertEquals((byte) 'P', png[1]);
        assertEquals((byte) 'N', png[2]);
        assertEquals((byte) 'G', png[3]);
    }

    @Test
    void bridgeClientStartsOfflineTolerantlyWhenUnreachable() {
        BridgeConfig cfg = new BridgeConfig();
        cfg.enabled = true;
        cfg.bridgeType = BridgeType.POSTGRES;
        cfg.host = "127.0.0.1";
        cfg.port = 1; // unreachable port
        cfg.allowInsecureLoopbackForTests = true;
        EncryptedCredentialStore store = new EncryptedCredentialStore(tempDir.resolve("c.enc").toFile());
        store.setSessionOnly(new BridgeSecrets("pw", "tpw"));

        BridgeAdminClient client = new BridgeAdminClient(cfg, store);
        BridgeAdminClient.ConnectionStatus st = client.testConnection();
        assertFalse(st.online());
        assertTrue(st.message().contains("nicht verbunden"));
    }
}
