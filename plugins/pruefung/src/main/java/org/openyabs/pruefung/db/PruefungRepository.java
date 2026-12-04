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
package org.openyabs.pruefung.db;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.model.DomainModels.AttachmentRecord;
import org.openyabs.pruefung.model.DomainModels.AuditLogEntry;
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
import org.openyabs.pruefung.util.UuidV7;

/**
 * Direct-JDBC persistence repository for the local {@code pruef_*} System of
 * Record tables in openYabs. Enforces finalized protocol immutability and a
 * SHA-256 hash-chained audit log.
 */
public final class PruefungRepository {

    public static final String GENESIS_HASH = "0".repeat(64);
    private final Supplier<Connection> connectionSupplier;

    public PruefungRepository(Supplier<Connection> connectionSupplier) {
        this.connectionSupplier = Objects.requireNonNull(connectionSupplier, "connectionSupplier");
    }

    private Connection conn() {
        Connection c = connectionSupplier.get();
        if (c == null) {
            throw new IllegalStateException("Keine lokale openYabs-Datenbankverbindung");
        }
        return c;
    }

    // ---------------------------------------------------------------- Rule Packages

    public void insertRulePackage(RulePackageRecord rp) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_regelpaket (paket_uuid, paket_id, rules_version, katalog_version, "
                    + "vorgaenger_paket_id, titel, sha256, canonical_json, status, unverified_count, "
                    + "released_by, released_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, rp.paketUuid);
                ps.setString(2, rp.paketId);
                ps.setString(3, rp.rulesVersion);
                ps.setString(4, rp.katalogVersion);
                ps.setString(5, rp.vorgaengerPaketId);
                ps.setString(6, rp.titel);
                ps.setString(7, rp.sha256);
                ps.setString(8, rp.canonicalJson);
                ps.setString(9, rp.status);
                ps.setInt(10, rp.unverifiedCount);
                ps.setString(11, rp.releasedBy);
                setTs(ps, 12, rp.releasedAt);
                setTs(ps, 13, rp.createdAt == null ? Instant.now() : rp.createdAt);
                ps.executeUpdate();
            }
        }
    }

    public void releaseRulePackage(String paketUuid, String releasedBy, Instant releasedAt) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            RulePackageRecord existing = findRulePackage(paketUuid)
                    .orElseThrow(() -> new IllegalArgumentException("Regelpaket nicht gefunden: " + paketUuid));
            if ("freigegeben".equals(existing.status)) {
                throw new IllegalStateException("Regelpaket ist bereits freigegeben und unveränderlich");
            }
            if (existing.unverifiedCount > 0) {
                throw new IllegalStateException("Freigabe gesperrt: " + existing.unverifiedCount + " unverifizierte Nachweise");
            }
            boolean prev = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                try (PreparedStatement arch = c.prepareStatement(
                        "UPDATE pruef_regelpaket SET status = 'archiviert' WHERE status = 'freigegeben'")) {
                    arch.executeUpdate();
                }
                try (PreparedStatement rel = c.prepareStatement(
                        "UPDATE pruef_regelpaket SET status = 'freigegeben', released_by = ?, released_at = ? WHERE paket_uuid = ?")) {
                    rel.setString(1, releasedBy);
                    setTs(rel, 2, releasedAt == null ? Instant.now() : releasedAt);
                    rel.setString(3, paketUuid);
                    rel.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(prev);
            }
        }
    }

    public Optional<RulePackageRecord> findRulePackage(String paketUuid) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_regelpaket WHERE paket_uuid = ?")) {
                ps.setString(1, paketUuid);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapRulePackage(rs)) : Optional.empty();
                }
            }
        }
    }

    public Optional<RulePackageRecord> findActiveReleasedRulePackage() throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM pruef_regelpaket WHERE status = 'freigegeben' ORDER BY released_at DESC")) {
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapRulePackage(rs)) : Optional.empty();
                }
            }
        }
    }

    public List<RulePackageRecord> listRulePackages() throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<RulePackageRecord> out = new ArrayList<RulePackageRecord>();
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_regelpaket ORDER BY created_at DESC");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapRulePackage(rs));
                }
            }
            return out;
        }
    }

    // ---------------------------------------------------------------- Objects

    public void saveObject(InspectionObject obj) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            Instant now = Instant.now();
            if (obj.objektId == null || obj.objektId.isEmpty()) {
                obj.objektId = UuidV7.nextId();
            }
            if (obj.createdAt == null) {
                obj.createdAt = now;
            }
            obj.updatedAt = now;

            boolean exists = findObject(obj.objektId).isPresent();
            if (!exists) {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO pruef_objekt (objekt_id, yabs_contact_id, bezeichnung, standort_strasse, "
                        + "standort_plz, standort_ort, ansprechpartner_name, ansprechpartner_telefon, gebaeudetyp, "
                        + "netzsystem, nennspannung_gegen_erde, nennspannung_aussenleiter, netzfrequenz, "
                        + "errichtungsjahr, errichtungsjahr_geschaetzt, errichtungsnorm, hauptabsicherung_art, "
                        + "hauptabsicherung_nennstrom, notizen, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, obj.objektId);
                    ps.setInt(2, obj.yabsContactId);
                    ps.setString(3, obj.bezeichnung);
                    ps.setString(4, obj.standortStrasse);
                    ps.setString(5, obj.standortPlz);
                    ps.setString(6, obj.standortOrt);
                    ps.setString(7, obj.ansprechpartnerName);
                    ps.setString(8, obj.ansprechpartnerTelefon);
                    ps.setString(9, obj.gebaeudetyp);
                    ps.setString(10, obj.netzsystem);
                    setDouble(ps, 11, obj.nennspannungGegenErde);
                    setDouble(ps, 12, obj.nennspannungAussenleiter);
                    setDouble(ps, 13, obj.netzfrequenz);
                    setInt(ps, 14, obj.errichtungsjahr);
                    ps.setBoolean(15, obj.errichtungsjahrGeschaetzt);
                    ps.setString(16, obj.errichtungsnorm);
                    ps.setString(17, obj.hauptabsicherungArt);
                    setDouble(ps, 18, obj.hauptabsicherungNennstrom);
                    ps.setString(19, obj.notizen);
                    setTs(ps, 20, obj.createdAt);
                    setTs(ps, 21, obj.updatedAt);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE pruef_objekt SET yabs_contact_id=?, bezeichnung=?, standort_strasse=?, standort_plz=?, "
                        + "standort_ort=?, ansprechpartner_name=?, ansprechpartner_telefon=?, gebaeudetyp=?, netzsystem=?, "
                        + "nennspannung_gegen_erde=?, nennspannung_aussenleiter=?, netzfrequenz=?, errichtungsjahr=?, "
                        + "errichtungsjahr_geschaetzt=?, errichtungsnorm=?, hauptabsicherung_art=?, hauptabsicherung_nennstrom=?, "
                        + "notizen=?, updated_at=? WHERE objekt_id=?")) {
                    ps.setInt(1, obj.yabsContactId);
                    ps.setString(2, obj.bezeichnung);
                    ps.setString(3, obj.standortStrasse);
                    ps.setString(4, obj.standortPlz);
                    ps.setString(5, obj.standortOrt);
                    ps.setString(6, obj.ansprechpartnerName);
                    ps.setString(7, obj.ansprechpartnerTelefon);
                    ps.setString(8, obj.gebaeudetyp);
                    ps.setString(9, obj.netzsystem);
                    setDouble(ps, 10, obj.nennspannungGegenErde);
                    setDouble(ps, 11, obj.nennspannungAussenleiter);
                    setDouble(ps, 12, obj.netzfrequenz);
                    setInt(ps, 13, obj.errichtungsjahr);
                    ps.setBoolean(14, obj.errichtungsjahrGeschaetzt);
                    ps.setString(15, obj.errichtungsnorm);
                    ps.setString(16, obj.hauptabsicherungArt);
                    setDouble(ps, 17, obj.hauptabsicherungNennstrom);
                    ps.setString(18, obj.notizen);
                    setTs(ps, 19, obj.updatedAt);
                    ps.setString(20, obj.objektId);
                    ps.executeUpdate();
                }
            }
        }
    }

    public Optional<InspectionObject> findObject(String objektId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_objekt WHERE objekt_id = ?")) {
                ps.setString(1, objektId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapObject(rs)) : Optional.empty();
                }
            }
        }
    }

    public List<InspectionObject> listObjects() throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<InspectionObject> out = new ArrayList<InspectionObject>();
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_objekt ORDER BY bezeichnung ASC");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapObject(rs));
                }
            }
            return out;
        }
    }

    // ---------------------------------------------------------------- Measuring Instruments

    public void saveInstrument(MeasuringInstrument inst) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            if (inst.instrumentId == null || inst.instrumentId.isEmpty()) {
                inst.instrumentId = UuidV7.nextId();
            }
            inst.updatedAt = Instant.now();
            boolean exists = findInstrument(inst.instrumentId).isPresent();
            if (!exists) {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO pruef_messmittel (instrument_id, label, manufacturer, model, serial_number, "
                        + "calibration_valid_until, uncertainty_percent, is_default, active, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, inst.instrumentId);
                    ps.setString(2, inst.label);
                    ps.setString(3, inst.manufacturer);
                    ps.setString(4, inst.model);
                    ps.setString(5, inst.serialNumber);
                    setDate(ps, 6, inst.calibrationValidUntil);
                    setDouble(ps, 7, inst.uncertaintyPercent);
                    ps.setBoolean(8, inst.isDefault);
                    ps.setBoolean(9, inst.active);
                    setTs(ps, 10, inst.updatedAt);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE pruef_messmittel SET label=?, manufacturer=?, model=?, serial_number=?, "
                        + "calibration_valid_until=?, uncertainty_percent=?, is_default=?, active=?, updated_at=? "
                        + "WHERE instrument_id=?")) {
                    ps.setString(1, inst.label);
                    ps.setString(2, inst.manufacturer);
                    ps.setString(3, inst.model);
                    ps.setString(4, inst.serialNumber);
                    setDate(ps, 5, inst.calibrationValidUntil);
                    setDouble(ps, 6, inst.uncertaintyPercent);
                    ps.setBoolean(7, inst.isDefault);
                    ps.setBoolean(8, inst.active);
                    setTs(ps, 9, inst.updatedAt);
                    ps.setString(10, inst.instrumentId);
                    ps.executeUpdate();
                }
            }
        }
    }

    public Optional<MeasuringInstrument> findInstrument(String id) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_messmittel WHERE instrument_id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapInstrument(rs)) : Optional.empty();
                }
            }
        }
    }

    public List<MeasuringInstrument> listInstruments(boolean activeOnly) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<MeasuringInstrument> out = new ArrayList<MeasuringInstrument>();
            String sql = activeOnly
                    ? "SELECT * FROM pruef_messmittel WHERE active = TRUE ORDER BY label ASC"
                    : "SELECT * FROM pruef_messmittel ORDER BY label ASC";
            try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapInstrument(rs));
                }
            }
            return out;
        }
    }

    // ---------------------------------------------------------------- Tablets

    public void saveTablet(TabletRecord t) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            if (t.createdAt == null) {
                t.createdAt = Instant.now();
            }
            boolean exists;
            try (PreparedStatement chk = c.prepareStatement("SELECT 1 FROM pruef_tablet WHERE device_id = ?")) {
                chk.setString(1, t.deviceId);
                try (ResultSet rs = chk.executeQuery()) {
                    exists = rs.next();
                }
            }
            if (!exists) {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO pruef_tablet (device_id, label, auth_mode, db_login, status, "
                        + "setup_expires_at, activated_at, revoked_at, last_seen_at, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, t.deviceId);
                    ps.setString(2, t.label);
                    ps.setString(3, t.authMode);
                    ps.setString(4, t.dbLogin);
                    ps.setString(5, t.status);
                    setTs(ps, 6, t.setupExpiresAt);
                    setTs(ps, 7, t.activatedAt);
                    setTs(ps, 8, t.revokedAt);
                    setTs(ps, 9, t.lastSeenAt);
                    setTs(ps, 10, t.createdAt);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE pruef_tablet SET label=?, status=?, activated_at=?, revoked_at=?, last_seen_at=? WHERE device_id=?")) {
                    ps.setString(1, t.label);
                    ps.setString(2, t.status);
                    setTs(ps, 3, t.activatedAt);
                    setTs(ps, 4, t.revokedAt);
                    setTs(ps, 5, t.lastSeenAt);
                    ps.setString(6, t.deviceId);
                    ps.executeUpdate();
                }
            }
        }
    }

    public List<TabletRecord> listTablets() throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<TabletRecord> out = new ArrayList<TabletRecord>();
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_tablet ORDER BY created_at DESC");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TabletRecord t = new TabletRecord();
                    t.deviceId = rs.getString("device_id");
                    t.label = rs.getString("label");
                    t.authMode = rs.getString("auth_mode");
                    t.dbLogin = rs.getString("db_login");
                    t.status = rs.getString("status");
                    t.setupExpiresAt = getTs(rs, "setup_expires_at");
                    t.activatedAt = getTs(rs, "activated_at");
                    t.revokedAt = getTs(rs, "revoked_at");
                    t.lastSeenAt = getTs(rs, "last_seen_at");
                    t.createdAt = getTs(rs, "created_at");
                    out.add(t);
                }
            }
            return out;
        }
    }

    // ---------------------------------------------------------------- Orders & Immutability

    public void saveOrder(InspectionOrder ord) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            Instant now = Instant.now();
            if (ord.orderId == null || ord.orderId.isEmpty()) {
                ord.orderId = UuidV7.nextId();
            }
            Optional<InspectionOrder> existingOpt = findOrder(ord.orderId);
            if (existingOpt.isPresent()) {
                InspectionOrder existing = existingOpt.get();
                if (existing.status.isImmutable()) {
                    // Only allow FINAL -> BRIDGE_BEREINIGT purge transition!
                    boolean allowedPurgeTransition = existing.status == OrderStatus.FINAL
                            && ord.status == OrderStatus.BRIDGE_BEREINIGT;
                    if (!allowedPurgeTransition) {
                        throw new IllegalStateException(
                                "Finalisiertes Protokoll " + existing.protokollnummer
                                + " (" + existing.orderId + ") ist unveränderlich. Bitte eine neue Version (v"
                                + (existing.versionNr + 1) + ") oder ein Nachprüfungsprotokoll anlegen.");
                    }
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE pruef_auftrag SET status = ?, bridge_purged_at = ?, updated_at = ? WHERE order_id = ?")) {
                        ps.setString(1, OrderStatus.BRIDGE_BEREINIGT.dbValue);
                        setTs(ps, 2, ord.bridgePurgedAt == null ? now : ord.bridgePurgedAt);
                        setTs(ps, 3, now);
                        ps.setString(4, ord.orderId);
                        ps.executeUpdate();
                    }
                    return;
                }

                ord.updatedAt = now;
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE pruef_auftrag SET yabs_item_id=?, protokollnummer=?, status=?, assigned_device_id=?, "
                        + "pruefbeginn=?, pruefende=?, stammdaten_snapshot_json=?, rollen_json=?, pflichtabfrage_json=?, "
                        + "ausschluesse_json=?, bewertung_json=?, empfohlene_frist_monate=?, frist_begruendung=?, "
                        + "gesamtergebnis=?, gesamtergebnis_bestaetigt=?, kalibrierung_ausnahme_grund=?, "
                        + "pdf_archive_id=?, gefahrenhinweis_archive_id=?, snapshot_archive_id=?, snapshot_sha256=?, "
                        + "bridge_purged_at=?, finalized_at=?, finalized_by=?, updated_at=? WHERE order_id=?")) {
                    setInt(ps, 1, ord.yabsItemId);
                    ps.setString(2, ord.protokollnummer);
                    ps.setString(3, ord.status.dbValue);
                    ps.setString(4, ord.assignedDeviceId);
                    setDate(ps, 5, ord.pruefbeginn);
                    setDate(ps, 6, ord.pruefende);
                    ps.setString(7, ord.stammdatenSnapshotJson);
                    ps.setString(8, ord.rollenJson);
                    ps.setString(9, ord.pflichtabfrageJson);
                    ps.setString(10, ord.ausschluesseJson);
                    ps.setString(11, ord.bewertungJson);
                    setInt(ps, 12, ord.empfohleneFristMonate);
                    ps.setString(13, ord.fristBegruendung);
                    ps.setString(14, ord.gesamtergebnis);
                    ps.setBoolean(15, ord.gesamtergebnisBestaetigt);
                    ps.setString(16, ord.kalibrierungAusnahmeGrund);
                    ps.setString(17, ord.pdfArchiveId);
                    ps.setString(18, ord.gefahrenhinweisArchiveId);
                    ps.setString(19, ord.snapshotArchiveId);
                    ps.setString(20, ord.snapshotSha256);
                    setTs(ps, 21, ord.bridgePurgedAt);
                    setTs(ps, 22, ord.finalizedAt);
                    ps.setString(23, ord.finalizedBy);
                    setTs(ps, 24, ord.updatedAt);
                    ps.setString(25, ord.orderId);
                    ps.executeUpdate();
                }
            } else {
                ord.createdAt = ord.createdAt == null ? now : ord.createdAt;
                ord.updatedAt = now;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO pruef_auftrag (order_id, objekt_id, yabs_contact_id, yabs_item_id, "
                        + "vorprotokoll_id, hauptprotokoll_id, protokoll_typ, version_nr, version_grund, "
                        + "protokollnummer, paket_uuid, rechtsrahmen_id, status, erfassungsmodus, assigned_device_id, "
                        + "pruefbeginn, pruefende, stammdaten_snapshot_json, rollen_json, pflichtabfrage_json, "
                        + "ausschluesse_json, bewertung_json, empfohlene_frist_monate, frist_begruendung, "
                        + "gesamtergebnis, gesamtergebnis_bestaetigt, kalibrierung_ausnahme_grund, "
                        + "pdf_archive_id, gefahrenhinweis_archive_id, snapshot_archive_id, snapshot_sha256, "
                        + "bridge_purged_at, finalized_at, finalized_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, ord.orderId);
                    ps.setString(2, ord.objektId);
                    ps.setInt(3, ord.yabsContactId);
                    setInt(ps, 4, ord.yabsItemId);
                    ps.setString(5, ord.vorprotokollId);
                    ps.setString(6, ord.hauptprotokollId);
                    ps.setString(7, ord.protokollTyp.dbValue);
                    ps.setInt(8, ord.versionNr);
                    ps.setString(9, ord.versionGrund);
                    ps.setString(10, ord.protokollnummer);
                    ps.setString(11, ord.paketUuid);
                    ps.setString(12, ord.rechtsrahmenId);
                    ps.setString(13, ord.status.dbValue);
                    ps.setString(14, ord.erfassungsmodus.dbValue);
                    ps.setString(15, ord.assignedDeviceId);
                    setDate(ps, 16, ord.pruefbeginn);
                    setDate(ps, 17, ord.pruefende);
                    ps.setString(18, ord.stammdatenSnapshotJson);
                    ps.setString(19, ord.rollenJson);
                    ps.setString(20, ord.pflichtabfrageJson);
                    ps.setString(21, ord.ausschluesseJson);
                    ps.setString(22, ord.bewertungJson);
                    setInt(ps, 23, ord.empfohleneFristMonate);
                    ps.setString(24, ord.fristBegruendung);
                    ps.setString(25, ord.gesamtergebnis);
                    ps.setBoolean(26, ord.gesamtergebnisBestaetigt);
                    ps.setString(27, ord.kalibrierungAusnahmeGrund);
                    ps.setString(28, ord.pdfArchiveId);
                    ps.setString(29, ord.gefahrenhinweisArchiveId);
                    ps.setString(30, ord.snapshotArchiveId);
                    ps.setString(31, ord.snapshotSha256);
                    setTs(ps, 32, ord.bridgePurgedAt);
                    setTs(ps, 33, ord.finalizedAt);
                    ps.setString(34, ord.finalizedBy);
                    setTs(ps, 35, ord.createdAt);
                    setTs(ps, 36, ord.updatedAt);
                    ps.executeUpdate();
                }
            }
        }
    }

    public Optional<InspectionOrder> findOrder(String orderId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_auftrag WHERE order_id = ?")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapOrder(rs)) : Optional.empty();
                }
            }
        }
    }

    public List<InspectionOrder> listOrders() throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<InspectionOrder> out = new ArrayList<InspectionOrder>();
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_auftrag ORDER BY created_at DESC");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapOrder(rs));
                }
            }
            return out;
        }
    }

    public List<InspectionOrder> listOrdersByContact(int yabsContactId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<InspectionOrder> out = new ArrayList<InspectionOrder>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM pruef_auftrag WHERE yabs_contact_id = ? ORDER BY created_at DESC")) {
                ps.setInt(1, yabsContactId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapOrder(rs));
                    }
                }
            }
            return out;
        }
    }

    public Optional<InspectionOrder> findFinalizedOrderByItemId(int yabsItemId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM pruef_auftrag WHERE yabs_item_id = ? AND status IN ('final', 'bridge_bereinigt') ORDER BY finalized_at DESC")) {
                ps.setInt(1, yabsItemId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapOrder(rs)) : Optional.empty();
                }
            }
        }
    }

    private void assertOrderMutable(String orderId) throws SQLException {
        InspectionOrder ord = findOrder(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Auftrag nicht gefunden: " + orderId));
        if (ord.status.isImmutable()) {
            throw new IllegalStateException("Auftrag " + orderId + " ist finalisiert und unveränderlich");
        }
    }

    // ---------------------------------------------------------------- Child entities

    public void saveNode(PlantNodeRecord n) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            assertOrderMutable(n.orderId);
            if (n.nodeId == null || n.nodeId.isEmpty()) {
                n.nodeId = UuidV7.nextId();
            }
            boolean exists;
            try (PreparedStatement chk = c.prepareStatement("SELECT 1 FROM pruef_knoten WHERE node_id = ?")) {
                chk.setString(1, n.nodeId);
                try (ResultSet rs = chk.executeQuery()) {
                    exists = rs.next();
                }
            }
            if (!exists) {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO pruef_knoten (node_id, order_id, parent_node_id, sort_order, ebene, "
                        + "bezeichnung, nummer, ist_rcbo, ausgeschlossen, ausschluss_grund, zurueckgestellt, "
                        + "zurueckgestellt_notiz, daten_json, vorjahr_json, bewertung_json) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, n.nodeId);
                    ps.setString(2, n.orderId);
                    ps.setString(3, n.parentNodeId);
                    ps.setInt(4, n.sortOrder);
                    ps.setString(5, n.ebene);
                    ps.setString(6, n.bezeichnung);
                    ps.setString(7, n.nummer);
                    ps.setBoolean(8, n.istRcbo);
                    ps.setBoolean(9, n.ausgeschlossen);
                    ps.setString(10, n.ausschlussGrund);
                    ps.setBoolean(11, n.zurueckgestellt);
                    ps.setString(12, n.zurueckgestelltNotiz);
                    ps.setString(13, n.datenJson);
                    ps.setString(14, n.vorjahrJson);
                    ps.setString(15, n.bewertungJson);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE pruef_knoten SET parent_node_id=?, sort_order=?, ebene=?, bezeichnung=?, nummer=?, "
                        + "ist_rcbo=?, ausgeschlossen=?, ausschluss_grund=?, zurueckgestellt=?, zurueckgestellt_notiz=?, "
                        + "daten_json=?, vorjahr_json=?, bewertung_json=? WHERE node_id=?")) {
                    ps.setString(1, n.parentNodeId);
                    ps.setInt(2, n.sortOrder);
                    ps.setString(3, n.ebene);
                    ps.setString(4, n.bezeichnung);
                    ps.setString(5, n.nummer);
                    ps.setBoolean(6, n.istRcbo);
                    ps.setBoolean(7, n.ausgeschlossen);
                    ps.setString(8, n.ausschlussGrund);
                    ps.setBoolean(9, n.zurueckgestellt);
                    ps.setString(10, n.zurueckgestelltNotiz);
                    ps.setString(11, n.datenJson);
                    ps.setString(12, n.vorjahrJson);
                    ps.setString(13, n.bewertungJson);
                    ps.setString(14, n.nodeId);
                    ps.executeUpdate();
                }
            }
        }
    }

    public void savePaPoint(PaPointRecord p) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            assertOrderMutable(p.orderId);
            if (p.pointId == null || p.pointId.isEmpty()) {
                p.pointId = UuidV7.nextId();
            }
            try (PreparedStatement del = c.prepareStatement("DELETE FROM pruef_pa_messpunkt WHERE point_id = ?")) {
                del.setString(1, p.pointId);
                del.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_pa_messpunkt (point_id, order_id, node_id, art, bezeichnung, "
                    + "messwert_ohm, qualifikator, instrument_id, status, notiz) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, p.pointId);
                ps.setString(2, p.orderId);
                ps.setString(3, p.nodeId);
                ps.setString(4, p.art);
                ps.setString(5, p.bezeichnung);
                setDouble(ps, 6, p.messwertOhm);
                ps.setString(7, p.qualifikator == null ? "=" : p.qualifikator);
                ps.setString(8, p.instrumentId);
                ps.setString(9, p.status);
                ps.setString(10, p.notiz);
                ps.executeUpdate();
            }
        }
    }

    public void saveChecklistAnswer(ChecklistAnswerRecord a) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            assertOrderMutable(a.orderId);
            if (a.answerId == null || a.answerId.isEmpty()) {
                a.answerId = UuidV7.nextId();
            }
            a.updatedAt = Instant.now();
            try (PreparedStatement del = c.prepareStatement("DELETE FROM pruef_checkliste_antwort WHERE answer_id = ?")) {
                del.setString(1, a.answerId);
                del.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_checkliste_antwort (answer_id, order_id, node_id, checkliste_id, punkt_id, "
                    + "status, begruendung, bemerkung, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, a.answerId);
                ps.setString(2, a.orderId);
                ps.setString(3, a.nodeId);
                ps.setString(4, a.checklisteId);
                ps.setString(5, a.punktId);
                ps.setString(6, a.status);
                ps.setString(7, a.begruendung);
                ps.setString(8, a.bemerkung);
                setTs(ps, 9, a.updatedAt);
                ps.executeUpdate();
            }
        }
    }

    public void saveDefect(DefectRecord d) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            assertOrderMutable(d.orderId);
            if (d.defectId == null || d.defectId.isEmpty()) {
                d.defectId = UuidV7.nextId();
            }
            if (d.createdAt == null) {
                d.createdAt = Instant.now();
            }
            try (PreparedStatement del = c.prepareStatement("DELETE FROM pruef_mangel WHERE defect_id = ?")) {
                del.setString(1, d.defectId);
                del.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_mangel (defect_id, order_id, node_id, checkliste_punkt_id, vorprotokoll_defect_id, "
                    + "altmangel_status, titel, beschreibung, ort_text, klasse_vorschlag_tablet, klasse_final, "
                    + "abweichung_begruendung, erzeugt_gefahrenhinweis, gefahrenhinweis_json, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, d.defectId);
                ps.setString(2, d.orderId);
                ps.setString(3, d.nodeId);
                ps.setString(4, d.checklistePunktId);
                ps.setString(5, d.vorprotokollDefectId);
                ps.setString(6, d.altmangelStatus);
                ps.setString(7, d.titel);
                ps.setString(8, d.beschreibung);
                ps.setString(9, d.ortText);
                ps.setString(10, d.klasseVorschlagTablet);
                ps.setString(11, d.klasseFinal);
                ps.setString(12, d.abweichungBegruendung);
                ps.setBoolean(13, d.erzeugtGefahrenhinweis);
                ps.setString(14, d.gefahrenhinweisJson);
                setTs(ps, 15, d.createdAt);
                ps.executeUpdate();
            }
        }
    }

    public void saveAttachment(AttachmentRecord att) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            assertOrderMutable(att.orderId);
            if (att.attachmentId == null || att.attachmentId.isEmpty()) {
                att.attachmentId = UuidV7.nextId();
            }
            if (att.createdAt == null) {
                att.createdAt = Instant.now();
            }
            try (PreparedStatement del = c.prepareStatement("DELETE FROM pruef_anhang WHERE attachment_id = ?")) {
                del.setString(1, att.attachmentId);
                del.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_anhang (attachment_id, order_id, node_id, defect_id, checkliste_punkt_id, "
                    + "kind, mime_type, sha256, archive_id, meta_json, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, att.attachmentId);
                ps.setString(2, att.orderId);
                ps.setString(3, att.nodeId);
                ps.setString(4, att.defectId);
                ps.setString(5, att.checklistePunktId);
                ps.setString(6, att.kind);
                ps.setString(7, att.mimeType);
                ps.setString(8, att.sha256);
                ps.setString(9, att.archiveId);
                ps.setString(10, att.metaJson);
                setTs(ps, 11, att.createdAt);
                ps.executeUpdate();
            }
        }
    }

    public void saveSignature(SignatureRecord sig) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            assertOrderMutable(sig.orderId);
            if (sig.signatureId == null || sig.signatureId.isEmpty()) {
                sig.signatureId = UuidV7.nextId();
            }
            try (PreparedStatement del = c.prepareStatement("DELETE FROM pruef_unterschrift WHERE signature_id = ?")) {
                del.setString(1, sig.signatureId);
                del.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_unterschrift (signature_id, order_id, rolle, signer_name, signed_at, ort, "
                    + "abwesend_oder_verweigert, grund, content_sha256, attachment_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, sig.signatureId);
                ps.setString(2, sig.orderId);
                ps.setString(3, sig.rolle);
                ps.setString(4, sig.signerName);
                setTs(ps, 5, sig.signedAt);
                ps.setString(6, sig.ort);
                ps.setBoolean(7, sig.abwesendOderVerweigert);
                ps.setString(8, sig.grund);
                ps.setString(9, sig.contentSha256);
                ps.setString(10, sig.attachmentId);
                ps.executeUpdate();
            }
        }
    }

    public OrderAggregate loadAggregate(String orderId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            OrderAggregate agg = new OrderAggregate();
            agg.order = findOrder(orderId)
                    .orElseThrow(() -> new IllegalArgumentException("Auftrag nicht gefunden: " + orderId));
            agg.object = findObject(agg.order.objektId).orElse(null);
            agg.rulePackage = agg.order.paketUuid == null
                    ? null : findRulePackage(agg.order.paketUuid).orElse(null);

            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM pruef_knoten WHERE order_id = ? ORDER BY sort_order ASC, node_id ASC")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        PlantNodeRecord n = new PlantNodeRecord();
                        n.nodeId = rs.getString("node_id");
                        n.orderId = rs.getString("order_id");
                        n.parentNodeId = rs.getString("parent_node_id");
                        n.sortOrder = rs.getInt("sort_order");
                        n.ebene = rs.getString("ebene");
                        n.bezeichnung = rs.getString("bezeichnung");
                        n.nummer = rs.getString("nummer");
                        n.istRcbo = rs.getBoolean("ist_rcbo");
                        n.ausgeschlossen = rs.getBoolean("ausgeschlossen");
                        n.ausschlussGrund = rs.getString("ausschluss_grund");
                        n.zurueckgestellt = rs.getBoolean("zurueckgestellt");
                        n.zurueckgestelltNotiz = rs.getString("zurueckgestellt_notiz");
                        n.datenJson = rs.getString("daten_json");
                        n.vorjahrJson = rs.getString("vorjahr_json");
                        n.bewertungJson = rs.getString("bewertung_json");
                        agg.nodes.add(n);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_pa_messpunkt WHERE order_id = ?")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        PaPointRecord p = new PaPointRecord();
                        p.pointId = rs.getString("point_id");
                        p.orderId = rs.getString("order_id");
                        p.nodeId = rs.getString("node_id");
                        p.art = rs.getString("art");
                        p.bezeichnung = rs.getString("bezeichnung");
                        p.messwertOhm = getDouble(rs, "messwert_ohm");
                        p.qualifikator = rs.getString("qualifikator");
                        p.instrumentId = rs.getString("instrument_id");
                        p.status = rs.getString("status");
                        p.notiz = rs.getString("notiz");
                        agg.paPoints.add(p);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_checkliste_antwort WHERE order_id = ?")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ChecklistAnswerRecord a = new ChecklistAnswerRecord();
                        a.answerId = rs.getString("answer_id");
                        a.orderId = rs.getString("order_id");
                        a.nodeId = rs.getString("node_id");
                        a.checklisteId = rs.getString("checkliste_id");
                        a.punktId = rs.getString("punkt_id");
                        a.status = rs.getString("status");
                        a.begruendung = rs.getString("begruendung");
                        a.bemerkung = rs.getString("bemerkung");
                        a.updatedAt = getTs(rs, "updated_at");
                        agg.checklistAnswers.add(a);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_mangel WHERE order_id = ? ORDER BY created_at ASC")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        DefectRecord d = new DefectRecord();
                        d.defectId = rs.getString("defect_id");
                        d.orderId = rs.getString("order_id");
                        d.nodeId = rs.getString("node_id");
                        d.checklistePunktId = rs.getString("checkliste_punkt_id");
                        d.vorprotokollDefectId = rs.getString("vorprotokoll_defect_id");
                        d.altmangelStatus = rs.getString("altmangel_status");
                        d.titel = rs.getString("titel");
                        d.beschreibung = rs.getString("beschreibung");
                        d.ortText = rs.getString("ort_text");
                        d.klasseVorschlagTablet = rs.getString("klasse_vorschlag_tablet");
                        d.klasseFinal = rs.getString("klasse_final");
                        d.abweichungBegruendung = rs.getString("abweichung_begruendung");
                        d.erzeugtGefahrenhinweis = rs.getBoolean("erzeugt_gefahrenhinweis");
                        d.gefahrenhinweisJson = rs.getString("gefahrenhinweis_json");
                        d.createdAt = getTs(rs, "created_at");
                        agg.defects.add(d);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_anhang WHERE order_id = ? ORDER BY created_at ASC")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        AttachmentRecord a = new AttachmentRecord();
                        a.attachmentId = rs.getString("attachment_id");
                        a.orderId = rs.getString("order_id");
                        a.nodeId = rs.getString("node_id");
                        a.defectId = rs.getString("defect_id");
                        a.checklistePunktId = rs.getString("checkliste_punkt_id");
                        a.kind = rs.getString("kind");
                        a.mimeType = rs.getString("mime_type");
                        a.sha256 = rs.getString("sha256").trim();
                        a.archiveId = rs.getString("archive_id");
                        a.metaJson = rs.getString("meta_json");
                        a.createdAt = getTs(rs, "created_at");
                        agg.attachments.add(a);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_unterschrift WHERE order_id = ?")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        SignatureRecord s = new SignatureRecord();
                        s.signatureId = rs.getString("signature_id");
                        s.orderId = rs.getString("order_id");
                        s.rolle = rs.getString("rolle");
                        s.signerName = rs.getString("signer_name");
                        s.signedAt = getTs(rs, "signed_at");
                        s.ort = rs.getString("ort");
                        s.abwesendOderVerweigert = rs.getBoolean("abwesend_oder_verweigert");
                        s.grund = rs.getString("grund");
                        s.contentSha256 = rs.getString("content_sha256");
                        s.attachmentId = rs.getString("attachment_id");
                        agg.signatures.add(s);
                    }
                }
            }
            for (MeasuringInstrument inst : listInstruments(false)) {
                agg.instrumentsById.put(inst.instrumentId, inst);
            }
            return agg;
        }
    }

    // ---------------------------------------------------------------- Protocol Numbers

    /**
     * Atomically allocates the next locally unique protocol number in the
     * format {@code [PRÄFIX]-[JAHR]-[LAUFNUMMER]} (e.g. {@code PR-2026-0001}).
     */
    public String allocateProtocolNumber(String prefix, int year) throws SQLException {
        String cleanPrefix = (prefix == null || prefix.trim().isEmpty()) ? "PR" : prefix.trim().toUpperCase();
        Connection c = conn();
        synchronized (c) {
            boolean prev = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                int next;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT last_number FROM pruef_nummernkreis WHERE prefix = ? AND jahr = ?")) {
                    ps.setString(1, cleanPrefix);
                    ps.setInt(2, year);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            next = rs.getInt(1) + 1;
                            try (PreparedStatement up = c.prepareStatement(
                                    "UPDATE pruef_nummernkreis SET last_number = ? WHERE prefix = ? AND jahr = ?")) {
                                up.setInt(1, next);
                                up.setString(2, cleanPrefix);
                                up.setInt(3, year);
                                up.executeUpdate();
                            }
                        } else {
                            next = 1;
                            try (PreparedStatement ins = c.prepareStatement(
                                    "INSERT INTO pruef_nummernkreis (prefix, jahr, last_number) VALUES (?, ?, ?)")) {
                                ins.setString(1, cleanPrefix);
                                ins.setInt(2, year);
                                ins.setInt(3, next);
                                ins.executeUpdate();
                            }
                        }
                    }
                }
                c.commit();
                return String.format("%s-%04d-%04d", cleanPrefix, year, next);
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(prev);
            }
        }
    }

    // ---------------------------------------------------------------- Hash-Chained Audit Log

    public AuditLogEntry appendAudit(String orderId, String source, String actor, Instant occurredAt,
            String entityType, String entityId, String action, String fieldName,
            String oldValue, String newValue, String reason) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            long prevSeq = 0;
            String prevHash = GENESIS_HASH;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT chain_seq, row_hash FROM pruef_audit_log ORDER BY chain_seq DESC");
                    ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    prevSeq = rs.getLong(1);
                    prevHash = rs.getString(2).trim();
                }
            }
            AuditLogEntry e = new AuditLogEntry();
            e.auditId = UuidV7.nextId();
            e.chainSeq = prevSeq + 1;
            e.orderId = orderId;
            e.source = source;
            e.actor = actor == null ? "system" : actor;
            e.occurredAt = occurredAt == null ? Instant.now() : occurredAt;
            e.entityType = entityType;
            e.entityId = entityId;
            e.action = action;
            e.fieldName = fieldName;
            e.oldValue = oldValue;
            e.newValue = newValue;
            e.reason = reason;
            e.prevHash = prevHash;
            e.rowHash = computeAuditHash(e);

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pruef_audit_log (audit_id, chain_seq, order_id, source, actor, occurred_at, "
                    + "entity_type, entity_id, action, field_name, old_value, new_value, reason, prev_hash, row_hash) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, e.auditId);
                ps.setLong(2, e.chainSeq);
                ps.setString(3, e.orderId);
                ps.setString(4, e.source);
                ps.setString(5, e.actor);
                setTs(ps, 6, e.occurredAt);
                ps.setString(7, e.entityType);
                ps.setString(8, e.entityId);
                ps.setString(9, e.action);
                ps.setString(10, e.fieldName);
                ps.setString(11, e.oldValue);
                ps.setString(12, e.newValue);
                ps.setString(13, e.reason);
                ps.setString(14, e.prevHash);
                ps.setString(15, e.rowHash);
                ps.executeUpdate();
            }
            return e;
        }
    }

    public List<AuditLogEntry> listAuditForOrder(String orderId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<AuditLogEntry> out = new ArrayList<AuditLogEntry>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM pruef_audit_log WHERE order_id = ? ORDER BY chain_seq ASC")) {
                ps.setString(1, orderId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapAudit(rs));
                    }
                }
            }
            return out;
        }
    }

    public boolean verifyAuditChain() throws SQLException {
        Connection c = conn();
        synchronized (c) {
            String expectedPrev = GENESIS_HASH;
            long expectedSeq = 1;
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM pruef_audit_log ORDER BY chain_seq ASC");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    AuditLogEntry e = mapAudit(rs);
                    if (e.chainSeq != expectedSeq || !expectedPrev.equals(e.prevHash)) {
                        return false;
                    }
                    if (!computeAuditHash(e).equals(e.rowHash)) {
                        return false;
                    }
                    expectedPrev = e.rowHash;
                    expectedSeq++;
                }
            }
            return true;
        }
    }

    /**
     * Deletes all local pruef_* records belonging to a contact after GDPR
     * retention expiry and verified bridge cleanup.
     */
    public void deleteContactData(int yabsContactId) throws SQLException {
        Connection c = conn();
        synchronized (c) {
            List<InspectionOrder> orders = listOrdersByContact(yabsContactId);
            boolean prev = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                for (InspectionOrder o : orders) {
                    for (String t : new String[]{
                        "pruef_knoten", "pruef_pa_messpunkt", "pruef_checkliste_antwort",
                        "pruef_mangel", "pruef_anhang", "pruef_unterschrift", "pruef_auftrag"
                    }) {
                        try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + t + " WHERE order_id = ?")) {
                            ps.setString(1, o.orderId);
                            ps.executeUpdate();
                        }
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM pruef_objekt WHERE yabs_contact_id = ?")) {
                    ps.setInt(1, yabsContactId);
                    ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(prev);
            }
        }
    }

    private static String computeAuditHash(AuditLogEntry e) {
        String canonical = e.chainSeq + "|" + safe(e.auditId) + "|" + safe(e.orderId) + "|"
                + safe(e.source) + "|" + safe(e.actor) + "|" + (e.occurredAt == null ? 0L : e.occurredAt.toEpochMilli()) + "|"
                + safe(e.entityType) + "|" + safe(e.entityId) + "|" + safe(e.action) + "|"
                + safe(e.fieldName) + "|" + safe(e.oldValue) + "|" + safe(e.newValue) + "|"
                + safe(e.reason) + "|" + safe(e.prevHash);
        return JcsCanonicalizer.sha256Hex(canonical.getBytes(StandardCharsets.UTF_8));
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ---------------------------------------------------------------- Mapping helpers

    private static RulePackageRecord mapRulePackage(ResultSet rs) throws SQLException {
        RulePackageRecord r = new RulePackageRecord();
        r.paketUuid = rs.getString("paket_uuid");
        r.paketId = rs.getString("paket_id");
        r.rulesVersion = rs.getString("rules_version");
        r.katalogVersion = rs.getString("katalog_version");
        r.vorgaengerPaketId = rs.getString("vorgaenger_paket_id");
        r.titel = rs.getString("titel");
        r.sha256 = rs.getString("sha256").trim();
        r.canonicalJson = rs.getString("canonical_json");
        r.status = rs.getString("status");
        r.unverifiedCount = rs.getInt("unverified_count");
        r.releasedBy = rs.getString("released_by");
        r.releasedAt = getTs(rs, "released_at");
        r.createdAt = getTs(rs, "created_at");
        return r;
    }

    private static InspectionObject mapObject(ResultSet rs) throws SQLException {
        InspectionObject o = new InspectionObject();
        o.objektId = rs.getString("objekt_id");
        o.yabsContactId = rs.getInt("yabs_contact_id");
        o.bezeichnung = rs.getString("bezeichnung");
        o.standortStrasse = rs.getString("standort_strasse");
        o.standortPlz = rs.getString("standort_plz");
        o.standortOrt = rs.getString("standort_ort");
        o.ansprechpartnerName = rs.getString("ansprechpartner_name");
        o.ansprechpartnerTelefon = rs.getString("ansprechpartner_telefon");
        o.gebaeudetyp = rs.getString("gebaeudetyp");
        o.netzsystem = rs.getString("netzsystem");
        o.nennspannungGegenErde = getDouble(rs, "nennspannung_gegen_erde");
        o.nennspannungAussenleiter = getDouble(rs, "nennspannung_aussenleiter");
        o.netzfrequenz = getDouble(rs, "netzfrequenz");
        o.errichtungsjahr = getInt(rs, "errichtungsjahr");
        o.errichtungsjahrGeschaetzt = rs.getBoolean("errichtungsjahr_geschaetzt");
        o.errichtungsnorm = rs.getString("errichtungsnorm");
        o.hauptabsicherungArt = rs.getString("hauptabsicherung_art");
        o.hauptabsicherungNennstrom = getDouble(rs, "hauptabsicherung_nennstrom");
        o.notizen = rs.getString("notizen");
        o.createdAt = getTs(rs, "created_at");
        o.updatedAt = getTs(rs, "updated_at");
        return o;
    }

    private static MeasuringInstrument mapInstrument(ResultSet rs) throws SQLException {
        MeasuringInstrument i = new MeasuringInstrument();
        i.instrumentId = rs.getString("instrument_id");
        i.label = rs.getString("label");
        i.manufacturer = rs.getString("manufacturer");
        i.model = rs.getString("model");
        i.serialNumber = rs.getString("serial_number");
        Date d = rs.getDate("calibration_valid_until");
        i.calibrationValidUntil = d == null ? null : d.toLocalDate();
        i.uncertaintyPercent = getDouble(rs, "uncertainty_percent");
        i.isDefault = rs.getBoolean("is_default");
        i.active = rs.getBoolean("active");
        i.updatedAt = getTs(rs, "updated_at");
        return i;
    }

    private static InspectionOrder mapOrder(ResultSet rs) throws SQLException {
        InspectionOrder o = new InspectionOrder();
        o.orderId = rs.getString("order_id");
        o.objektId = rs.getString("objekt_id");
        o.yabsContactId = rs.getInt("yabs_contact_id");
        o.yabsItemId = getInt(rs, "yabs_item_id");
        o.vorprotokollId = rs.getString("vorprotokoll_id");
        o.hauptprotokollId = rs.getString("hauptprotokoll_id");
        o.protokollTyp = ProtocolType.fromDb(rs.getString("protokoll_typ"));
        o.versionNr = rs.getInt("version_nr");
        o.versionGrund = rs.getString("version_grund");
        o.protokollnummer = rs.getString("protokollnummer");
        o.paketUuid = rs.getString("paket_uuid");
        o.rechtsrahmenId = rs.getString("rechtsrahmen_id");
        o.status = OrderStatus.fromDb(rs.getString("status"));
        o.erfassungsmodus = CaptureMode.fromDb(rs.getString("erfassungsmodus"));
        o.assignedDeviceId = rs.getString("assigned_device_id");
        o.pruefbeginn = getDate(rs, "pruefbeginn");
        o.pruefende = getDate(rs, "pruefende");
        o.stammdatenSnapshotJson = rs.getString("stammdaten_snapshot_json");
        o.rollenJson = rs.getString("rollen_json");
        o.pflichtabfrageJson = rs.getString("pflichtabfrage_json");
        o.ausschluesseJson = rs.getString("ausschluesse_json");
        o.bewertungJson = rs.getString("bewertung_json");
        o.empfohleneFristMonate = getInt(rs, "empfohlene_frist_monate");
        o.fristBegruendung = rs.getString("frist_begruendung");
        o.gesamtergebnis = rs.getString("gesamtergebnis");
        o.gesamtergebnisBestaetigt = rs.getBoolean("gesamtergebnis_bestaetigt");
        o.kalibrierungAusnahmeGrund = rs.getString("kalibrierung_ausnahme_grund");
        o.pdfArchiveId = rs.getString("pdf_archive_id");
        o.gefahrenhinweisArchiveId = rs.getString("gefahrenhinweis_archive_id");
        o.snapshotArchiveId = rs.getString("snapshot_archive_id");
        String sha = rs.getString("snapshot_sha256");
        o.snapshotSha256 = sha == null ? null : sha.trim();
        o.bridgePurgedAt = getTs(rs, "bridge_purged_at");
        o.finalizedAt = getTs(rs, "finalized_at");
        o.finalizedBy = rs.getString("finalized_by");
        o.createdAt = getTs(rs, "created_at");
        o.updatedAt = getTs(rs, "updated_at");
        return o;
    }

    private static AuditLogEntry mapAudit(ResultSet rs) throws SQLException {
        AuditLogEntry e = new AuditLogEntry();
        e.auditId = rs.getString("audit_id");
        e.chainSeq = rs.getLong("chain_seq");
        e.orderId = rs.getString("order_id");
        e.source = rs.getString("source");
        e.actor = rs.getString("actor");
        e.occurredAt = getTs(rs, "occurred_at");
        e.entityType = rs.getString("entity_type");
        e.entityId = rs.getString("entity_id");
        e.action = rs.getString("action");
        e.fieldName = rs.getString("field_name");
        e.oldValue = rs.getString("old_value");
        e.newValue = rs.getString("new_value");
        e.reason = rs.getString("reason");
        e.prevHash = rs.getString("prev_hash").trim();
        e.rowHash = rs.getString("row_hash").trim();
        return e;
    }

    private static void setTs(PreparedStatement ps, int idx, Instant v) throws SQLException {
        if (v == null) {
            ps.setNull(idx, Types.TIMESTAMP);
        } else {
            ps.setTimestamp(idx, Timestamp.from(v));
        }
    }

    private static Instant getTs(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static void setDate(PreparedStatement ps, int idx, LocalDate d) throws SQLException {
        if (d == null) {
            ps.setNull(idx, Types.DATE);
        } else {
            ps.setDate(idx, Date.valueOf(d));
        }
    }

    private static LocalDate getDate(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static void setDouble(PreparedStatement ps, int idx, Double v) throws SQLException {
        if (v == null) {
            ps.setNull(idx, Types.DOUBLE);
        } else {
            ps.setDouble(idx, v);
        }
    }

    private static Double getDouble(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static void setInt(PreparedStatement ps, int idx, Integer v) throws SQLException {
        if (v == null) {
            ps.setNull(idx, Types.INTEGER);
        } else {
            ps.setInt(idx, v);
        }
    }

    private static Integer getInt(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }
}
