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
package org.openyabs.pruefung.bridge;

import java.nio.file.Path;
import java.util.Properties;

/**
 * Non-secret configuration for the ephemeral Remote-SQL-Bridge (PostgreSQL 15+
 * or MySQL 8+ / MariaDB 10.6+). Passwords are NEVER stored here; they live in
 * {@link EncryptedCredentialStore} or in session memory only.
 */
public final class BridgeConfig {

    public enum BridgeType {
        POSTGRES("postgres", 5432),
        MYSQL("mysql", 3306);

        public final String wireName;
        public final int defaultPort;

        BridgeType(String wireName, int defaultPort) {
            this.wireName = wireName;
            this.defaultPort = defaultPort;
        }

        public static BridgeType parse(String s) {
            if ("mysql".equalsIgnoreCase(s) || "mariadb".equalsIgnoreCase(s)) {
                return MYSQL;
            }
            return POSTGRES;
        }
    }

    public enum AuthMode {
        MODE1("mode1"),
        MODE2("mode2");

        public final String wireName;

        AuthMode(String wireName) {
            this.wireName = wireName;
        }

        public static AuthMode parse(String s) {
            return "mode1".equalsIgnoreCase(s) ? MODE1 : MODE2;
        }
    }

    public boolean enabled = false;
    public BridgeType bridgeType = BridgeType.POSTGRES;
    public AuthMode authMode = AuthMode.MODE2;
    public String host = "";
    public int port = 5432;
    public String database = "pruef_bridge";
    public String adminUser = "pruef_bridge_admin";
    public String tabletTransportUser = "pruef_bridge_tablet";
    public String caCertPath = "";
    public String caPinSha256 = "";
    public boolean purgeImmediatelyAfterAccept = false;
    public boolean allowInsecureLoopbackForTests = false;

    /**
     * Builds the strict TLS JDBC URL enforcing full certificate and hostname
     * verification ({@code sslmode=verify-full} for PostgreSQL,
     * {@code sslMode=VERIFY_IDENTITY} for MySQL/MariaDB).
     */
    public String buildJdbcUrl() {
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalStateException("Bridge host is not configured");
        }
        String h = host.trim();
        int p = port > 0 ? port : bridgeType.defaultPort;
        String db = (database == null || database.trim().isEmpty()) ? "pruef_bridge" : database.trim();

        if (bridgeType == BridgeType.POSTGRES) {
            StringBuilder url = new StringBuilder();
            url.append("jdbc:postgresql://").append(h).append(':').append(p).append('/').append(db);
            if (allowInsecureLoopbackForTests && isLoopback(h)) {
                url.append("?sslmode=disable");
            } else {
                url.append("?sslmode=verify-full");
                if (caCertPath != null && !caCertPath.trim().isEmpty()) {
                    url.append("&sslrootcert=").append(Path.of(caCertPath.trim()).toAbsolutePath());
                }
            }
            url.append("&connectTimeout=5&socketTimeout=30");
            return url.toString();
        } else {
            StringBuilder url = new StringBuilder();
            url.append("jdbc:mysql://").append(h).append(':').append(p).append('/').append(db);
            if (allowInsecureLoopbackForTests && isLoopback(h)) {
                url.append("?sslMode=DISABLED&allowPublicKeyRetrieval=true");
            } else {
                url.append("?sslMode=VERIFY_IDENTITY");
                if (caCertPath != null && !caCertPath.trim().isEmpty()) {
                    url.append("&trustCertificateKeyStoreUrl=").append(Path.of(caCertPath.trim()).toUri());
                }
            }
            url.append("&connectTimeout=5000&socketTimeout=30000&useUnicode=true&characterEncoding=UTF-8");
            return url.toString();
        }
    }

    public Properties toNonSecretProperties() {
        Properties p = new Properties();
        p.setProperty("bridge.enabled", String.valueOf(enabled));
        p.setProperty("bridge.type", bridgeType.wireName);
        p.setProperty("bridge.authMode", authMode.wireName);
        p.setProperty("bridge.host", host == null ? "" : host);
        p.setProperty("bridge.port", String.valueOf(port));
        p.setProperty("bridge.database", database == null ? "pruef_bridge" : database);
        p.setProperty("bridge.adminUser", adminUser == null ? "" : adminUser);
        p.setProperty("bridge.tabletTransportUser", tabletTransportUser == null ? "" : tabletTransportUser);
        p.setProperty("bridge.caCertPath", caCertPath == null ? "" : caCertPath);
        p.setProperty("bridge.caPinSha256", caPinSha256 == null ? "" : caPinSha256);
        p.setProperty("bridge.purgeImmediatelyAfterAccept", String.valueOf(purgeImmediatelyAfterAccept));
        return p;
    }

    public static BridgeConfig fromProperties(Properties p) {
        BridgeConfig cfg = new BridgeConfig();
        if (p == null) {
            return cfg;
        }
        cfg.enabled = Boolean.parseBoolean(p.getProperty("bridge.enabled", "false"));
        cfg.bridgeType = BridgeType.parse(p.getProperty("bridge.type", "postgres"));
        cfg.authMode = AuthMode.parse(p.getProperty("bridge.authMode", "mode2"));
        cfg.host = p.getProperty("bridge.host", "");
        try {
            cfg.port = Integer.parseInt(p.getProperty("bridge.port", String.valueOf(cfg.bridgeType.defaultPort)));
        } catch (NumberFormatException ignored) {
            cfg.port = cfg.bridgeType.defaultPort;
        }
        cfg.database = p.getProperty("bridge.database", "pruef_bridge");
        cfg.adminUser = p.getProperty("bridge.adminUser", "pruef_bridge_admin");
        cfg.tabletTransportUser = p.getProperty("bridge.tabletTransportUser", "pruef_bridge_tablet");
        cfg.caCertPath = p.getProperty("bridge.caCertPath", "");
        cfg.caPinSha256 = p.getProperty("bridge.caPinSha256", "");
        cfg.purgeImmediatelyAfterAccept = Boolean.parseBoolean(p.getProperty("bridge.purgeImmediatelyAfterAccept", "false"));
        return cfg;
    }

    private static boolean isLoopback(String host) {
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "::1".equals(host);
    }
}
