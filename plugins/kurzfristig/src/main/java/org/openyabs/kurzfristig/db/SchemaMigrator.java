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
package org.openyabs.kurzfristig.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Versioned schema migrations of the plugin. The scripts are resources
 * ({@code db/V<n>__<name>.<dialect>.sql}, or {@code db/V<n>__<name>.sql} for
 * all dialects); applied versions are recorded with a SHA-256 checksum in
 * {@code short_term_schema_version}. A changed script of an applied version
 * is an error: a new version must be added instead.
 */
public final class SchemaMigrator {

    public static final String VERSION_TABLE = "short_term_schema_version";
    private static final String BASE = "/org/openyabs/kurzfristig/db/";

    /**
     * One migration.
     *
     * @param version the version (ascending)
     * @param name the base name of the script
     * @param perDialect true if there is a script per dialect
     */
    public record Migration(int version, String name, boolean perDialect) {

        public String resource(Dialect d) {
            return BASE + "V" + version + "__" + name + (perDialect ? "." + d.scriptSuffix() : "") + ".sql";
        }
    }

    public static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "short_term_schema", true),
            new Migration(2, "seed_statutory_rates", false),
            new Migration(3, "payroll_account_document", false));

    private SchemaMigrator() {
    }

    /**
     * Applies the pending migrations.
     *
     * @param c the connection
     * @return the schema version afterwards
     * @throws SQLException if a migration fails (it is rolled back where the
     * database supports transactional DDL) or a checksum does not match
     */
    public static int migrate(Connection c) throws SQLException {
        Dialect d = Dialect.detect(c);
        ensureVersionTable(c);
        int current = 0;
        for (Migration m : MIGRATIONS) {
            String script = load(m.resource(d));
            String checksum = sha256(script);
            String applied = appliedChecksum(c, m.version());
            if (applied != null) {
                if (!applied.trim().equals(checksum)) {
                    throw new SQLException("Migration V" + m.version() + " (" + m.name() + ") wurde nach dem Einspielen verändert (Prüfsumme). "
                            + "Änderungen am Schema bitte als neue Version anlegen.");
                }
                current = m.version();
                continue;
            }
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                try (Statement st = c.createStatement()) {
                    for (String sql : split(script)) {
                        st.execute(d.adapt(sql));
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + VERSION_TABLE
                        + " (version, description, checksum, applied_at) VALUES (?, ?, ?, ?)")) {
                    ps.setInt(1, m.version());
                    ps.setString(2, m.name());
                    ps.setString(3, checksum);
                    ps.setTimestamp(4, Timestamp.valueOf(LocalDateTime.now()));
                    ps.executeUpdate();
                }
                c.commit();
                current = m.version();
            } catch (SQLException e) {
                try {
                    c.rollback();
                } catch (SQLException ignored) {
                }
                throw new SQLException("Migration V" + m.version() + " (" + m.name() + ") fehlgeschlagen: " + e.getMessage(), e);
            } finally {
                c.setAutoCommit(auto);
            }
        }
        return current;
    }

    /**
     * @return the highest applied version, 0 if none
     */
    public static int currentVersion(Connection c) throws SQLException {
        ensureVersionTable(c);
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT MAX(version) FROM " + VERSION_TABLE)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /**
     * Splits a script into statements: lines starting with {@code --} are
     * comments, a statement ends with {@code ;} at the end of a line.
     *
     * @param script
     * @return the statements without the semicolon
     */
    public static List<String> split(String script) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String line : script.split("\r?\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("--")) {
                continue;
            }
            cur.append(line).append('\n');
            if (t.endsWith(";")) {
                String s = cur.toString().trim();
                out.add(s.substring(0, s.length() - 1).trim());
                cur.setLength(0);
            }
        }
        if (!cur.toString().trim().isEmpty()) {
            out.add(cur.toString().trim());
        }
        return out;
    }

    public static String load(String resource) {
        try (InputStream in = SchemaMigrator.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Migrationsskript fehlt: " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(String s) {
        try {
            String normalized = s.replace("\r\n", "\n").replace("\r", "\n");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String appliedChecksum(Connection c, int version) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT checksum FROM " + VERSION_TABLE + " WHERE version = ?")) {
            ps.setInt(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static void ensureVersionTable(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT version FROM " + VERSION_TABLE + " WHERE 1 = 0")) {
            return;
        } catch (SQLException missing) {
            if (!c.getAutoCommit()) {
                try {
                    c.rollback(); //PostgreSQL: the failed statement aborted the transaction
                } catch (SQLException ignored) {
                }
            }
        }
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE " + VERSION_TABLE + " (version INTEGER NOT NULL PRIMARY KEY, description VARCHAR(200) NOT NULL, "
                    + "checksum CHAR(64) NOT NULL, applied_at TIMESTAMP NOT NULL)");
            if (!c.getAutoCommit()) {
                c.commit();
            }
        }
    }
}
