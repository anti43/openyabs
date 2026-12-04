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
package org.openyabs.pruefung.bridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.openyabs.pruefung.bridge.BridgeConfig.AuthMode;
import org.openyabs.pruefung.bridge.BridgeConfig.BridgeType;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.util.UuidV7;

/**
 * Dedicated JDBC client for the ephemeral Remote-SQL-Bridge (PostgreSQL 15+ or
 * MySQL 8+ / MariaDB 10.6+). Completely separate from openYabs'
 * {@code DatabaseConnection.conn}; designed for background-thread execution and
 * offline-tolerant startup.
 */
public class BridgeAdminClient {

    private static final SecureRandom RNG = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record ConnectionStatus(boolean online, String message) {
    }

    public record ProvisionedTablet(String deviceId, String label, AuthMode authMode, String dbLogin,
            Instant setupExpiresAt, QrSetupPayload qrPayload) {
    }

    public record BridgeInstrumentDto(String instrumentId, String label, String manufacturer,
            String model, String serialNumber, LocalDate calibrationValidUntil, Double uncertaintyPercent, boolean active) {
    }

    public record ReassembledAttachment(String attachmentId, String kind, String mimeType,
            String sha256, byte[] bytes) {
    }

    public record PulledAuditEvent(String eventId, String orderId, String deviceId, Instant occurredAt,
            String entityType, String entityId, String fieldName, String oldValue, String newValue, String reason) {
    }

    public record PulledOrderBundle(String orderId, String status, String assignedDeviceId,
            String payloadJson, String manifestJson, String manifestSha256,
            List<ReassembledAttachment> attachments, List<PulledAuditEvent> auditEvents) {
    }

    private final BridgeConfig config;
    private final EncryptedCredentialStore credentialStore;

    public BridgeAdminClient(BridgeConfig config, EncryptedCredentialStore credentialStore) {
        this.config = config;
        this.credentialStore = credentialStore;
    }

    public BridgeConfig config() {
        return config;
    }

    protected Connection openAdminConnection() throws SQLException {
        if (config == null || !config.enabled) {
            throw new SQLException("Remote-Bridge ist nicht aktiviert");
        }
        EncryptedCredentialStore.BridgeSecrets secrets = credentialStore == null ? null : credentialStore.getUnlockedSecrets();
        if (secrets == null) {
            throw new SQLException("Bridge-Zugangsdaten sind gesperrt (Masterpasswort erforderlich)");
        }
        String url = config.buildJdbcUrl();
        return DriverManager.getConnection(url, config.adminUser, secrets.adminPassword);
    }

    /**
     * Offline-tolerant connectivity check: never throws; returns Online/Offline status.
     */
    public ConnectionStatus testConnection() {
        if (config == null || !config.enabled) {
            return new ConnectionStatus(false, "Bridge deaktiviert (lokaler Modus)");
        }
        if (credentialStore == null || credentialStore.getUnlockedSecrets() == null) {
            return new ConnectionStatus(false, "Bridge gesperrt – Zugangsdaten nicht entsperrt");
        }
        try (Connection c = openAdminConnection();
                PreparedStatement ps = c.prepareStatement("SELECT 1");
                ResultSet rs = ps.executeQuery()) {
            return new ConnectionStatus(true, "Verbunden (" + config.bridgeType.wireName + " @ " + config.host + ")");
        } catch (Exception e) {
            return new ConnectionStatus(false, "Bridge nicht verbunden: " + e.getMessage());
        }
    }

    private String tbl(String name) {
        return config.bridgeType == BridgeType.POSTGRES ? "pruef_bridge." + name : name;
    }

