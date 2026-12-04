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

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Locale;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.SqlDialect;

/**
 * Supported SQL dialects for openYabs plugin schema migrations, building on
 * {@link SqlDialect} and extending it with Apache Derby.
 */
public enum DatabaseDialect {

    H2,
    DERBY,
    MYSQL,
    POSTGRES;

    /**
     * Maps openYabs' {@link SqlDialect} (or {@code null} for Derby) to a
     * {@link DatabaseDialect}.
     */
    public static DatabaseDialect fromSqlDialect(SqlDialect dialect) {
        if (dialect == null) {
            return DERBY;
        }
        switch (dialect) {
            case H2:
                return H2;
            case POSTGRES:
                return POSTGRES;
            case MYSQL:
                return MYSQL;
            default:
                return DERBY;
        }
    }

    /**
     * Maps {@link ConnectionTypeHandler#getDriverType()} to a
     * {@link DatabaseDialect}.
     */
    public static DatabaseDialect fromDriverType(Integer driverType) {
        if (driverType == null) {
            return H2;
        }
        if (driverType == ConnectionTypeHandler.DERBY) {
            return DERBY;
        }
        return fromSqlDialect(SqlDialect.of(driverType));
    }

    /**
     * Detects the dialect from a live JDBC {@link Connection}.
     */
    public static DatabaseDialect detect(Connection connection) throws SQLException {
        if (connection == null) {
            throw new SQLException("No JDBC connection available for dialect detection");
        }
        DatabaseMetaData md = connection.getMetaData();
        String product = md == null || md.getDatabaseProductName() == null
                ? ""
                : md.getDatabaseProductName().toLowerCase(Locale.ROOT);
        if (product.contains("h2")) {
            return H2;
        }
        if (product.contains("derby")) {
            return DERBY;
        }
        if (product.contains("mysql") || product.contains("mariadb")) {
            return MYSQL;
        }
        if (product.contains("postgres")) {
            return POSTGRES;
        }
        throw new SQLException("Unsupported database product for plugin migrations: " + product);
    }

    /**
     * SQL type for unbounded UTF-8 text (e.g. canonical JSON, notes).
     */
    public String largeTextType() {
        switch (this) {
            case DERBY:
                return "CLOB";
            case MYSQL:
                return "LONGTEXT";
            case H2:
            case POSTGRES:
            default:
                return "TEXT";
        }
    }

    /**
     * SQL type for large binary objects.
     */
    public String largeBinaryType() {
        switch (this) {
            case POSTGRES:
                return "BYTEA";
            case MYSQL:
                return "LONGBLOB";
            case H2:
            case DERBY:
            default:
                return "BLOB";
        }
    }

    /**
     * SQL type for timestamps.
     */
    public String timestampType() {
        return this == MYSQL ? "DATETIME(3)" : "TIMESTAMP";
    }

    /**
     * SQL type for booleans (Derby supports BOOLEAN since 10.7; MySQL uses TINYINT(1)).
     */
    public String booleanType() {
        return this == MYSQL ? "TINYINT(1)" : "BOOLEAN";
    }

    /**
     * Optional CREATE TABLE suffix (InnoDB + utf8mb4 for MySQL/MariaDB).
     */
    public String tableSuffix() {
        return this == MYSQL ? " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci" : "";
    }

    /**
     * Renders a portable SQL template by substituting {@code ${TEXT}},
     * {@code ${BLOB}}, {@code ${TIMESTAMP}}, {@code ${BOOLEAN}}, and
     * {@code ${TABLE_SUFFIX}}.
     */
    public String renderTemplate(String sqlTemplate) {
        if (sqlTemplate == null) {
            return "";
        }
        return sqlTemplate
                .replace("${TEXT}", largeTextType())
                .replace("${BLOB}", largeBinaryType())
                .replace("${TIMESTAMP}", timestampType())
                .replace("${BOOLEAN}", booleanType())
                .replace("${TABLE_SUFFIX}", tableSuffix());
    }
}
