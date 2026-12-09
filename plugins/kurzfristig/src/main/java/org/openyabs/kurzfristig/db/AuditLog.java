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
package org.openyabs.kurzfristig.db;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * GoBD change log: every insert, change, lock and archive is written to
 * {@code short_term_audit_log} with the old and new values. The entries form
 * a hash chain (each entry hash covers the previous hash), so a deleted or
 * changed entry is detected by {@link #verify(Connection)}.
 */
public final class AuditLog {

    private AuditLog() {
    }

    /**
     * Appends an entry.
     *
     * @param c connection (inside the caller's transaction)
     * @param table table name
     * @param recordId id of the record
     * @param action INSERT, UPDATE, DELETE, LOCK, APPROVE, ARCHIVE
     * @param user who
     * @param oldValues before (may be null)
     * @param newValues after (may be null)
     * @throws SQLException
     */
    public static void append(Connection c, String table, long recordId, String action, String user,
            String oldValues, String newValues) throws SQLException {
        String prev = lastHash(c);
        LocalDateTime at = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        String hash = hash(prev, table, recordId, action, user, at, oldValues, newValues);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO short_term_audit_log (table_name, record_id, action, changed_by, "
                + "changed_at, old_values, new_values, prev_hash, entry_hash) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, table);
            ps.setLong(2, recordId);
            ps.setString(3, action);
            ps.setString(4, user);
            ps.setTimestamp(5, Timestamp.valueOf(at));
            ps.setString(6, oldValues);
            ps.setString(7, newValues);
            ps.setString(8, prev);
            ps.setString(9, hash);
            ps.executeUpdate();
        }
    }

    /**
     * Checks the hash chain.
     *
     * @param c
     * @return the problems (empty if the log is intact)
     * @throws SQLException
     */
    public static List<String> verify(Connection c) throws SQLException {
        List<String> problems = new ArrayList<>();
        String prev = null;
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, table_name, record_id, action, changed_by, changed_at, "
                + "old_values, new_values, prev_hash, entry_hash FROM short_term_audit_log ORDER BY id")) {
            while (rs.next()) {
                long id = rs.getLong(1);
                String storedPrev = trim(rs.getString(9));
                if (!eq(prev, storedPrev)) {
                    problems.add("Protokolleintrag " + id + ": Verkettung unterbrochen (Eintrag davor gelöscht oder verändert).");
                }
                String h = hash(storedPrev, rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getTimestamp(6).toLocalDateTime(), rs.getString(7), rs.getString(8));
                String stored = trim(rs.getString(10));
                if (!h.equals(stored)) {
                    problems.add("Protokolleintrag " + id + ": Inhalt verändert (Prüfsumme stimmt nicht).");
                }
                prev = stored;
            }
        }
        return problems;
    }

    /**
     * @return the public fields (or record components) of a model object as
     * {@code name=value} lines
     */
    public static String describe(Object o) {
        if (o == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (o.getClass().isRecord()) {
            for (java.lang.reflect.RecordComponent rc : o.getClass().getRecordComponents()) {
                try {
                    Object v = rc.getAccessor().invoke(o);
                    sb.append(rc.getName()).append('=').append(v == null ? "" : String.valueOf(v).replace('\n', ' ')).append('\n');
                } catch (ReflectiveOperationException ignored) {
                }
            }
            return sb.toString();
        }
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            try {
                Object v = f.get(o);
                sb.append(f.getName()).append('=').append(v == null ? "" : String.valueOf(v).replace('\n', ' ')).append('\n');
            } catch (IllegalAccessException ignored) {
            }
        }
        return sb.toString();
    }

    private static String lastHash(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT entry_hash FROM short_term_audit_log WHERE id = (SELECT MAX(id) FROM short_term_audit_log)")) {
            return rs.next() ? trim(rs.getString(1)) : null;
        }
    }

    static String hash(String prev, String table, long id, String action, String user, LocalDateTime at, String o, String n) {
        String s = String.join("\u001f", nz(prev), nz(table), String.valueOf(id), nz(action), nz(user),
                at.truncatedTo(ChronoUnit.MILLIS).toString(), nz(o), nz(n));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null || b.isEmpty() : a.equals(b);
    }
}
