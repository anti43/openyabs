package org.openyabs.gobd;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import mpv5.plugin.api.ExtensionContext;
import mpv5.utils.export.ZugpferdFile;

/**
 * Configurable statutory retention rules across Eurozone jurisdictions (ISO 15489 / GoBD).
 *
 * <p>Statutory defaults range from 6 to 10 years depending on the country (10 years for Germany
 * and Austria; configurable between {@value #MIN_YEARS} and {@value #MAX_YEARS} years).</p>
 */
public final class RetentionPolicy {

    public static final int MIN_YEARS = 5;
    public static final int MAX_YEARS = 10;
    public static final int DEFAULT_YEARS = 10;

    private static final List<String> SUPPORTED_COUNTRIES = List.of(
            "DE", "AT", "FR", "IT", "NL", "BE", "ES", "PT", "LU", "IE", "FI", "EE", "EU"
    );

    private static final Map<String, Integer> COUNTRY_DEFAULTS;

    static {
        Map<String, Integer> defaults = new LinkedHashMap<>();
        defaults.put("DE", 10);
        defaults.put("AT", 10);
        defaults.put("FR", 10);
        defaults.put("IT", 10);
        defaults.put("NL", 7);
        defaults.put("BE", 10);
        defaults.put("ES", 6);
        defaults.put("PT", 10);
        defaults.put("LU", 10);
        defaults.put("IE", 6);
        defaults.put("FI", 6);
        defaults.put("EE", 7);
        defaults.put("BG", 10);
        defaults.put("CY", 6);
        defaults.put("GR", 10);
        defaults.put("HR", 10);
        defaults.put("LT", 10);
        defaults.put("LV", 5);
        defaults.put("MT", 9);
        defaults.put("SI", 10);
        defaults.put("SK", 10);
        defaults.put("EU", DEFAULT_YEARS);
        COUNTRY_DEFAULTS = Collections.unmodifiableMap(defaults);
    }

    private RetentionPolicy() {
    }

    /**
     * Clamps retention duration into the configured bounds ({@value #MIN_YEARS}..{@value #MAX_YEARS} years).
     */
    public static int clampYears(int years) {
        if (years < MIN_YEARS) {
            return MIN_YEARS;
        }
        return Math.min(years, MAX_YEARS);
    }

    /**
     * Parses a retention duration string safely, falling back to {@code fallback} on invalid input.
     */
    public static int parseYears(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return clampYears(fallback);
        }
        try {
            return clampYears(Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ex) {
            return clampYears(fallback);
        }
    }

    /**
     * Returns the statutory default retention period in years (clamped 5..10) for a country code or name.
     */
    public static int defaultYearsForCountry(String countryCodeOrName) {
        String code = normalizeCountry(countryCodeOrName);
        Integer preset = COUNTRY_DEFAULTS.get(code);
        return clampYears(preset != null ? preset : DEFAULT_YEARS);
    }

    /**
     * Returns the ordered list of selectable jurisdiction codes in the Compliance Settings UI.
     */
    public static List<String> supportedCountries() {
        return SUPPORTED_COUNTRIES;
    }

    /**
     * Localized display label for a jurisdiction code (e.g. {@code Germany (DE) - 10 years}).
     */
    public static String countryDisplayLabel(ExtensionContext ctx, String code) {
        String norm = normalizeCountry(code);
        String key = "retention.country." + norm;
        String translated = GobdI18n.tr(ctx, key);
        if (!key.equals(translated)) {
            return translated;
        }
        return norm + " (" + defaultYearsForCountry(norm) + ")";
    }

    /**
     * Computes the final inclusive date until which a document must be retained (calendar year-end
     * rule: December 31 of {@code docYear + years}). Returns {@code null} if {@code docDate} is {@code null}.
     */
    public static LocalDate retentionUntil(LocalDate docDate, int years) {
        if (docDate == null) {
            return null;
        }
        return LocalDate.of(docDate.getYear() + clampYears(years), 12, 31);
    }

    /**
     * Overload accepting {@link Date} / {@link Timestamp}.
     */
    public static LocalDate retentionUntil(Date docDate, int years) {
        return retentionUntil(toLocalDate(docDate), years);
    }

    /**
     * Returns {@code true} if the record is still within its retention window as of {@code asOf}.
     * Fail-safe: returns {@code true} if {@code docDate} is missing/unknown so records without a
     * valid date cannot be silently deleted.
     */
    public static boolean isRetained(LocalDate docDate, int years, LocalDate asOf) {
        LocalDate until = retentionUntil(docDate, years);
        if (until == null) {
            return true;
        }
        LocalDate check = asOf != null ? asOf : LocalDate.now();
        return !check.isAfter(until);
    }

    /**
     * Convenience overload checking against current system date.
     */
    public static boolean isRetained(Date docDate, int years) {
        return isRetained(toLocalDate(docDate), years, LocalDate.now());
    }

    /**
     * Convenience overload checking against a specific reference date.
     */
    public static boolean isRetained(Date docDate, int years, LocalDate asOf) {
        return isRetained(toLocalDate(docDate), years, asOf);
    }

    /**
     * Normalizes a country code or localized name to an ISO 3166-1 alpha-2 code (default {@code DE}).
     */
    public static String normalizeCountry(String raw) {
        if (raw == null || raw.isBlank()) {
            return "DE";
        }
        String trimmed = raw.trim();
        if ("EU".equalsIgnoreCase(trimmed)) {
            return "EU";
        }
        if (trimmed.length() == 2) {
            return trimmed.toUpperCase(Locale.ROOT);
        }
        String mapped = ZugpferdFile.toCountryCode(trimmed);
        if (mapped != null && !mapped.isBlank()) {
            return mapped.toUpperCase(Locale.ROOT);
        }
        return "DE";
    }

    /**
     * Converts {@link Date} / {@link java.sql.Date} / {@link Timestamp} cleanly to {@link LocalDate}.
     */
    public static LocalDate toLocalDate(Date date) {
        if (date == null) {
            return null;
        }
        if (date instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        return Instant.ofEpochMilli(date.getTime()).atZone(ZoneId.systemDefault()).toLocalDate();
    }
}
