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
package org.openyabs.pruefung.db.migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import mpv5.db.common.DatabaseConnection;

/**
 * JDBC implementation of {@link MigrationService}.
 * <p>
 * Operates directly on JDBC {@link Connection}s without
 * {@code DatabaseConnection.withPrefix} or {@code DatabaseConnection.runQueries},
 * executes each migration inside a transaction, and tracks applied versions per
 * schema id in the plugin's own table {@code pruef_schema_version}.
 * <p>
 * Owned by the Prüf-System plugin (not by the openYabs core): the plugin creates and
 * migrates its tables itself on the existing openYabs database connection, like the
 * other bundled plugins do. Note that MySQL/MariaDB commit DDL implicitly, so there a
 * failed migration can leave partially created tables behind.
 */
public final class JdbcMigrationService implements MigrationService {

    public static final String VERSION_TABLE = "pruef_schema_version";
    /**
     * Version table used by earlier development builds, when this service lived in the
     * openYabs core; versions recorded there are taken over once (see adoptLegacyVersions).
     */
    static final String LEGACY_VERSION_TABLE = "yabs_plugin_schema_version";

    private final String pluginId;
    private final Supplier<Connection> connectionSupplier;

    public JdbcMigrationService(String pluginId) {
        this(pluginId, JdbcMigrationService::defaultConnection);
    }

    public JdbcMigrationService(String pluginId, Supplier<Connection> connectionSupplier) {
        if (pluginId == null || pluginId.trim().isEmpty()) {
            throw new IllegalArgumentException("pluginId must not be blank");
        }
        this.pluginId = pluginId.trim();
        this.connectionSupplier = Objects.requireNonNull(connectionSupplier, "connectionSupplier");
    }

    private static Connection defaultConnection() {
        DatabaseConnection dc = DatabaseConnection.getConnector();
        Connection c = dc == null ? null : dc.getConnection();
        if (c == null) {
            throw new SchemaVersionException("No active openYabs database connection");
        }
        return c;
    }

    private Connection requireConnection() {
        Connection c = connectionSupplier.get();
        if (c == null) {
            throw new SchemaVersionException("No active database connection");
        }
        return c;
    }

    @Override
    public DatabaseDialect dialect() {
        try {
            return DatabaseDialect.detect(requireConnection());
        } catch (SQLException e) {
            throw new SchemaVersionException("Failed to detect database dialect: " + e.getMessage(), e);
        }
    }

    @Override
    public int currentVersion() {
        Connection c = requireConnection();
        synchronized (c) {
            try {
                DatabaseDialect dialect = DatabaseDialect.detect(c);
                ensureVersionTable(c, dialect);
                return maxAppliedVersion(c);
            } catch (SQLException e) {
                throw new SchemaVersionException("Failed to read schema version for " + pluginId + ": " + e.getMessage(), e);
            }
        }
    }

    @Override
    public int migrate(List<PluginMigration> migrations) {
        if (migrations == null) {
            migrations = List.of();
        }
        List<PluginMigration> sorted = new ArrayList<PluginMigration>(migrations);
        sorted.sort(Comparator.comparingInt(PluginMigration::version));

        Set<Integer> seen = new HashSet<Integer>();
        int maxDeclared = 0;
        for (PluginMigration m : sorted) {
            if (m == null) {
                throw new SchemaVersionException("Null migration in list for plugin " + pluginId);
            }
            if (!seen.add(m.version())) {
                throw new SchemaVersionException("Duplicate migration version " + m.version() + " for plugin " + pluginId);
            }
            if (m.version() > maxDeclared) {
                maxDeclared = m.version();
            }
        }

        Connection c = requireConnection();
        synchronized (c) {
            try {
                DatabaseDialect dialect = DatabaseDialect.detect(c);
                ensureVersionTable(c, dialect);

                Map<Integer, String> applied = loadAppliedChecksums(c);
                if (applied.isEmpty() && adoptLegacyVersions(c)) {
                    applied = loadAppliedChecksums(c);
                }
                int currentMax = 0;
                for (Integer v : applied.keySet()) {
                    if (v > currentMax) {
                        currentMax = v;
                    }
                }
                if (currentMax > maxDeclared) {
                    throw new SchemaVersionException(
                            "Incompatible schema version for plugin '" + pluginId + "': database is at version "
                            + currentMax + ", but plugin supports at most version " + maxDeclared);
                }

                for (PluginMigration m : sorted) {
                    String existingChecksum = applied.get(m.version());
                    if (existingChecksum != null) {
                        if (!existingChecksum.equals(m.checksum())) {
                            throw new SchemaVersionException(
                                    "Checksum mismatch for already-applied migration v" + m.version()
                                    + " of plugin '" + pluginId + "' (expected " + existingChecksum
                                    + ", got " + m.checksum() + ")");
                        }
                        continue;
                    }
                    applySingleMigration(c, dialect, m);
                    currentMax = Math.max(currentMax, m.version());
                }
                return currentMax;
            } catch (SchemaVersionException e) {
                throw e;
            } catch (SQLException e) {
                throw new SchemaVersionException("Migration failed for plugin '" + pluginId + "': " + e.getMessage(), e);
            }
        }
    }

