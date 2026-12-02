package mpv5;

import java.util.Locale;
import mpv5.db.objects.User;
import mpv5.i18n.LanguageManager;
import mpv5.utils.date.DateConverter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainLanguageOptionTest {

    private Locale savedLocale;
    private String savedUserLang;
    private String savedUserCountry;
    private String savedDefaultUserLocale;

    @BeforeEach
    void saveState() {
        savedLocale = Locale.getDefault();
        savedUserLang = System.getProperty("user.language");
        savedUserCountry = System.getProperty("user.country");
        savedDefaultUserLocale = User.DEFAULT.__getLocale();
    }

    @AfterEach
    void restoreState() {
        Locale.setDefault(savedLocale);
        if (savedUserLang == null) {
            System.clearProperty("user.language");
        } else {
            System.setProperty("user.language", savedUserLang);
        }
        if (savedUserCountry == null) {
            System.clearProperty("user.country");
        } else {
            System.setProperty("user.country", savedUserCountry);
        }
        User.DEFAULT.setLocale(savedDefaultUserLocale);
        DateConverter.applyLocale();
    }

    @Test
    void enforceGermanWithoutCountryResolvesDeDeNotDeGb() {
        Main.enforceSystemLanguage("en_US");

        Main.enforceSystemLanguage("de");

        assertEquals(Locale.GERMANY, Locale.getDefault());
        assertEquals("de", System.getProperty("user.language"));
        assertEquals("DE", System.getProperty("user.country"));
        assertEquals("de_DE", User.DEFAULT.__getLocale());
        assertEquals("de_DE", new User().__getLocale());
        assertTrue(LanguageManager.isGermanUser(null));
    }

    @Test
    void enforceEnglishWithoutCountryResolvesEnGbAndOverridesGermanSystem() {
        Main.enforceSystemLanguage("de_DE");

        Main.enforceSystemLanguage("en");

        assertEquals(Locale.UK, Locale.getDefault());
        assertEquals("en", System.getProperty("user.language"));
        assertEquals("GB", System.getProperty("user.country"));
        assertEquals("en_GB", User.DEFAULT.__getLocale());
        assertEquals("en_GB", new User().__getLocale());
        assertFalse(LanguageManager.isGermanUser(null));
    }

    @Test
    void supportsHyphenUnderscoreAndNormalizesUk() {
        Main.enforceSystemLanguage("de-AT");
        assertEquals("de", Locale.getDefault().getLanguage());
        assertEquals("AT", Locale.getDefault().getCountry());
        assertEquals("de_AT", User.DEFAULT.__getLocale());

        Main.enforceSystemLanguage("en_UK");
        assertEquals("en", Locale.getDefault().getLanguage());
        assertEquals("GB", Locale.getDefault().getCountry());
        assertEquals("en_GB", User.DEFAULT.__getLocale());
    }

    @Test
    void applyEarlyLanguageArgHandlesAllForms() {
        Main.applyEarlyLanguageArg(new String[]{"-devmode", "-lang", "en_US"});
        assertEquals(Locale.US, Locale.getDefault());

        Main.applyEarlyLanguageArg(new String[]{"-language", "de_CH"});
        assertEquals("de", Locale.getDefault().getLanguage());
        assertEquals("CH", Locale.getDefault().getCountry());

        Main.applyEarlyLanguageArg(new String[]{"-lang=fr"});
        assertEquals(Locale.FRANCE, Locale.getDefault());
        assertEquals("fr_FR", User.DEFAULT.__getLocale());
    }

    @Test
    void parseArgsAcceptsLangAndLanguageOptions() {
        Main.parseArgs(new String[]{"-lang", "en_US"});
        assertEquals(Locale.US, Locale.getDefault());
        assertEquals("en_US", User.DEFAULT.__getLocale());

        Main.parseArgs(new String[]{"-language", "de_AT"});
        assertEquals("de", Locale.getDefault().getLanguage());
        assertEquals("AT", Locale.getDefault().getCountry());
        assertEquals("de_AT", User.DEFAULT.__getLocale());
    }

    @Test
    void ignoresBlankOrMalformedTags() {
        Main.enforceSystemLanguage("de_DE");

        Main.enforceSystemLanguage(null);
        Main.enforceSystemLanguage("");
        Main.enforceSystemLanguage("   ");
        Main.enforceSystemLanguage("123");
        Main.enforceSystemLanguage("de_INVALID");

        assertEquals(Locale.GERMANY, Locale.getDefault());
        assertEquals("de_DE", User.DEFAULT.__getLocale());
    }
}
