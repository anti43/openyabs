package mpv5.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.Locale;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseInstallation;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.User;
import mpv5.globals.LocalSettings;
import mpv5.handler.FirstStartSetup;
import mpv5.i18n.LanguageManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies that language and locale chosen during first start are persisted
 * and do not change on subsequent system locale changes or app updates.
 */
class FirstStartLanguagePersistenceTest {

    @TempDir
    Path tmp;

    private User createFreshDatabase(String subDir) throws Exception {
        File dir = tmp.resolve(subDir).toFile();
        dir.mkdirs();
        mpv5.Main.MPPATH = dir.getPath();
        mpv5.Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
        String location = new File(dir, "h2").getPath();
        LocalSettings.setProperty(LocalSettings.DBPATH, location);
        LocalSettings.setProperty(LocalSettings.DBDRIVER, ConnectionTypeHandler.H2_DRIVER);
        LocalSettings.setProperty(LocalSettings.DBNAME, "yabs");
        LocalSettings.setProperty(LocalSettings.DBUSER, "");
        LocalSettings.setProperty(LocalSettings.DBPASSWORD, "");
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
        LocalSettings.save(0);
        DatabaseConnection.shutdown();
        DatabaseConnection conn = new DatabaseConnection();
        assertTrue(conn.connect(ConnectionTypeHandler.H2_DRIVER, "", "", location, "yabs", "", true));
        assertTrue(conn.runQueries(new DatabaseInstallation().getStructure()));
        assertTrue(conn.runQueries(new DatabaseInstallation().getInitialData()));
        QueryHandler.restart();
        User admin = (User) DatabaseObject.getObject(Context.getUser(), "admin");
        User._setUser(admin);
        return admin;
    }

    @Test
    void englishSelectionSurvivesGermanSystemAndUpdateChecks() throws Exception {
        Locale prevLocale = Locale.getDefault();
        String prevSysLang = System.getProperty("user.language");
        try {
            Locale.setDefault(Locale.GERMANY);
            System.setProperty("user.language", "de");

            User admin = createFreshDatabase("en-on-de");
            FirstStartSetup.prepare(admin, false, "en_US", null, null);

            DatabaseObject.clearCache(Context.getUser());
            User reloaded = (User) DatabaseObject.getObject(Context.getUser(), "admin");
            reloaded.setProperties();
            User._setUser(reloaded);

            assertEquals("buildin_en", reloaded.__getLanguage());
            assertEquals("en_US", reloaded.__getLocale());
            assertTrue(reloaded.getProperties().getProperty("org.openyabs.languageproperty", "autoimportde"));

            // Simulate system remaining German and app update language check running
            assertFalse(LanguageManager.importGermanIfGerman(reloaded));
            assertFalse(LanguageManager.checkAndReplaceLangFiles());

            DatabaseObject.clearCache(Context.getUser());
            User after = (User) DatabaseObject.getObject(Context.getUser(), "admin");
            assertEquals("buildin_en", after.__getLanguage());
            assertEquals("en_US", after.__getLocale());
        } finally {
            Locale.setDefault(prevLocale);
            if (prevSysLang == null) {
                System.clearProperty("user.language");
            } else {
                System.setProperty("user.language", prevSysLang);
            }
            DatabaseConnection.shutdown();
        }
    }

    @Test
    void germanSelectionWithCustomLocaleSurvivesSystemChangeAndUpdateRefresh() throws Exception {
        Locale prevLocale = Locale.getDefault();
        String prevSysLang = System.getProperty("user.language");
        try {
            Locale.setDefault(Locale.US);
            System.setProperty("user.language", "en");

            User admin = createFreshDatabase("de-on-en");
            FirstStartSetup.prepare(admin, true, "de_AT", null, null);

            DatabaseObject.clearCache(Context.getUser());
            User reloaded = (User) DatabaseObject.getObject(Context.getUser(), "admin");
            reloaded.setProperties();
            User._setUser(reloaded);

            assertFalse("buildin_en".equals(reloaded.__getLanguage()));
            assertEquals("de_AT", reloaded.__getLocale());

            // Simulate OS changing to French + app version updates refreshing German pack (even within the same second)
            Locale.setDefault(Locale.FRANCE);
            System.setProperty("user.language", "fr");
            assertFalse(LanguageManager.importGermanIfGerman(reloaded));
            assertTrue(LanguageManager.checkAndReplaceLangFiles());
            assertTrue(LanguageManager.checkAndReplaceLangFiles());

            DatabaseObject.clearCache(Context.getUser());
            User after = (User) DatabaseObject.getObject(Context.getUser(), "admin");
            assertFalse("buildin_en".equals(after.__getLanguage()));
            assertEquals("de_AT", after.__getLocale());
        } finally {
            Locale.setDefault(prevLocale);
            if (prevSysLang == null) {
                System.clearProperty("user.language");
            } else {
                System.setProperty("user.language", prevSysLang);
            }
            DatabaseConnection.shutdown();
        }
    }
}
