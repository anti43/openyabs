package mpv5.db.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import mpv5.globals.Constants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Derby structure and all updates, converted for H2
 */
class H2SchemaTest {

    @TempDir
    Path tmp;

    private static String query(Connection c, String sql) throws Exception {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    @Test
    void newH2DatabaseIsUpdatedToCurrentVersion() throws Exception {
        try (Connection c = DriverManager.getConnection(H2Dialect.url(tmp.toString(), "yabs", true), "sa", "")) {
            new SchemaUpdate(r -> c, true, null).runAll(H2Dialect.convert(DatabaseInstallation.DERBY_STRUCTURE));
            try (Statement s = c.createStatement()) {
                s.execute("INSERT INTO globalsettings (cname, groupsids, value) VALUES ('yabs_dbversion', 1, '1.0')");
                s.execute("INSERT INTO groups (cname, description, dateadded) VALUES ('Alle', 'all', TIMESTAMP '2009-04-03 09:31:33')");
                s.execute("INSERT INTO users (fullname, password, cname, laf, locale, mail, language, inthighestright, datelastlog, isenabled, dateadded)"
                        + " VALUES ('Administrator', 'x', 'admin', '', 'de_DE', '', 'buildin_en', 0, TIMESTAMP '2009-04-03 09:31:33', 1, TIMESTAMP '2009-04-03 09:31:33')");
            }
            double v = new SchemaUpdate(r -> c, true, null).run(1.0,
                    H2Dialect.convert(new DatabaseUpdater().getStructureForMigration(ConnectionTypeHandler.DERBY)));
            assertEquals(Constants.DATABASE_VERSION, v, 0.00001);
            assertEquals("0", query(c, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE DATA_TYPE = 'DATE' AND TABLE_SCHEMA = 'PUBLIC'"));
            assertEquals("0", query(c, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE DATA_TYPE = 'SMALLINT' AND TABLE_SCHEMA = 'PUBLIC'"));
            //the emulated triggers fill the search index and the trash bin
            try (Statement s = c.createStatement()) {
                s.execute("INSERT INTO contacts (cnumber, cname, dateadded, groupsids) VALUES ('K1', 'Kunde Eins', TIMESTAMP '2020-01-01 12:34:56', 1)");
                s.execute("UPDATE contacts SET invisible = 1 WHERE cnumber = 'K1'");
                s.execute("INSERT INTO activitylists (cname, cnumber, dateadded) VALUES ('a', 'A1', TIMESTAMP '2020-01-01 12:34:56')");
            }
            assertEquals("1", query(c, "SELECT COUNT(*) FROM searchindex WHERE dbidentity = 'contacts'"));
            assertEquals("K1 (Kunde Eins)", query(c, "SELECT description FROM trashbin WHERE cname = 'contacts'"));
            // Updating an already-trashed record inserts a second trashbin row and exercises thrash_handler2 deduplication
            try (Statement s = c.createStatement()) {
                s.execute("UPDATE contacts SET cname = 'Kunde Eins Neu' WHERE cnumber = 'K1'");
            }
            assertEquals("1", query(c, "SELECT COUNT(*) FROM trashbin WHERE cname = 'contacts'"));
            assertEquals("K1 (Kunde Eins Neu)", query(c, "SELECT description FROM trashbin WHERE cname = 'contacts'"));
            try (Statement s = c.createStatement()) {
                s.execute("DELETE FROM contacts WHERE cnumber = 'K1'");
            }
            assertEquals("0", query(c, "SELECT COUNT(*) FROM searchindex WHERE dbidentity = 'contacts'"));

            // Item delete -> restore -> delete again (exact sequence of Item.delete() + Item.undelete())
            try (Statement s = c.createStatement()) {
                s.execute("INSERT INTO contacts (cnumber, cname, dateadded, groupsids) VALUES ('K2', 'Kunde Zwei', TIMESTAMP '2020-07-14 00:00:00', 1)");
                s.execute("INSERT INTO accounts (cname, description, taxvalue, dateadded, groupsids, intaccounttype, intprofitfid, inttaxfid, inttaxuid, frame)"
                        + " VALUES ('Standard', 'Standard', 0, TIMESTAMP '2020-07-14 00:00:00', 1, 0, 0, 0, 0, 'SKR03')");
                s.execute("INSERT INTO items (cname, cnumber, contactsids, dateadded, groupsids, accountsids, inttype, invisible)"
                        + " VALUES ('L06033', 'L06033', (SELECT MAX(ids) FROM contacts), TIMESTAMP '2020-07-14 00:00:00', 1, (SELECT MAX(ids) FROM accounts), 1, 0)");
                s.execute("UPDATE items SET cnumber = '!L06033' WHERE cname = 'L06033'");
                s.execute("UPDATE items SET invisible = 1 WHERE cname = 'L06033'");
            }
            assertEquals("1", query(c, "SELECT COUNT(*) FROM trashbin WHERE cname = 'items' AND description = 'L06033' AND deleteme = 1"));
            try (Statement s = c.createStatement()) {
                // Restore
                s.execute("UPDATE items SET invisible = 0 WHERE cname = 'L06033'");
                s.execute("DELETE FROM trashbin WHERE cname = 'items' AND description = 'L06033'");
                s.execute("UPDATE items SET cnumber = 'L06033' WHERE cname = 'L06033'");
            }
            assertEquals("0", query(c, "SELECT COUNT(*) FROM trashbin WHERE cname = 'items' AND description = 'L06033' AND deleteme = 1"));
            try (Statement s = c.createStatement()) {
                // Delete again
                s.execute("UPDATE items SET cnumber = '!L06033' WHERE cname = 'L06033'");
                s.execute("UPDATE items SET invisible = 1 WHERE cname = 'L06033'");
            }
            assertEquals("1", query(c, "SELECT COUNT(*) FROM trashbin WHERE cname = 'items' AND description = 'L06033' AND deleteme = 1"));
        }
    }
}
