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
package org.openyabs.onthego;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import mpv5.db.common.DatabaseConnection;

/**
 * The tables of YaBS on the go: the web pages ({@code otg_pages}), the actions
 * the pages may run ({@code otg_actions}) and the access tokens of the users
 * ({@code otg_tokens}).
 * <p>
 * An action is SQL with named parameters ({@code :name}). The values come from
 * the request, except {@code :user_id} (the user of the token),
 * {@code :today} (yyyy-mm-dd) and {@code :nextid_<table>} (the next free id of
 * the table). Several statements are separated by a {@code ;} at the end of a
 * line. The pages can only run these actions, never their own SQL.
 */
public final class OnTheGoStore {

    /**
     * The most rows an action returns
     */
    public static final int MAX_ROWS = 200;
    private static final Pattern PARAM = Pattern.compile("(?<![:\\w]):([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private OnTheGoStore() {
    }

    public static final class Token {

        public int id;
        public int userId;
        public String userName = "";
        public String label = "";
        public String created = "";
        public boolean revoked;
    }

    /**
     * What an action returned
     */
    public static final class Result {

        public List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        public int updated;
    }

    // ------------------------------------------------------------ connection
    public static boolean hasDatabase() {
        try {
            DatabaseConnection dc = DatabaseConnection.getConnector();
            return dc != null && dc.getConnection() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Connection connection() throws SQLException {
        DatabaseConnection dc = DatabaseConnection.getConnector();
        Connection c = dc == null ? null : dc.getConnection();
        if (c == null) {
            throw new SQLException("No active database connection");
        }
        return c;
    }

    // ------------------------------------------------------------ schema
    public static void initSchema(Connection conn) throws SQLException {
        //long text: CLOB (H2, Derby), TEXT (MySQL, PostgreSQL)
        String ddl = "CREATE TABLE otg_pages (name VARCHAR(64) NOT NULL PRIMARY KEY, content %s)";
        try {
            createTable(conn, String.format(ddl, "CLOB"));
        } catch (SQLException e) {
            createTable(conn, String.format(ddl, "TEXT"));
        }
        createTable(conn, "CREATE TABLE otg_actions ("
                + "name VARCHAR(64) NOT NULL PRIMARY KEY, "
                + "sql_text VARCHAR(4000) NOT NULL"
                + ")");
        createTable(conn, "CREATE TABLE otg_tokens ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "user_id INTEGER NOT NULL, "
                + "token_hash VARCHAR(64) NOT NULL, "
                + "label VARCHAR(128), "
                + "created VARCHAR(19) NOT NULL, "
                + "revoked INTEGER NOT NULL DEFAULT 0"
                + ")");
    }

    private static void createTable(Connection conn, String ddl) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate(ddl);
        } catch (SQLException e) {
            String state = e.getSQLState() == null ? "" : e.getSQLState();
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
            if (state.equals("42S01") || state.equals("X0Y32") || state.equals("42P07")
                    || msg.contains("already exists")) {
                return;
            }
            throw e;
        }
    }

