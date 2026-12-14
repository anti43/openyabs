package mpv5.ui.dialogs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.Locale;
import javax.swing.JComboBox;
import mpv5.globals.Messages;
import mpv5.handler.FirstStartSetup;
import mpv5.i18n.LanguageManager;
import mpv5.utils.models.MPComboBoxModelItem;
import org.junit.jupiter.api.Test;

class FirstStartLanguageTest {

    @Test
    void defaultLocaleMatchesSelectedLanguageAndSystemRegion() {
        assertEquals("de_DE", FirstStartSetup.defaultLocaleForLanguage(true, Locale.GERMANY));
        assertEquals("de_AT", FirstStartSetup.defaultLocaleForLanguage(true, new Locale("de", "AT")));
        assertEquals("de_CH", FirstStartSetup.defaultLocaleForLanguage(true, new Locale("de", "CH")));
        assertEquals("de_DE", FirstStartSetup.defaultLocaleForLanguage(true, Locale.GERMAN));
        assertEquals("de_DE", FirstStartSetup.defaultLocaleForLanguage(true, Locale.US));
        assertEquals("de_DE", FirstStartSetup.defaultLocaleForLanguage(true, Locale.FRANCE));
        assertEquals("de_DE", FirstStartSetup.defaultLocaleForLanguage(true, null));

        assertEquals("en_US", FirstStartSetup.defaultLocaleForLanguage(false, Locale.US));
        assertEquals("en_GB", FirstStartSetup.defaultLocaleForLanguage(false, Locale.UK));
        assertEquals("en_GB", FirstStartSetup.defaultLocaleForLanguage(false, Locale.ENGLISH));
        assertEquals("fr_FR", FirstStartSetup.defaultLocaleForLanguage(false, Locale.FRANCE));
        assertEquals("en_GB", FirstStartSetup.defaultLocaleForLanguage(false, Locale.GERMANY));
        assertEquals("en_GB", FirstStartSetup.defaultLocaleForLanguage(false, new Locale("de", "AT")));
        assertEquals("en_GB", FirstStartSetup.defaultLocaleForLanguage(false, null));
    }

    @Test
    void resolveLocalePrefersExplicitSelection() {
        assertEquals("de_AT", FirstStartSetup.resolveLocale(true, "de_AT", Locale.US));
        assertEquals("de_DE", FirstStartSetup.resolveLocale(false, "de_DE", Locale.US));
        assertEquals("en_US", FirstStartSetup.resolveLocale(false, "  ", Locale.US));
        assertEquals("de_DE", FirstStartSetup.resolveLocale(true, null, Locale.US));
    }

    @Test
    void selectsLocaleItemAndDerivesCountryCode() {
        JComboBox<MPComboBoxModelItem> box = new JComboBox<MPComboBoxModelItem>(
                LanguageManager.getLocalesAsComboBoxModel(Locale.GERMAN));
        FirstStart.selectLocaleItem(box, "de_AT", true);
        assertEquals("de_AT", ((MPComboBoxModelItem) box.getSelectedItem()).getId());

        FirstStart.selectLocaleItem(box, "xx_ZZ", true);
        assertEquals("de_DE", ((MPComboBoxModelItem) box.getSelectedItem()).getId());

        FirstStart.selectLocaleItem(box, "xx_ZZ", false);
        assertEquals("en_GB", ((MPComboBoxModelItem) box.getSelectedItem()).getId());

        assertEquals("AT", FirstStart.countryCodeOfLocale("de_AT", Locale.US));
        assertEquals("US", FirstStart.countryCodeOfLocale("en_US", Locale.GERMANY));
        assertEquals("GB", FirstStart.countryCodeOfLocale("en", Locale.UK));
        assertEquals("DE", FirstStart.countryCodeOfLocale("", Locale.ROOT));
    }

    @Test
    void trRespectsExplicitLanguageRegardlessOfSystemLanguage() {
        String prevLang = System.getProperty("user.language");
        try {
            System.setProperty("user.language", "de");
            assertEquals("Welcome to YaBS", FirstStart.tr(Messages.FIRSTSTART_TITLE, false));
            assertNotEquals("Welcome to YaBS", FirstStart.tr(Messages.FIRSTSTART_TITLE, true));

            System.setProperty("user.language", "en");
            assertEquals("Welcome to YaBS", FirstStart.tr(Messages.FIRSTSTART_TITLE, false));
            assertNotEquals("Welcome to YaBS", FirstStart.tr(Messages.FIRSTSTART_TITLE, true));
        } finally {
            if (prevLang == null) {
                System.clearProperty("user.language");
            } else {
                System.setProperty("user.language", prevLang);
            }
        }
    }
}