    public void publishRulePackage(String paketUuid, String paketId, String rulesVersion,
            String katalogVersion, String sha256, boolean isDraft, String canonicalJson) throws SQLException {
        try (Connection c = openAdminConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement off = c.prepareStatement("UPDATE " + tbl("bridge_rule_packages") + " SET active = ?")) {
                    off.setBoolean(1, false);
                    off.executeUpdate();
                }
                String upsert = config.bridgeType == BridgeType.POSTGRES
                        ? "INSERT INTO " + tbl("bridge_rule_packages")
                        + " (paket_uuid, paket_id, rules_version, katalog_version, sha256, is_draft, canonical_json, active) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, TRUE) "
                        + "ON CONFLICT (paket_uuid) DO UPDATE SET active = TRUE, is_draft = EXCLUDED.is_draft, canonical_json = EXCLUDED.canonical_json, published_at = NOW()"
                        : "INSERT INTO " + tbl("bridge_rule_packages")
                        + " (paket_uuid, paket_id, rules_version, katalog_version, sha256, is_draft, canonical_json, active) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 1) "
                        + "ON DUPLICATE KEY UPDATE active = 1, is_draft = VALUES(is_draft), canonical_json = VALUES(canonical_json), published_at = CURRENT_TIMESTAMP(3)";
                try (PreparedStatement ps = c.prepareStatement(upsert)) {
                    ps.setString(1, paketUuid);
                    ps.setString(2, paketId);
                    ps.setString(3, rulesVersion);
                    ps.setString(4, katalogVersion);
                    ps.setString(5, sha256);
                    ps.setBoolean(6, isDraft);
                    ps.setString(7, canonicalJson);
                    ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    public void syncInstruments(List<BridgeInstrumentDto> instruments) throws SQLException {
        try (Connection c = openAdminConnection()) {
            c.setAutoCommit(false);
            try {
                String sql = config.bridgeType == BridgeType.POSTGRES
                        ? "INSERT INTO " + tbl("bridge_instruments")
                        + " (instrument_id, label, manufacturer, model, serial_number, calibration_valid_until, uncertainty_percent, active) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (instrument_id) DO UPDATE SET label=EXCLUDED.label, manufacturer=EXCLUDED.manufacturer, "
                        + "model=EXCLUDED.model, serial_number=EXCLUDED.serial_number, calibration_valid_until=EXCLUDED.calibration_valid_until, "
                        + "uncertainty_percent=EXCLUDED.uncertainty_percent, active=EXCLUDED.active, updated_at=NOW()"
                        : "INSERT INTO " + tbl("bridge_instruments")
                        + " (instrument_id, label, manufacturer, model, serial_number, calibration_valid_until, uncertainty_percent, active) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE label=VALUES(label), manufacturer=VALUES(manufacturer), "
                        + "model=VALUES(model), serial_number=VALUES(serial_number), calibration_valid_until=VALUES(calibration_valid_until), "
                        + "uncertainty_percent=VALUES(uncertainty_percent), active=VALUES(active), updated_at=CURRENT_TIMESTAMP(3)";
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    for (BridgeInstrumentDto i : instruments) {
                        ps.setString(1, i.instrumentId());
                        ps.setString(2, i.label());
                        ps.setString(3, i.manufacturer());
                        ps.setString(4, i.model());
                        ps.setString(5, i.serialNumber());
                        if (i.calibrationValidUntil() != null) {
                            ps.setDate(6, Date.valueOf(i.calibrationValidUntil()));
                        } else {
                            ps.setNull(6, Types.DATE);
                        }
                        if (i.uncertaintyPercent() != null) {
                            ps.setDouble(7, i.uncertaintyPercent());
                        } else {
                            ps.setNull(7, Types.DOUBLE);
                        }
                        ps.setBoolean(8, i.active());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /**
     * Provisions a new tablet with a short-lived one-time setup token (default 15 min)
     * and generates its QR onboarding payload.
     */
    public ProvisionedTablet provisionTablet(String label, Duration setupTtl) throws SQLException {
        String deviceId = UuidV7.nextId();
        String setupToken = randomTokenBase64Url(32);
        String setupTokenHash = JcsCanonicalizer.sha256Hex(setupToken.getBytes(StandardCharsets.UTF_8));
        Instant expiresAt = Instant.now().plus(setupTtl == null ? Duration.ofMinutes(15) : setupTtl);

        String loginUser;
        String transportPw;
        if (config.authMode == AuthMode.MODE1) {
            loginUser = "pruef_tab_" + deviceId.replace("-", "").substring(0, 12);
            transportPw = randomTokenBase64Url(24);
        } else {
            loginUser = config.tabletTransportUser;
            EncryptedCredentialStore.BridgeSecrets secrets = credentialStore.getUnlockedSecrets();
            transportPw = secrets == null ? "" : secrets.tabletTransportPassword;
        }

        try (Connection c = openAdminConnection()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO " + tbl("bridge_devices")
                    + " (device_id, label, auth_mode, db_login, setup_token_hash, setup_expires_at) VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, deviceId);
                ps.setString(2, label);
                ps.setString(3, config.authMode.wireName);
                ps.setString(4, config.authMode == AuthMode.MODE1 ? loginUser : null);
                ps.setString(5, setupTokenHash);
                ps.setTimestamp(6, Timestamp.from(expiresAt));
                ps.executeUpdate();
            }
        }

        QrSetupPayload qr = new QrSetupPayload(
                config.bridgeType.wireName,
                config.host,
                config.port,
                config.database,
                config.authMode.wireName,
                loginUser,
                transportPw,
                deviceId,
                setupToken,
                expiresAt,
                config.caPinSha256);
        return new ProvisionedTablet(deviceId, label, config.authMode, loginUser, expiresAt, qr);
    }

    public void revokeTablet(String deviceId) throws SQLException {
        try (Connection c = openAdminConnection();
                PreparedStatement ps = c.prepareStatement(
                        "UPDATE " + tbl("bridge_devices")
                        + " SET revoked_at = ?, setup_token_hash = NULL, setup_expires_at = NULL WHERE device_id = ?")) {
            ps.setTimestamp(1, Timestamp.from(Instant.now()));
            ps.setString(2, deviceId);
            ps.executeUpdate();
        }
    }

    public void pushOrder(String orderId, String assignedDeviceId, String snapshotJson) throws SQLException {
        String sql = config.bridgeType == BridgeType.POSTGRES
                ? "INSERT INTO " + tbl("bridge_orders")
                + " (order_id, assigned_device_id, status, order_snapshot_json) VALUES (?, ?, 'bereitgestellt', ?) "
                + "ON CONFLICT (order_id) DO UPDATE SET assigned_device_id=EXCLUDED.assigned_device_id, "
                + "status='bereitgestellt', order_snapshot_json=EXCLUDED.order_snapshot_json, updated_at=NOW()"
                : "INSERT INTO " + tbl("bridge_orders")
                + " (order_id, assigned_device_id, status, order_snapshot_json) VALUES (?, ?, 'bereitgestellt', ?) "
                + "ON DUPLICATE KEY UPDATE assigned_device_id=VALUES(assigned_device_id), "
                + "status='bereitgestellt', order_snapshot_json=VALUES(order_snapshot_json), updated_at=CURRENT_TIMESTAMP(3)";
        try (Connection c = openAdminConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, orderId);
            if (assignedDeviceId != null && !assignedDeviceId.isEmpty()) {
                ps.setString(2, assignedDeviceId);
            } else {
                ps.setNull(2, Types.VARCHAR);
            }
            ps.setString(3, snapshotJson);
            ps.executeUpdate();
        }
    }

    /**
     * Releases a tablet reservation with an explicit reason so any late upload
     * from the original tablet is recorded as {@code konflikt} rather than
     * silently discarded.
     */
    public void overrideReservation(String orderId, String reason) throws SQLException {
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("Begründung zur Aufhebung der Reservierung erforderlich");
        }
        try (Connection c = openAdminConnection();
                PreparedStatement ps = c.prepareStatement(
                        "UPDATE " + tbl("bridge_orders")
                        + " SET status = 'bereitgestellt', assigned_device_id = NULL, "
                        + "reservation_override_reason = ?, updated_at = ? WHERE order_id = ?")) {
            ps.setString(1, reason.trim());
            ps.setTimestamp(2, Timestamp.from(Instant.now()));
            ps.setString(3, orderId);
            ps.executeUpdate();
        }
    }

    /**
     * Downloads an uploaded order from the bridge, reassembles all chunks, and
     * verifies EVERY chunk SHA-256, EVERY attachment SHA-256, and the manifest
     * SHA-256 before returning.
     */
    public PulledOrderBundle pullAndVerifyOrder(String orderId) throws SQLException {
        try (Connection c = openAdminConnection()) {
            String status;
            String assignedDevice;
            String payloadJson;
            String manifestJson;
            String manifestSha;

            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT status, assigned_device_id, payload_json, manifest_json, manifest_sha256 "
                    + "FROM " + tbl("bridge_orders") + " WHERE order_id = ?")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new SQLException("Auftrag auf Bridge nicht gefunden: " + orderId);
                    }
                    status = rs.getString(1);
                    assignedDevice = rs.getString(2);
                    payloadJson = rs.getString(3);
                    manifestJson = rs.getString(4);
                    manifestSha = rs.getString(5);
                }
            }

            if (manifestJson == null || manifestSha == null) {
                throw new SQLException("Auftrag " + orderId + " enthält noch kein vollständiges Manifest (Status: " + status + ")");
            }
            String actualManifestSha = JcsCanonicalizer.sha256Hex(manifestJson.getBytes(StandardCharsets.UTF_8));
            if (!actualManifestSha.equalsIgnoreCase(manifestSha.trim())) {
                throw new SQLException("Manifest-SHA-256 stimmt nicht überein für Auftrag " + orderId);
            }

            JsonNode manifest;
            try {
                manifest = MAPPER.readTree(manifestJson);
            } catch (Exception e) {
                throw new SQLException("Manifest JSON ungültig: " + e.getMessage(), e);
            }

            // Verify payload SHA-256 against manifest
            if (manifest.has("payloadSha256") && payloadJson != null) {
                String expectedPayloadSha = manifest.get("payloadSha256").asText();
                String actualPayloadSha = JcsCanonicalizer.sha256Hex(payloadJson.getBytes(StandardCharsets.UTF_8));
                if (!actualPayloadSha.equalsIgnoreCase(expectedPayloadSha)) {
                    throw new SQLException("Payload-SHA-256 weicht vom Manifest ab für Auftrag " + orderId);
                }
            }

            // Load and reassemble all chunks
            Map<String, TreeMap<Integer, ChunkRow>> byAttachment = new LinkedHashMap<String, TreeMap<Integer, ChunkRow>>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT attachment_id, chunk_index, total_chunks, attachment_kind, mime_type, "
                    + "attachment_sha256, chunk_sha256, chunk_data "
                    + "FROM " + tbl("bridge_order_chunks") + " WHERE order_id = ? ORDER BY attachment_id, chunk_index")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ChunkRow row = new ChunkRow(
                                rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getString(4),
                                rs.getString(5), rs.getString(6).trim(), rs.getString(7).trim(), rs.getBytes(8));
                        byAttachment.computeIfAbsent(row.attachmentId, k -> new TreeMap<Integer, ChunkRow>())
                                .put(row.chunkIndex, row);
                    }
                }
            }

            List<ReassembledAttachment> attachments = new ArrayList<ReassembledAttachment>();
            for (JsonNode attEntry : manifest.path("attachments")) {
                String attId = attEntry.path("attachmentId").asText();
                String expectedSha = attEntry.path("sha256").asText();
                TreeMap<Integer, ChunkRow> chunks = byAttachment.get(attId);
                if (chunks == null || chunks.isEmpty()) {
                    throw new SQLException("Fehlende Chunks auf Bridge für Anhang " + attId);
                }
                ChunkRow first = chunks.values().iterator().next();
                if (chunks.size() != first.totalChunks) {
                    throw new SQLException("Unvollständige Chunks für Anhang " + attId + ": " + chunks.size() + "/" + first.totalChunks);
                }
                ByteArrayOutputStream assembled = new ByteArrayOutputStream();
                for (int idx = 0; idx < first.totalChunks; idx++) {
                    ChunkRow ch = chunks.get(idx);
                    if (ch == null) {
                        throw new SQLException("Fehlender Chunk " + idx + " für Anhang " + attId);
                    }
                    String chSha = JcsCanonicalizer.sha256Hex(ch.data);
                    if (!chSha.equalsIgnoreCase(ch.chunkSha256)) {
                        throw new SQLException("Chunk-SHA-256 fehlerhaft für Anhang " + attId + " Chunk " + idx);
                    }
                    assembled.writeBytes(ch.data);
                }
                byte[] fullBytes = assembled.toByteArray();
                String fullSha = JcsCanonicalizer.sha256Hex(fullBytes);
                if (!fullSha.equalsIgnoreCase(expectedSha) || !fullSha.equalsIgnoreCase(first.attachmentSha256)) {
                    throw new SQLException("Anhang-SHA-256 weicht vom Manifest ab für " + attId);
                }
                attachments.add(new ReassembledAttachment(attId, first.kind, first.mimeType, fullSha, fullBytes));
            }

            List<PulledAuditEvent> auditEvents = new ArrayList<PulledAuditEvent>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT event_id, order_id, device_id, occurred_at, entity_type, entity_id, field_name, old_value, new_value, reason "
                    + "FROM " + tbl("bridge_order_audit_events") + " WHERE order_id = ? ORDER BY occurred_at ASC")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Timestamp ts = rs.getTimestamp(4);
                        auditEvents.add(new PulledAuditEvent(
                                rs.getString(1), rs.getString(2), rs.getString(3),
                                ts == null ? Instant.EPOCH : ts.toInstant(),
                                rs.getString(5), rs.getString(6), rs.getString(7),
                                rs.getString(8), rs.getString(9), rs.getString(10)));
                    }
                }
            }

            return new PulledOrderBundle(orderId, status, assignedDevice, payloadJson, manifestJson,
                    manifestSha.trim(), Collections.unmodifiableList(attachments), Collections.unmodifiableList(auditEvents));
        }
    }

    public void markOrderAccepted(String orderId) throws SQLException {
        try (Connection c = openAdminConnection();
                PreparedStatement ps = c.prepareStatement(
                        "UPDATE " + tbl("bridge_orders")
                        + " SET status = 'uebernommen', accepted_at = ?, updated_at = ? WHERE order_id = ?")) {
            Timestamp now = Timestamp.from(Instant.now());
            ps.setTimestamp(1, now);
            ps.setTimestamp(2, now);
            ps.setString(3, orderId);
            ps.executeUpdate();
        }
    }

    /**
     * Permanently removes all order data, measurements, defects, signatures,
     * audit events, and photo chunks for {@code orderId} from the Remote-Bridge.
     */
    public boolean purgeOrder(String orderId) throws SQLException {
        try (Connection c = openAdminConnection()) {
            if (config.bridgeType == BridgeType.POSTGRES) {
                try (PreparedStatement ps = c.prepareStatement("SELECT pruef_bridge.bridge_purge_order(?)")) {
                    ps.setString(1, orderId);
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() && rs.getBoolean(1);
                    }
                }
            } else {
                try (CallableStatement cs = c.prepareCall("{CALL bridge_purge_order(?)}")) {
                    cs.setString(1, orderId);
                    boolean hasRs = cs.execute();
                    if (hasRs) {
                        try (ResultSet rs = cs.getResultSet()) {
                            return rs.next() && rs.getInt(1) > 0;
                        }
                    }
                    return true;
                }
            }
        }
    }

    /**
     * Checks whether any of the given order IDs still have unpurged data on the
     * Remote-Bridge. Throws {@link SQLException} if the bridge is unreachable so
     * callers (such as Fail-Closed {@code PrivacyContributor}) refuse deletion.
     */
    public boolean hasUnpurgedOrders(Collection<String> orderIds) throws SQLException {
        if (orderIds == null || orderIds.isEmpty()) {
            return false;
        }
        try (Connection c = openAdminConnection()) {
            StringBuilder placeholders = new StringBuilder();
            for (int i = 0; i < orderIds.size(); i++) {
                if (i > 0) {
                    placeholders.append(',');
                }
                placeholders.append('?');
            }
            String sql = "SELECT COUNT(*) FROM " + tbl("bridge_orders")
                    + " WHERE order_id IN (" + placeholders + ") AND status <> 'bridge_bereinigt'";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                int idx = 1;
                for (String id : orderIds) {
                    ps.setString(idx++, id);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && rs.getInt(1) > 0;
                }
            }
        }
    }

    private static String randomTokenBase64Url(int numBytes) {
        byte[] b = new byte[numBytes];
        RNG.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private record ChunkRow(String attachmentId, int chunkIndex, int totalChunks, String kind,
            String mimeType, String attachmentSha256, String chunkSha256, byte[] data) {
    }
}
