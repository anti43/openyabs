package org.openyabs.gobd;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import mpv5.db.objects.User;
import mpv5.plugin.ExtensionManager;
import mpv5.plugin.api.ExtensionContext;

/**
 * Internationalization helper for the OpenYaBS Euro-Compliance &amp; GoBD plugin.
 *
 * <p>Loads UTF-8 resource bundles for German ({@code de}) and English ({@code en}, default fallback),
 * registers them on the active {@link ExtensionContext}, and resolves imported OpenYaBS language
 * packs via {@link ExtensionManager#resolveActiveLanguage()}.</p>
 */
public final class GobdI18n {

    public static final String LANG_EN = "en";
    public static final String LANG_DE = "de";

    private static final String BUNDLE_BASE = "/org/openyabs/gobd/i18n/messages_";

    private static final Map<String, String> EN = loadBundle(LANG_EN);
    private static final Map<String, String> DE = loadBundle(LANG_DE);

    private GobdI18n() {
    }

    /**
     * Registers both {@code en} and {@code de} translation bundles with OpenYaBS core.
     */
    public static void register(ExtensionContext ctx) {
        if (ctx == null) {
            return;
        }
        try {
            ctx.addTranslationBundle(LANG_EN, EN);
            ctx.addTranslationBundle(LANG_DE, DE);
        } catch (Throwable ignored) {
            // Stubbed or mock ExtensionContext in isolated unit tests may ignore bundles.
        }
    }

    /**
     * Translates a key using the active {@link ExtensionContext} language or OpenYaBS user/locale,
     * falling back to English when a key is not available in the requested language.
     *
     * <p>Passes the unformatted raw pattern to {@link ExtensionContext#trOrDefault} so
     * {@link MessageFormat} substitutions run exactly once.</p>
     */
    public static String tr(ExtensionContext ctx, String key, Object... args) {
        if (key == null) {
            return "";
        }
        String lang = resolveLanguage(ctx);
        String raw = rawPattern(lang, key);
        if (ctx != null) {
            try {
                String fromCtx = ctx.trOrDefault(key, raw, args);
                if (fromCtx != null && (!fromCtx.equals(key) || raw.equals(key))) {
                    return fromCtx;
                }
            } catch (Throwable ignored) {
                // Fall back to static bundle resolution below.
            }
        }
        return formatPattern(raw, lang, args);
    }

    /**
     * Translates a key explicitly for a given language tag ({@code de} or {@code en}).
     */
    public static String trForLocale(String lang, String key, Object... args) {
        if (key == null) {
            return "";
        }
        String norm = normalizeLanguage(lang);
        return formatPattern(rawPattern(norm, key), norm, args);
    }

    /**
     * Resolves the effective two-letter language code ({@code de} or {@code en}).
     */
    public static String resolveLanguage(ExtensionContext ctx) {
        if (ctx != null) {
            try {
                String ctxLang = ctx.language();
                if (ctxLang != null && !ctxLang.isBlank()) {
                    return normalizeLanguage(ctxLang);
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            String active = ExtensionManager.resolveActiveLanguage();
            if (active != null && !active.isBlank()) {
                return normalizeLanguage(active);
            }
        } catch (Throwable ignored) {
        }
        try {
            User user = User.getCurrentUser();
            if (user != null) {
                String userLang = user.__getLanguage();
                if (userLang != null && !userLang.isBlank()) {
                    return normalizeLanguage(userLang);
                }
            }
        } catch (Throwable ignored) {
        }
        return normalizeLanguage(Locale.getDefault().getLanguage());
    }

    /**
     * Normalizes OpenYaBS / JVM language identifiers (e.g. {@code de}, {@code de_AT},
     * {@code DE-Yabs-2.0}, or imported language pack IDs) to {@code de} or {@code en}.
     * Unknown languages fall back to {@code en}.
     */
    public static String normalizeLanguage(String raw) {
        if (raw == null || raw.isBlank()) {
            return LANG_EN;
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("buildin_de".equals(lower)) {
            return LANG_DE;
        }
        if (lower.startsWith("buildin")) {
            return LANG_EN;
        }
        if ("de".equals(lower) || lower.startsWith("de_") || lower.startsWith("de-") || lower.startsWith("deutsch")) {
            return LANG_DE;
        }
        if ("en".equals(lower) || lower.startsWith("en_") || lower.startsWith("en-")) {
            return LANG_EN;
        }
        try {
            if (mpv5.i18n.LanguageManager.isGermanLanguage(trimmed)) {
                return LANG_DE;
            }
        } catch (Throwable ignored) {
            // LanguageManager may require database in isolated unit tests.
        }
        return LANG_EN;
    }

    /**
     * Returns an unmodifiable view of the bundle keys/values for a language ({@code en} or {@code de}).
     */
    public static Map<String, String> bundle(String lang) {
        return LANG_DE.equals(normalizeLanguage(lang)) ? DE : EN;
    }

    /**
     * Returns the set of all English reference keys.
     */
    public static Set<String> keys() {
        return EN.keySet();
    }

    private static String rawPattern(String normLang, String key) {
        Map<String, String> primary = LANG_DE.equals(normLang) ? DE : EN;
        String pattern = primary.get(key);
        if (pattern == null) {
            pattern = EN.get(key);
        }
        return pattern != null ? pattern : key;
    }

    private static String formatPattern(String pattern, String lang, Object... args) {
        if (args == null || args.length == 0) {
            return pattern;
        }
        try {
            MessageFormat fmt = new MessageFormat(pattern, LANG_DE.equals(lang) ? Locale.GERMAN : Locale.ENGLISH);
            return fmt.format(args);
        } catch (IllegalArgumentException ex) {
            return pattern;
        }
    }

    private static Map<String, String> loadBundle(String lang) {
        Properties props = new Properties();
        String path = BUNDLE_BASE + lang + ".properties";
        try (InputStream in = GobdI18n.class.getResourceAsStream(path)) {
            if (in != null) {
                props.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load i18n bundle " + path, ex);
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (String name : props.stringPropertyNames()) {
            map.put(name, props.getProperty(name));
        }
        return Collections.unmodifiableMap(map);
    }
}