    private void applySingleMigration(Connection c, DatabaseDialect dialect, PluginMigration m) throws SQLException {
        List<String> statements = m.statements(dialect);
        boolean previousAutoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (Statement st = c.createStatement()) {
                for (String sql : statements) {
                    st.execute(sql);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO " + VERSION_TABLE
                    + " (plugin_id, version, description, checksum, applied_at) VALUES (?, ?, ?, ?, ?)")) {
                ps.setString(1, pluginId);
                ps.setInt(2, m.version());
                ps.setString(3, m.description());
                ps.setString(4, m.checksum());
                ps.setTimestamp(5, Timestamp.from(Instant.now()));
                ps.executeUpdate();
            }
            c.commit();
        } catch (SQLException e) {
            try {
                c.rollback();
            } catch (SQLException rollbackEx) {
                e.addSuppressed(rollbackEx);
            }
            throw new SchemaVersionException(
                    "Migration v" + m.version() + " (" + m.description() + ") for plugin '" + pluginId
                    + "' failed and was rolled back: " + e.getMessage(), e);
        } finally {
            try {
                c.setAutoCommit(previousAutoCommit);
            } catch (SQLException ignored) {
            }
        }
    }

    private void ensureVersionTable(Connection c, DatabaseDialect dialect) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + VERSION_TABLE + " WHERE 1 = 0");
                ResultSet rs = ps.executeQuery()) {
            return;
        } catch (SQLException missing) {
            // table does not exist yet
        }
        String ddl = dialect.renderTemplate(
                "CREATE TABLE " + VERSION_TABLE + " ("
                + "plugin_id VARCHAR(120) NOT NULL, "
                + "version INTEGER NOT NULL, "
                + "description VARCHAR(255) NOT NULL, "
                + "checksum CHAR(64) NOT NULL, "
                + "applied_at ${TIMESTAMP} NOT NULL, "
                + "PRIMARY KEY (plugin_id, version)"
                + ")${TABLE_SUFFIX}");
        boolean prevAutoCommit = c.getAutoCommit();
        if (!prevAutoCommit) {
            c.setAutoCommit(true);
        }
        try (Statement st = c.createStatement()) {
            st.execute(ddl);
        } catch (SQLException e) {
            if (!isTableAlreadyExists(e)) {
                throw e;
            }
        } finally {
            if (!prevAutoCommit) {
                c.setAutoCommit(false);
            }
        }
    }

    /**
     * Takes over the versions of this schema id from the legacy core version table, so a
     * database set up by an earlier build does not run the CREATE TABLE migrations again.
     *
     * @return true if versions were taken over
     */
    private boolean adoptLegacyVersions(Connection c) throws SQLException {
        if (!tableExists(c, LEGACY_VERSION_TABLE)) {
            return false;
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO " + VERSION_TABLE + " (plugin_id, version, description, checksum, applied_at) "
                + "SELECT plugin_id, version, description, checksum, applied_at FROM " + LEGACY_VERSION_TABLE
                + " WHERE plugin_id = ?")) {
            ps.setString(1, pluginId);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * @return true if the table exists (checks the name as given, upper and lower case,
     * because H2/Derby store unquoted names upper case and PostgreSQL lower case)
     */
    public static boolean tableExists(Connection c, String table) throws SQLException {
        java.sql.DatabaseMetaData md = c.getMetaData();
        for (String name : new String[]{table, table.toUpperCase(java.util.Locale.ROOT), table.toLowerCase(java.util.Locale.ROOT)}) {
            try (ResultSet rs = md.getTables(null, null, name, new String[]{"TABLE"})) {
                if (rs.next()) {
                    return true;
                }
            }
        }
        return false;
    }

    private int maxAppliedVersion(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT MAX(version) FROM " + VERSION_TABLE + " WHERE plugin_id = ?")) {
            ps.setString(1, pluginId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int v = rs.getInt(1);
                    return rs.wasNull() ? 0 : v;
                }
                return 0;
            }
        }
    }

    private Map<Integer, String> loadAppliedChecksums(Connection c) throws SQLException {
        Map<Integer, String> out = new HashMap<Integer, String>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT version, checksum FROM " + VERSION_TABLE + " WHERE plugin_id = ?")) {
            ps.setString(1, pluginId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getInt(1), rs.getString(2).trim());
                }
            }
        }
        return out;
    }

    private static boolean isTableAlreadyExists(SQLException e) {
        String state = e.getSQLState();
        if ("X0Y32".equals(state) || "42S01".equals(state) || "42P07".equals(state)) {
            return true;
        }
        String msg = e.getMessage();
        return msg != null && msg.toLowerCase().contains("already exists");
    }
}
