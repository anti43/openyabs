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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A versioned, dialect-aware database schema migration declared by a plugin.
 * <p>
 * Statements may either be provided as portable templates (using
 * {@code ${TEXT}}, {@code ${BLOB}}, {@code ${TIMESTAMP}}, {@code ${BOOLEAN}},
 * {@code ${TABLE_SUFFIX}}) or overridden per {@link DatabaseDialect}.
 */
public final class PluginMigration {

    private final int version;
    private final String description;
    private final List<String> portableStatements;
    private final Map<DatabaseDialect, List<String>> dialectOverrides;
    private final String checksum;

    private PluginMigration(int version, String description,
            List<String> portableStatements,
            Map<DatabaseDialect, List<String>> dialectOverrides) {
        if (version <= 0) {
            throw new IllegalArgumentException("Migration version must be > 0, got " + version);
        }
        if (description == null || description.trim().isEmpty()) {
            throw new IllegalArgumentException("Migration description must not be blank");
        }
        this.version = version;
        this.description = description.trim();
        this.portableStatements = Collections.unmodifiableList(new ArrayList<String>(portableStatements));
        Map<DatabaseDialect, List<String>> copy = new EnumMap<DatabaseDialect, List<String>>(DatabaseDialect.class);
        for (Map.Entry<DatabaseDialect, List<String>> e : dialectOverrides.entrySet()) {
            copy.put(e.getKey(), Collections.unmodifiableList(new ArrayList<String>(e.getValue())));
        }
        this.dialectOverrides = Collections.unmodifiableMap(copy);
        this.checksum = computeChecksum();
    }

    public int version() {
        return version;
    }

    public String description() {
        return description;
    }

    /**
     * @return SHA-256 hex digest over version, description, and all configured statements
     */
    public String checksum() {
        return checksum;
    }

    /**
     * Resolves the concrete SQL statements to execute for {@code dialect}.
     */
    public List<String> statements(DatabaseDialect dialect) {
        Objects.requireNonNull(dialect, "dialect");
        List<String> override = dialectOverrides.get(dialect);
        if (override != null) {
            return override;
        }
        List<String> rendered = new ArrayList<String>(portableStatements.size());
        for (String tpl : portableStatements) {
            String s = dialect.renderTemplate(tpl).trim();
            if (!s.isEmpty()) {
                rendered.add(s);
            }
        }
        return Collections.unmodifiableList(rendered);
    }

    private String computeChecksum() {
        StringBuilder sb = new StringBuilder();
        sb.append("v=").append(version).append('\n');
        sb.append("d=").append(description).append('\n');
        for (String s : portableStatements) {
            sb.append("p=").append(s.trim()).append('\n');
        }
        for (DatabaseDialect d : DatabaseDialect.values()) {
            List<String> ov = dialectOverrides.get(d);
            if (ov != null) {
                for (String s : ov) {
                    sb.append(d.name()).append('=').append(s.trim()).append('\n');
                }
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static Builder builder(int version, String description) {
        return new Builder(version, description);
    }

    public static final class Builder {

        private final int version;
        private final String description;
        private final List<String> portable = new ArrayList<String>();
        private final Map<DatabaseDialect, List<String>> overrides = new EnumMap<DatabaseDialect, List<String>>(DatabaseDialect.class);

        private Builder(int version, String description) {
            this.version = version;
            this.description = description;
        }

        /**
         * Adds a portable SQL template statement (supporting {@code ${TEXT}},
         * {@code ${BLOB}}, {@code ${TIMESTAMP}}, {@code ${BOOLEAN}},
         * {@code ${TABLE_SUFFIX}}).
         */
        public Builder sql(String sqlTemplate) {
            if (sqlTemplate != null && !sqlTemplate.trim().isEmpty()) {
                portable.add(sqlTemplate.trim());
            }
            return this;
        }

        /**
         * Provides explicit SQL statements for a specific dialect, replacing
         * portable statements for that dialect.
         */
        public Builder forDialect(DatabaseDialect dialect, String... statements) {
            Objects.requireNonNull(dialect, "dialect");
            List<String> list = overrides.computeIfAbsent(dialect, k -> new ArrayList<String>());
            if (statements != null) {
                for (String s : statements) {
                    if (s != null && !s.trim().isEmpty()) {
                        list.add(s.trim());
                    }
                }
            }
            return this;
        }

        public PluginMigration build() {
            if (portable.isEmpty() && overrides.isEmpty()) {
                throw new IllegalStateException("Migration " + version + " has no SQL statements");
            }
            return new PluginMigration(version, description, portable, overrides);
        }
    }
}