    public static boolean hasTable(Connection conn, String table) {
        try (Statement st = conn.createStatement()) {
            st.executeQuery("SELECT 1 FROM " + table + " WHERE 1 = 0").close();
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    static synchronized int nextId(Connection conn, String table) throws SQLException {
        if (!table.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new SQLException("Invalid table: " + table);
        }
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT MAX(id) FROM " + table)) {
            return rs.next() ? rs.getInt(1) + 1 : 1;
        }
    }

    public static boolean validName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    // ------------------------------------------------------------ pages and actions
    /**
     * @return the page, null if there is none
     */
    public static String page(Connection conn, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT content FROM otg_pages WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public static void putPage(Connection conn, String name, String content) throws SQLException {
        delete(conn, "otg_pages", name);
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO otg_pages (name, content) VALUES (?, ?)")) {
            ps.setString(1, name);
            ps.setString(2, content);
            ps.executeUpdate();
        }
    }

    /**
     * @return the SQL of the action, null if there is none
     */
    public static String action(Connection conn, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT sql_text FROM otg_actions WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public static void putAction(Connection conn, String name, String sql) throws SQLException {
        delete(conn, "otg_actions", name);
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO otg_actions (name, sql_text) VALUES (?, ?)")) {
            ps.setString(1, name);
            ps.setString(2, sql.trim());
            ps.executeUpdate();
        }
    }

    private static void delete(Connection conn, String table, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + table + " WHERE name = ?")) {
            ps.setString(1, name);
            ps.executeUpdate();
        }
    }

    /**
     * The pages and actions shipped with the plugin. An action is a block of
     * {@code actions.sql} that starts with {@code -- name: <name>}; with
     * {@code -- needs: <table>} it is only set up if the table exists (the
     * table of another plugin).
     */
    public static final String[] PAGES = {"index", "warehouse", "times", "app.js", "app.css"};

    /**
     * Sets up the shipped pages and actions
     *
     * @param overwrite false: only the missing ones (changes in the database
     * stay); true: replace them
     * @return the number of pages and actions written
     */
    public static int install(Connection conn, boolean overwrite) throws SQLException, IOException {
        int n = 0;
        for (String p : PAGES) {
            if (overwrite || page(conn, p) == null) {
                putPage(conn, p, resource("pages/" + p + (p.contains(".") ? "" : ".html")));
                n++;
            }
        }
        for (Map.Entry<String, String[]> a : parseActions(resource("actions.sql")).entrySet()) {
            String needs = a.getValue()[0];
            if (needs != null && !hasTable(conn, needs)) {
                continue;
            }
            if (overwrite || action(conn, a.getKey()) == null) {
                putAction(conn, a.getKey(), a.getValue()[1]);
                n++;
            }
        }
        return n;
    }

    /**
     * @return name -&gt; {needed table or null, SQL}
     */
    static Map<String, String[]> parseActions(String text) {
        Map<String, String[]> map = new LinkedHashMap<String, String[]>();
        String name = null;
        String needs = null;
        StringBuilder sql = new StringBuilder();
        for (String line : (text + "\n-- name: \n").split("\r?\n")) {
            String t = line.trim();
            if (t.startsWith("-- name:")) {
                if (name != null && !name.isEmpty()) {
                    map.put(name, new String[]{needs, sql.toString().trim()});
                }
                name = t.substring(8).trim();
                needs = null;
                sql.setLength(0);
            } else if (t.startsWith("-- needs:")) {
                needs = t.substring(9).trim();
            } else if (!t.startsWith("--")) {
                sql.append(line).append('\n');
            }
        }
        return map;
    }

    static String resource(String path) throws IOException {
        try (InputStream in = OnTheGoStore.class.getResourceAsStream("/org/openyabs/onthego/" + path)) {
            if (in == null) {
                throw new IOException("Missing resource " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------ running actions
    /**
     * Runs an action
     *
     * @param conn
     * @param sql the SQL of the action
     * @param userId the user of the token
     * @param params the values of the request (user_id and nextid_* are
     * ignored)
     * @return the rows of the last SELECT and the number of changed rows
     */
    public static Result run(Connection conn, String sql, int userId, Map<String, String> params) throws SQLException {
        Result result = new Result();
        for (String statement : sql.split(";\\s*(\\r?\\n|$)")) {
            if (statement.trim().isEmpty()) {
                continue;
            }
            List<Object> values = new ArrayList<Object>();
            Matcher m = PARAM.matcher(statement);
            StringBuffer jdbc = new StringBuffer();
            while (m.find()) {
                values.add(value(conn, m.group(1), userId, params));
                m.appendReplacement(jdbc, "?");
            }
            m.appendTail(jdbc);
            try (PreparedStatement ps = conn.prepareStatement(jdbc.toString())) {
                ps.setMaxRows(MAX_ROWS);
                for (int i = 0; i < values.size(); i++) {
                    ps.setObject(i + 1, values.get(i));
                }
                if (ps.execute()) {
                    result.rows = rows(ps.getResultSet());
                } else {
                    result.updated += Math.max(0, ps.getUpdateCount());
                }
            }
        }
        return result;
    }

    private static Object value(Connection conn, String name, int userId, Map<String, String> params) throws SQLException {
        if (name.equals("user_id")) {
            return userId;
        }
        if (name.equals("today")) {
            return LocalDate.now().toString();
        }
        if (name.startsWith("nextid_")) {
            return nextId(conn, name.substring(7));
        }
        return typed(params.get(name));
    }

    /**
     * Numbers as numbers (some databases do not compare a number column with
     * text), everything else as text
     */
    static Object typed(String v) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        if (t.matches("-?\\d{1,9}")) {
            return Integer.valueOf(t);
        }
        if (t.matches("-?\\d{1,15}(\\.\\d+)?")) {
            return new BigDecimal(t);
        }
        return v;
    }

    private static List<Map<String, Object>> rows(ResultSet rs) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        try (ResultSet r = rs) {
            ResultSetMetaData md = r.getMetaData();
            while (r.next()) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    row.put(md.getColumnLabel(i).toLowerCase(), r.getObject(i));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    // ------------------------------------------------------------ tokens
    /**
     * Creates an access for a user
     *
     * @return the token (only now: the database keeps its hash)
     */
    public static String createToken(Connection conn, int userId, String label) throws SQLException {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO otg_tokens "
                + "(id, user_id, token_hash, label, created, revoked) VALUES (?, ?, ?, ?, ?, 0)")) {
            ps.setInt(1, nextId(conn, "otg_tokens"));
            ps.setInt(2, userId);
            ps.setString(3, hash(token));
            ps.setString(4, label == null ? "" : label);
            ps.setString(5, LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
            ps.executeUpdate();
        }
        return token;
    }

    /**
     * @return the user of the token, 0 if it is unknown or revoked
     */
    public static int userOf(Connection conn, String token) throws SQLException {
        if (token == null || token.trim().length() < 16) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT user_id FROM otg_tokens WHERE token_hash = ? AND revoked = 0")) {
            ps.setString(1, hash(token.trim()));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public static List<Token> tokens(Connection conn) throws SQLException {
        List<Token> list = new ArrayList<Token>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT t.id, t.user_id, u.cname, t.label, t.created, t.revoked "
                        + "FROM otg_tokens t LEFT JOIN users u ON u.ids = t.user_id ORDER BY t.id DESC")) {
            while (rs.next()) {
                Token t = new Token();
                t.id = rs.getInt(1);
                t.userId = rs.getInt(2);
                t.userName = rs.getString(3) == null ? "" : rs.getString(3);
                t.label = rs.getString(4) == null ? "" : rs.getString(4);
                t.created = rs.getString(5);
                t.revoked = rs.getInt(6) != 0;
                list.add(t);
            }
        }
        return list;
    }

    public static void revoke(Connection conn, int tokenId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE otg_tokens SET revoked = 1 WHERE id = ?")) {
            ps.setInt(1, tokenId);
            ps.executeUpdate();
        }
    }

    static String hash(String token) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : d) {
                sb.append(String.format("%02x", x));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @return the user name
     */
    public static String userName(Connection conn, int userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT cname, fullname FROM users WHERE ids = ?")) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return "";
                }
                String full = rs.getString(2) == null ? "" : rs.getString(2).trim();
                return full.isEmpty() ? rs.getString(1) : full;
            }
        }
    }
}
