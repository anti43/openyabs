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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JdbcMigrationServiceTest {

    private static Connection openMemoryH2() throws Exception {
        String db = "migtest_" + UUID.randomUUID().toString().replace("-", "");
        return DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Test
    void dialectTemplatesRenderForAllFourDialects() {
        PluginMigration m = PluginMigration.builder(1, "Portable table")
                .sql("CREATE TABLE t_demo (id VARCHAR(36) PRIMARY KEY, body ${TEXT}, raw ${BLOB}, flag ${BOOLEAN}, ts ${TIMESTAMP})${TABLE_SUFFIX}")
                .build();

        String h2 = m.statements(DatabaseDialect.H2).get(0);
        String derby = m.statements(DatabaseDialect.DERBY).get(0);
        String mysql = m.statements(DatabaseDialect.MYSQL).get(0);
        String pg = m.statements(DatabaseDialect.POSTGRES).get(0);

        assertTrue(h2.contains("body TEXT") && h2.contains("raw BLOB") && h2.contains("ts TIMESTAMP"));
        assertTrue(derby.contains("body CLOB") && derby.contains("raw BLOB") && derby.contains("ts TIMESTAMP"));
        assertTrue(mysql.contains("body LONGTEXT") && mysql.contains("raw LONGBLOB")
                && mysql.contains("flag TINYINT(1)") && mysql.contains("DATETIME(3)") && mysql.contains("ENGINE=InnoDB"));
        assertTrue(pg.contains("body TEXT") && pg.contains("raw BYTEA") && pg.contains("ts TIMESTAMP"));
    }

    @Test
    void migratesTransactionallyAndIsIdempotent() throws Exception {
        try (Connection c = openMemoryH2()) {
            JdbcMigrationService svc = new JdbcMigrationService("org.example.plugin", () -> c);
            assertEquals(DatabaseDialect.H2, svc.dialect());
            assertEquals(0, svc.currentVersion());

            PluginMigration v1 = PluginMigration.builder(1, "Create items table")
                    .sql("CREATE TABLE p_items (id VARCHAR(36) PRIMARY KEY, payload ${TEXT})")
                    .build();
            PluginMigration v2 = PluginMigration.builder(2, "Add created_at column")
                    .sql("ALTER TABLE p_items ADD COLUMN created_at ${TIMESTAMP}")
                    .build();

            assertEquals(2, svc.migrate(List.of(v2, v1)));
            assertEquals(2, svc.currentVersion());
            // Re-running is a no-op
            assertEquals(2, svc.migrate(List.of(v1, v2)));

            try (Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM pruef_schema_version WHERE plugin_id = 'org.example.plugin'")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1));
            }
        }
    }

    @Test
    void takesOverVersionsFromLegacyCoreTableOnce() throws Exception {
        try (Connection c = openMemoryH2()) {
            // database set up by an earlier build, when the migration service lived in the core
            try (Statement st = c.createStatement()) {
                st.execute("CREATE TABLE p_legacy (id VARCHAR(36) PRIMARY KEY)");
                st.execute("CREATE TABLE yabs_plugin_schema_version (plugin_id VARCHAR(120) NOT NULL, version INTEGER NOT NULL, "
                        + "description VARCHAR(255) NOT NULL, checksum CHAR(64) NOT NULL, applied_at TIMESTAMP NOT NULL, "
                        + "PRIMARY KEY (plugin_id, version))");
            }
            PluginMigration v1 = PluginMigration.builder(1, "Create legacy table")
                    .sql("CREATE TABLE p_legacy (id VARCHAR(36) PRIMARY KEY)")
                    .build();
            try (java.sql.PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO yabs_plugin_schema_version VALUES ('org.example.legacy', 1, 'Create legacy table', ?, CURRENT_TIMESTAMP)")) {
                ps.setString(1, v1.checksum());
                ps.executeUpdate();
            }
            JdbcMigrationService svc = new JdbcMigrationService("org.example.legacy", () -> c);
            // v1 must not run again (the table exists already), only v2
            PluginMigration v2 = PluginMigration.builder(2, "Add note")
                    .sql("ALTER TABLE p_legacy ADD COLUMN note VARCHAR(50)")
                    .build();
            assertEquals(2, svc.migrate(List.of(v1, v2)));
            assertEquals(2, svc.currentVersion());
            assertTrue(JdbcMigrationService.tableExists(c, JdbcMigrationService.VERSION_TABLE));
        }
    }

    @Test
    void rejectsIncompatibleNewerDatabaseVersion() throws Exception {
        try (Connection c = openMemoryH2()) {
            JdbcMigrationService svc = new JdbcMigrationService("org.example.newer", () -> c);
            PluginMigration v1 = PluginMigration.builder(1, "v1")
                    .sql("CREATE TABLE p_new (id INT PRIMARY KEY)")
                    .build();
            PluginMigration v2 = PluginMigration.builder(2, "v2")
                    .sql("ALTER TABLE p_new ADD COLUMN note VARCHAR(50)")
                    .build();
            assertEquals(2, svc.migrate(List.of(v1, v2)));

            // Older plugin binary that only knows v1 must fail cleanly
            SchemaVersionException ex = assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of(v1)));
            assertTrue(ex.getMessage().contains("Incompatible schema version"));
        }
    }

    @Test
    void rejectsChecksumDriftOnAppliedMigration() throws Exception {
        try (Connection c = openMemoryH2()) {
            JdbcMigrationService svc = new JdbcMigrationService("org.example.drift", () -> c);
            PluginMigration v1a = PluginMigration.builder(1, "v1")
                    .sql("CREATE TABLE p_drift (id INT PRIMARY KEY)")
                    .build();
            assertEquals(1, svc.migrate(List.of(v1a)));

            PluginMigration v1b = PluginMigration.builder(1, "v1")
                    .sql("CREATE TABLE p_drift (id INT PRIMARY KEY, extra INT)")
                    .build();
            SchemaVersionException ex = assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of(v1b)));
            assertTrue(ex.getMessage().contains("Checksum mismatch"));
        }
    }

    @Test
    void rollsBackFailedMigrationWithoutRecordingVersion() throws Exception {
        try (Connection c = openMemoryH2()) {
            JdbcMigrationService svc = new JdbcMigrationService("org.example.fail", () -> c);
            PluginMigration v1 = PluginMigration.builder(1, "v1")
                    .sql("CREATE TABLE p_rb (id INT PRIMARY KEY)")
                    .build();
            PluginMigration v2Broken = PluginMigration.builder(2, "v2 broken")
                    .sql("INSERT INTO p_rb (id) VALUES (1)")
                    .sql("THIS IS INVALID SQL")
                    .build();
            assertEquals(1, svc.migrate(List.of(v1)));
            assertThrows(SchemaVersionException.class, () -> svc.migrate(List.of(v1, v2Broken)));
            assertEquals(1, svc.currentVersion());

            try (Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM p_rb")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
            assertFalse(c.isClosed());
        }
    }
}
