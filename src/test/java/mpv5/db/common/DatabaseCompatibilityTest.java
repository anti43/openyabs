package mpv5.db.common;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.function.UnaryOperator;
import mpv5.Main;
import mpv5.globals.Constants;
import mpv5.globals.LocalSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The minimum reader level ({@code yabs_dbminreader}): an older YaBS refuses a
 * database a newer one locked for it, e.g. after {@code snap revert}
 */
class DatabaseCompatibilityTest {

    private Connection c;

    @BeforeEach
    void open() throws SQLException {
        c = DriverManager.getConnection("jdbc:h2:mem:compat" + System.nanoTime()
                + ";MODE=Derby;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=" + H2Dialect.NON_KEYWORDS);
        exec("CREATE TABLE globalsettings (IDS BIGINT DEFAULT 1, CONSTRAINT const2 UNIQUE (cname, groupsids),"
                + " cname VARCHAR(250) NOT NULL, groupsids BIGINT DEFAULT 1, value VARCHAR(250) NOT NULL)");
        exec("INSERT INTO globalsettings (cname, groupsids, value) VALUES ('yabs_dbversion', 1, '1.1995')");
    }

    @AfterEach
    void close() throws SQLException {
        if (c != null) {
            c.close();
        }
    }

    private void exec(String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private int rows() throws SQLException {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM globalsettings WHERE cname = '" + DatabaseCompatibility.KEY + "'")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    void databaseWithoutLevelIsOpenForEveryRelease() throws SQLException {
        assertEquals(0, DatabaseCompatibility.read(c, null));
        assertDoesNotThrow(() -> DatabaseCompatibility.check(c, null));
    }

    @Test
    void stampWritesTheLevelOnce() throws SQLException {
        assertEquals(Constants.DATABASE_MIN_READER_LEVEL, DatabaseCompatibility.stamp(c, null));
        assertEquals(Constants.DATABASE_MIN_READER_LEVEL, DatabaseCompatibility.stamp(c, null));
        assertEquals(1, rows());
        assertEquals(Constants.DATABASE_MIN_READER_LEVEL, DatabaseCompatibility.read(c, null));
    }

    @Test
    void stampRaisesButNeverLowers() throws SQLException {
        DatabaseCompatibility.stamp(c, null, 1);
        assertEquals(3, DatabaseCompatibility.stamp(c, null, 3));
        //an older release (min reader 1) opens it: the level stays
        assertEquals(3, DatabaseCompatibility.stamp(c, null, 1));
        assertEquals(3, DatabaseCompatibility.read(c, null));
        assertEquals(1, rows());
    }

    @Test
    void olderReleaseRefusesDatabaseOfNewerOne() throws SQLException {
        //a newer release locked the database for releases below level 2
        DatabaseCompatibility.stamp(c, null, Constants.DATABASE_COMPAT_LEVEL + 1);
        DatabaseCompatibility.IncompatibleDatabaseException e = assertThrows(DatabaseCompatibility.IncompatibleDatabaseException.class,
                () -> DatabaseCompatibility.check(c, null));
        assertEquals(Constants.DATABASE_COMPAT_LEVEL + 1, e.getRequired());
        assertEquals(Constants.DATABASE_COMPAT_LEVEL, e.getSupported());
    }

    @Test
    void sameOrLowerLevelIsAccepted() {
        assertDoesNotThrow(() -> DatabaseCompatibility.check(2, 2));
        assertDoesNotThrow(() -> DatabaseCompatibility.check(1, 2));
        assertThrows(DatabaseCompatibility.IncompatibleDatabaseException.class, () -> DatabaseCompatibility.check(3, 2));
    }

    @Test
    void unknownValueIsRefused() throws SQLException {
        exec("INSERT INTO globalsettings (cname, groupsids, value) VALUES ('" + DatabaseCompatibility.KEY + "', 1, 'x')");
        assertThrows(DatabaseCompatibility.IncompatibleDatabaseException.class, () -> DatabaseCompatibility.check(c, null));
    }

    @Test
    void ownLevelsAreConsistent() {
        //a release must be able to open the databases it stamps itself
        assertTrue(Constants.DATABASE_MIN_READER_LEVEL <= Constants.DATABASE_COMPAT_LEVEL);
    }

    @Test
    void prefixIsAppliedToReadUpdateAndInsert() throws SQLException {
        exec("CREATE TABLE p_globalsettings (IDS BIGINT DEFAULT 1, CONSTRAINT const2_p UNIQUE (cname, groupsids),"
                + " cname VARCHAR(250) NOT NULL, groupsids BIGINT DEFAULT 1, value VARCHAR(250) NOT NULL)");
        UnaryOperator<String> withPrefix = sql -> sql
                .replace(" table ", " table p_")
                .replace(" TABLE ", " TABLE p_")
                .replace(" on ", " on p_")
                .replace(" ON ", " ON p_")
                .replace(" into ", " into p_")
                .replace(" INTO ", " INTO p_");

        int higher = Math.max(3, Constants.DATABASE_COMPAT_LEVEL + 1);
        assertEquals(0, DatabaseCompatibility.read(c, withPrefix));
        assertEquals(1, DatabaseCompatibility.stamp(c, withPrefix, 1));
        assertEquals(higher, DatabaseCompatibility.stamp(c, withPrefix, higher));
        assertEquals(higher, DatabaseCompatibility.stamp(c, withPrefix, 1));
        assertEquals(higher, DatabaseCompatibility.read(c, withPrefix));

        DatabaseCompatibility.IncompatibleDatabaseException e = assertThrows(
                DatabaseCompatibility.IncompatibleDatabaseException.class,
                () -> DatabaseCompatibility.check(c, withPrefix));
        assertEquals(higher, e.getRequired());
        assertEquals(Constants.DATABASE_COMPAT_LEVEL, e.getSupported());
        assertEquals(0, DatabaseCompatibility.read(c, null));
        assertEquals(0, rows());
    }

    @Test
    void invalidPrefixIdentifierIsRejected() {
        UnaryOperator<String> bad = sql -> sql.replace(" INTO ", " INTO bad;DROP ");
        assertThrows(IllegalArgumentException.class, () -> DatabaseCompatibility.read(c, bad));
        assertThrows(IllegalArgumentException.class, () -> DatabaseCompatibility.stamp(c, bad, 1));
    }

    @Test
    void queryHandlerStampsDatabaseWithUnsetPrefix(@TempDir Path tmp) throws Exception {
        String prevMpPath = Main.MPPATH;
        String prevSettingsFile = Main.SETTINGS_FILE;
        int prevConnId = LocalSettings.getConnectionID();
        File dir = tmp.toFile();
        String location = new File(dir, "h2").getPath();
        try {
            Main.MPPATH = dir.getPath();
            Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
            LocalSettings.setProperty(LocalSettings.DBPATH, location);
            LocalSettings.setProperty(LocalSettings.DBDRIVER, ConnectionTypeHandler.H2_DRIVER);
            LocalSettings.setProperty(LocalSettings.DBNAME, "yabs");
            LocalSettings.setProperty(LocalSettings.DBUSER, "");
            LocalSettings.setProperty(LocalSettings.DBPASSWORD, "");
            LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
            LocalSettings.setProperty(LocalSettings.DBPREFIX, null);
            LocalSettings.save(0);

            DatabaseConnection.shutdown();
            DatabaseConnection setup = new DatabaseConnection();
            assertTrue(setup.connect(ConnectionTypeHandler.H2_DRIVER, "", "", location, "yabs", "", true));
            assertTrue(setup.runQueries(new DatabaseInstallation().getStructure()));
            assertTrue(setup.runQueries(new DatabaseInstallation().getInitialData()));
            DatabaseConnection.shutdown();

            DatabaseConnection.instanceOf();
            assertEquals("", DatabaseConnection.getPrefix());
            QueryHandler.restart();
            assertEquals(Constants.DATABASE_MIN_READER_LEVEL,
                    DatabaseCompatibility.read(DatabaseConnection.instanceOf().getConnection(), DatabaseConnection::withPrefix));
        } finally {
            DatabaseConnection.shutdown();
            DatabaseObject.clearCache();
            LocalSettings.setProperty(LocalSettings.DBPREFIX, "");
            LocalSettings.setConnectionID(prevConnId);
            Main.MPPATH = prevMpPath;
            Main.SETTINGS_FILE = prevSettingsFile;
        }
    }

    @Test
    void queryHandlerRefusesNewerDatabaseBeforeUpdating(@TempDir Path tmp) throws Exception {
        String prevMpPath = Main.MPPATH;
        String prevSettingsFile = Main.SETTINGS_FILE;
        int prevConnId = LocalSettings.getConnectionID();
        File dir = tmp.toFile();
        String location = new File(dir, "h2").getPath();
        try {
            Main.MPPATH = dir.getPath();
            Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
            LocalSettings.setProperty(LocalSettings.DBPATH, location);
            LocalSettings.setProperty(LocalSettings.DBDRIVER, ConnectionTypeHandler.H2_DRIVER);
            LocalSettings.setProperty(LocalSettings.DBNAME, "yabs");
            LocalSettings.setProperty(LocalSettings.DBUSER, "");
            LocalSettings.setProperty(LocalSettings.DBPASSWORD, "");
            LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
            LocalSettings.setProperty(LocalSettings.DBPREFIX, "");
            LocalSettings.save(0);

            DatabaseConnection.shutdown();
            DatabaseConnection setup = new DatabaseConnection();
            assertTrue(setup.connect(ConnectionTypeHandler.H2_DRIVER, "", "", location, "yabs", "", true));
            assertTrue(setup.runQueries(new DatabaseInstallation().getStructure()));
            assertTrue(setup.runQueries(new DatabaseInstallation().getInitialData()));
            try (Statement s = setup.getConnection().createStatement()) {
                assertEquals(1, s.executeUpdate("UPDATE globalsettings SET value = '1.0' WHERE cname = 'yabs_dbversion'"));
            }
            DatabaseCompatibility.stamp(setup.getConnection(), null, Constants.DATABASE_COMPAT_LEVEL + 1);
            DatabaseConnection.shutdown();

            DatabaseConnection.instanceOf();
            DatabaseCompatibility.IncompatibleDatabaseException ex = assertThrows(
                    DatabaseCompatibility.IncompatibleDatabaseException.class, QueryHandler::restart);
            assertEquals(Constants.DATABASE_COMPAT_LEVEL + 1, ex.getRequired());
            assertEquals(Constants.DATABASE_COMPAT_LEVEL, ex.getSupported());
            assertNull(DatabaseConnection.getConnector().getConnection());

            try (Connection raw = DriverManager.getConnection(H2Dialect.url(location, "yabs", false), "", "");
                    Statement s = raw.createStatement();
                    ResultSet rs = s.executeQuery("SELECT value FROM globalsettings WHERE cname = 'yabs_dbversion'")) {
                assertTrue(rs.next());
                assertEquals("1.0", rs.getString(1));
            }
        } finally {
            DatabaseConnection.shutdown();
            DatabaseObject.clearCache();
            LocalSettings.setProperty(LocalSettings.DBPREFIX, "");
            LocalSettings.setConnectionID(prevConnId);
            Main.MPPATH = prevMpPath;
            Main.SETTINGS_FILE = prevSettingsFile;
        }
    }
}
