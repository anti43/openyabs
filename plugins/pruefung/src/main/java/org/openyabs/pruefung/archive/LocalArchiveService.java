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
package org.openyabs.pruefung.archive;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseObject;
import mpv5.plugin.api.LockedDocumentProvider;
import org.openyabs.pruefung.db.migration.PluginMigration;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;

/**
 * Local immutable filesystem + JDBC metadata implementation of
 * {@link ArchiveService}.
 */
public final class LocalArchiveService implements ArchiveService {

    public static final String ARCHIVE_TABLE = "pruef_archiv";
    /**
     * Archive table of earlier development builds, when this service lived in the openYabs
     * core; its rows of this plugin are copied once into {@link #ARCHIVE_TABLE}.
     */
    static final String LEGACY_ARCHIVE_TABLE = "yabs_plugin_archive";
    private static final String SCHEMA_ID = "org.openyabs.pruefung.archiv";
    private static final String COLUMNS = "archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, "
            + "yabs_item_id, original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at";

    private final String pluginId;
    private final File archiveRoot;
    private final Supplier<Connection> connectionSupplier;
    private volatile boolean schemaInitialized;

    public LocalArchiveService(String pluginId, File pluginDataFolder) {
        this(pluginId, new File(pluginDataFolder, "archive"), LocalArchiveService::defaultConnection);
    }

    public LocalArchiveService(String pluginId, File archiveRoot, Supplier<Connection> connectionSupplier) {
        if (pluginId == null || pluginId.trim().isEmpty()) {
            throw new IllegalArgumentException("pluginId must not be blank");
        }
        this.pluginId = pluginId.trim();
        this.archiveRoot = Objects.requireNonNull(archiveRoot, "archiveRoot");
        this.connectionSupplier = Objects.requireNonNull(connectionSupplier, "connectionSupplier");
    }

    private static Connection defaultConnection() {
        DatabaseConnection dc = DatabaseConnection.getConnector();
        Connection c = dc == null ? null : dc.getConnection();
        if (c == null) {
            throw new IllegalStateException("No active openYabs database connection");
        }
        return c;
    }

    private void ensureSchema() {
        if (schemaInitialized) {
            return;
        }
        synchronized (this) {
            if (schemaInitialized) {
                return;
            }
            PluginMigration v1 = PluginMigration.builder(1, "Create pruef_archiv table")
                    .sql("CREATE TABLE " + ARCHIVE_TABLE + " ("
                            + "archive_id VARCHAR(64) PRIMARY KEY, "
                            + "plugin_id VARCHAR(120) NOT NULL, "
                            + "entity_type VARCHAR(64) NOT NULL, "
                            + "entity_id VARCHAR(120) NOT NULL, "
                            + "yabs_contact_id INTEGER, "
                            + "yabs_item_id INTEGER, "
                            + "original_name VARCHAR(255) NOT NULL, "
                            + "mime_type VARCHAR(120) NOT NULL, "
                            + "size_bytes BIGINT NOT NULL, "
                            + "sha256 CHAR(64) NOT NULL, "
                            + "relative_path VARCHAR(512) NOT NULL, "
                            + "retention_until DATE, "
                            + "created_at ${TIMESTAMP} NOT NULL"
                            + ")${TABLE_SUFFIX}")
                    .sql("CREATE INDEX idx_pruef_archiv_entity ON " + ARCHIVE_TABLE + " (plugin_id, entity_type, entity_id)")
                    .sql("CREATE INDEX idx_pruef_archiv_contact ON " + ARCHIVE_TABLE + " (plugin_id, yabs_contact_id)")
                    .build();
            JdbcMigrationService migrations = new JdbcMigrationService(SCHEMA_ID, connectionSupplier);
            boolean created = migrations.currentVersion() == 0;
            migrations.migrate(List.of(v1));
            if (created) {
                adoptLegacyArchive();
            }
            schemaInitialized = true;
        }
    }

    /**
     * Copies this plugin's entries from the archive table of earlier builds (when the
     * archive service lived in the openYabs core). The files themselves stay where they are.
     */
    private void adoptLegacyArchive() {
        Connection c = connectionSupplier.get();
        if (c == null) {
            return;
        }
        synchronized (c) {
            try {
                if (!JdbcMigrationService.tableExists(c, LEGACY_ARCHIVE_TABLE)) {
                    return;
                }
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + ARCHIVE_TABLE + " (" + COLUMNS + ") SELECT "
                        + COLUMNS + " FROM " + LEGACY_ARCHIVE_TABLE + " WHERE plugin_id = ?")) {
                    ps.setString(1, pluginId);
                    ps.executeUpdate();
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Übernahme des bisherigen Archivs fehlgeschlagen: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public ArchiveEntry store(ArchiveRequest request) {
        Objects.requireNonNull(request, "request");
        ensureSchema();

        byte[] bytes = request.content();
        String sha256 = sha256Hex(bytes);
        if (request.expectedSha256() != null && !request.expectedSha256().trim().isEmpty()
                && !sha256.equalsIgnoreCase(request.expectedSha256().trim())) {
            throw new IllegalArgumentException(
                    "SHA-256 verification failed for '" + request.originalName()
                    + "': expected " + request.expectedSha256() + ", computed " + sha256);
        }

        String id = (request.archiveId() == null || request.archiveId().trim().isEmpty())
                ? UUID.randomUUID().toString()
                : request.archiveId().trim();

        Instant now = Instant.now();
        String year = String.valueOf(now.atZone(ZoneOffset.UTC).getYear());
        String safeFile = id + "_" + sanitizeFilename(request.originalName());
        String relPath = year + "/" + safeFile;
        Path target = archiveRoot.toPath().resolve(year).resolve(safeFile);

        Connection c = connectionSupplier.get();
        synchronized (c) {
            if (findByIdInternal(c, id).isPresent()) {
                throw new IllegalStateException("Archive entry already exists and is immutable: " + id);
            }
            try {
                Files.createDirectories(target.getParent());
                Path tmp = Files.createTempFile(target.getParent(), ".tmp-", ".part");
                try {
                    Files.write(tmp, bytes);
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicUnsupported) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                target.toFile().setReadOnly();
            } catch (IOException e) {
                throw new IllegalStateException("Failed to write archive file: " + e.getMessage(), e);
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO " + ARCHIVE_TABLE + " ("
                    + "archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, yabs_item_id, "
                    + "original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at"
                    + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, id);
                ps.setString(2, pluginId);
                ps.setString(3, request.entityType());
                ps.setString(4, request.entityId());
                if (request.yabsContactId() != null) {
                    ps.setInt(5, request.yabsContactId());
                } else {
                    ps.setNull(5, Types.INTEGER);
                }
                if (request.yabsItemId() != null) {
                    ps.setInt(6, request.yabsItemId());
                } else {
                    ps.setNull(6, Types.INTEGER);
                }
                ps.setString(7, request.originalName());
                ps.setString(8, request.mimeType());
                ps.setLong(9, bytes.length);
                ps.setString(10, sha256);
                ps.setString(11, relPath);
                if (request.retentionUntil() != null) {
                    ps.setDate(12, Date.valueOf(request.retentionUntil()));
                } else {
                    ps.setNull(12, Types.DATE);
                }
                ps.setTimestamp(13, Timestamp.from(now));
                ps.executeUpdate();
            } catch (SQLException e) {
                target.toFile().setWritable(true);
                target.toFile().delete();
                throw new IllegalStateException("Failed to persist archive metadata: " + e.getMessage(), e);
            }
        }

        return new ArchiveEntry(id, pluginId, request.entityType(), request.entityId(),
                request.yabsContactId(), request.yabsItemId(), request.originalName(), request.mimeType(),
                bytes.length, sha256, relPath, request.retentionUntil(), now);
    }

    @Override
    public Optional<ArchiveEntry> findById(String archiveId) {
        if (archiveId == null || archiveId.trim().isEmpty()) {
            return Optional.empty();
        }
        ensureSchema();
        Connection c = connectionSupplier.get();
        synchronized (c) {
            return findByIdInternal(c, archiveId.trim());
        }
    }

    private Optional<ArchiveEntry> findByIdInternal(Connection c, String archiveId) {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, yabs_item_id, "
                + "original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at "
                + "FROM " + ARCHIVE_TABLE + " WHERE plugin_id = ? AND archive_id = ?")) {
            ps.setString(1, pluginId);
            ps.setString(2, archiveId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to query archive entry: " + e.getMessage(), e);
        }
    }

    @Override
    public List<ArchiveEntry> findByEntity(String entityType, String entityId) {
        ensureSchema();
        Connection c = connectionSupplier.get();
        synchronized (c) {
            List<ArchiveEntry> out = new ArrayList<ArchiveEntry>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, yabs_item_id, "
                    + "original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at "
                    + "FROM " + ARCHIVE_TABLE
                    + " WHERE plugin_id = ? AND entity_type = ? AND entity_id = ? ORDER BY created_at ASC")) {
                ps.setString(1, pluginId);
                ps.setString(2, entityType);
                ps.setString(3, entityId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapRow(rs));
                    }
                }
                return out;
            } catch (SQLException e) {
                throw new IllegalStateException("Failed to list archive entries: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public List<ArchiveEntry> findByContact(int yabsContactId) {
        ensureSchema();
        Connection c = connectionSupplier.get();
        synchronized (c) {
            List<ArchiveEntry> out = new ArrayList<ArchiveEntry>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, yabs_item_id, "
                    + "original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at "
                    + "FROM " + ARCHIVE_TABLE
                    + " WHERE plugin_id = ? AND yabs_contact_id = ? ORDER BY created_at ASC")) {
                ps.setString(1, pluginId);
                ps.setInt(2, yabsContactId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapRow(rs));
                    }
                }
                return out;
            } catch (SQLException e) {
                throw new IllegalStateException("Failed to list contact archive entries: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public LocalDate latestRetentionForContact(int yabsContactId) {
        LocalDate latest = null;
        for (ArchiveEntry e : findByContact(yabsContactId)) {
            if (e.retentionUntil() != null && (latest == null || e.retentionUntil().isAfter(latest))) {
                latest = e.retentionUntil();
            }
        }
        return latest;
    }

    @Override
    public File resolveFile(ArchiveEntry entry) {
        Objects.requireNonNull(entry, "entry");
        Path root = archiveRoot.toPath().toAbsolutePath().normalize();
        Path resolved = root.resolve(entry.relativePath()).normalize();
        if (!resolved.startsWith(root)) {
            throw new SecurityException("Archive path escapes archive root: " + entry.relativePath());
        }
        return resolved.toFile();
    }

    @Override
    public boolean verify(String archiveId) {
        Optional<ArchiveEntry> opt = findById(archiveId);
        if (opt.isEmpty()) {
            return false;
        }
        return checkEntry(opt.get()) == null;
    }

    @Override
    public List<ArchiveVerificationIssue> verifyAll() {
        ensureSchema();
        List<ArchiveEntry> all = new ArrayList<ArchiveEntry>();
        Connection c = connectionSupplier.get();
        synchronized (c) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, yabs_item_id, "
                    + "original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at "
                    + "FROM " + ARCHIVE_TABLE + " WHERE plugin_id = ? ORDER BY created_at ASC")) {
                ps.setString(1, pluginId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        all.add(mapRow(rs));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Failed to scan archive entries: " + e.getMessage(), e);
            }
        }
        List<ArchiveVerificationIssue> issues = new ArrayList<ArchiveVerificationIssue>();
        for (ArchiveEntry e : all) {
            ArchiveVerificationIssue issue = checkEntry(e);
            if (issue != null) {
                issues.add(issue);
            }
        }
        return issues;
    }

    @Override
    public int purgeExpiredByContact(int yabsContactId, LocalDate today) {
        ensureSchema();
        LocalDate ref = today == null ? LocalDate.now() : today;
        List<ArchiveEntry> entries = findByContact(yabsContactId);
        for (ArchiveEntry e : entries) {
            if (e.retentionUntil() != null && !e.retentionUntil().isBefore(ref)) {
                throw new IllegalStateException(
                        "Cannot purge archive entry " + e.archiveId()
                        + ": retention active until " + e.retentionUntil());
            }
        }
        int deleted = 0;
        Connection c = connectionSupplier.get();
        synchronized (c) {
            for (ArchiveEntry e : entries) {
                File f = resolveFile(e);
                if (f.exists()) {
                    f.setWritable(true);
                    if (!f.delete()) {
                        throw new IllegalStateException("Failed to delete expired archive file: " + f);
                    }
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "DELETE FROM " + ARCHIVE_TABLE + " WHERE plugin_id = ? AND archive_id = ?")) {
                    ps.setString(1, pluginId);
                    ps.setString(2, e.archiveId());
                    deleted += ps.executeUpdate();
                } catch (SQLException ex) {
                    throw new IllegalStateException("Failed to remove expired archive row: " + ex.getMessage(), ex);
                }
            }
        }
        return deleted;
    }

    @Override
    public LockedDocumentProvider asLockedDocumentProvider(Function<DatabaseObject, String> archiveIdLookup) {
        Objects.requireNonNull(archiveIdLookup, "archiveIdLookup");
        return new LockedDocumentProvider() {
            @Override
            public File lockedDocument(DatabaseObject record) {
                String archiveId = archiveIdLookup.apply(record);
                if (archiveId == null || archiveId.trim().isEmpty()) {
                    return null;
                }
                Optional<ArchiveEntry> opt = findById(archiveId);
                return opt.map(LocalArchiveService.this::resolveFile).orElse(null);
            }

            @Override
            public String duplicateRefused(DatabaseObject record) {
                String archiveId = archiveIdLookup.apply(record);
                if (archiveId == null || archiveId.trim().isEmpty()) {
                    return null;
                }
                Optional<ArchiveEntry> opt = findById(archiveId);
                if (opt.isEmpty()) {
                    return "Archiv-Eintrag nicht gefunden: " + archiveId;
                }
                ArchiveVerificationIssue issue = checkEntry(opt.get());
                if (issue != null && issue.kind() == ArchiveVerificationIssue.Kind.CHECKSUM_MISMATCH) {
                    return "Archiv-Prüfsumme weicht ab (" + issue.detail() + ")";
                }
                return null;
            }
        };
    }

    private ArchiveVerificationIssue checkEntry(ArchiveEntry e) {
        File f = resolveFile(e);
        if (!f.isFile()) {
            return new ArchiveVerificationIssue(e.archiveId(), ArchiveVerificationIssue.Kind.MISSING_FILE,
                    "File missing: " + f.getAbsolutePath());
        }
        if (f.length() != e.sizeBytes()) {
            return new ArchiveVerificationIssue(e.archiveId(), ArchiveVerificationIssue.Kind.SIZE_MISMATCH,
                    "Expected " + e.sizeBytes() + " bytes, found " + f.length());
        }
        try {
            String actual = sha256Hex(f);
            if (!actual.equalsIgnoreCase(e.sha256())) {
                return new ArchiveVerificationIssue(e.archiveId(), ArchiveVerificationIssue.Kind.CHECKSUM_MISMATCH,
                        "Expected SHA-256 " + e.sha256() + ", found " + actual);
            }
            return null;
        } catch (IOException ex) {
            return new ArchiveVerificationIssue(e.archiveId(), ArchiveVerificationIssue.Kind.READ_ERROR, ex.getMessage());
        }
    }

    private static ArchiveEntry mapRow(ResultSet rs) throws SQLException {
        int contactVal = rs.getInt(5);
        Integer contactId = rs.wasNull() ? null : contactVal;
        int itemVal = rs.getInt(6);
        Integer itemId = rs.wasNull() ? null : itemVal;
        Date ret = rs.getDate(12);
        Timestamp created = rs.getTimestamp(13);
        return new ArchiveEntry(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                contactId,
                itemId,
                rs.getString(7),
                rs.getString(8),
                rs.getLong(9),
                rs.getString(10).trim(),
                rs.getString(11),
                ret == null ? null : ret.toLocalDate(),
                created == null ? Instant.EPOCH : created.toInstant());
    }

    private static String sanitizeFilename(String name) {
        String clean = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (clean.length() > 120) {
            clean = clean.substring(clean.length() - 120);
        }
        return clean.isEmpty() ? "file.bin" : clean;
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            try (InputStream in = Files.newInputStream(file.toPath())) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n > 0) {
                        md.update(buf, 0, n);
                    }
                }
            }
            return toHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }
}
