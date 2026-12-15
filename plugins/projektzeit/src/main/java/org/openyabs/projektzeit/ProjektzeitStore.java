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
package org.openyabs.projektzeit;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import mpv5.db.common.DatabaseConnection;

/**
 * The tables of the project time plugin: projects ({@code pz_projects}), the
 * employees assigned to them ({@code pz_members}) and the hours booked on them
 * ({@code pz_entries}). Only hours per project and day, no working time
 * recording (start, end, breaks).
 */
public final class ProjektzeitStore {

    private ProjektzeitStore() {
    }

    public static final class Project {

        public int id;
        public String name = "";
        public int contactId;
        public int itemId;
        public BigDecimal rate = BigDecimal.ZERO;
        public boolean closed;
        // joined
        public String contactName = "";
        public String itemNumber = "";

        @Override
        public String toString() {
            return name + (itemNumber.isEmpty() ? "" : " (" + itemNumber + ")") + (closed ? " ✓" : "");
        }
    }

    public static final class Entry {

        public int id;
        public int projectId;
        public int userId;
        public String date = "";
        public BigDecimal hours = BigDecimal.ZERO;
        public String activity = "";
        public boolean billed;
        // joined
        public String userName = "";
    }

    public static final class UserRef {

        public int id;
        public String name = "";

        @Override
        public String toString() {
            return name;
        }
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
        createTable(conn, "CREATE TABLE pz_projects ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "name VARCHAR(255) NOT NULL, "
                + "contact_id INTEGER NOT NULL DEFAULT 0, "
                + "item_id INTEGER NOT NULL DEFAULT 0, "
                + "rate DECIMAL(10,2) NOT NULL DEFAULT 0, "
                + "closed INTEGER NOT NULL DEFAULT 0"
                + ")");
        createTable(conn, "CREATE TABLE pz_members ("
                + "project_id INTEGER NOT NULL, "
                + "user_id INTEGER NOT NULL, "
                + "PRIMARY KEY (project_id, user_id)"
                + ")");
        createTable(conn, "CREATE TABLE pz_entries ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "project_id INTEGER NOT NULL, "
                + "user_id INTEGER NOT NULL, "
                + "work_date VARCHAR(10) NOT NULL, "
                + "hours DECIMAL(8,2) NOT NULL, "
                + "activity VARCHAR(500), "
                + "billed INTEGER NOT NULL DEFAULT 0"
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

    static synchronized int nextId(Connection conn, String table) throws SQLException {
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT MAX(id) FROM " + table)) {
            return rs.next() ? rs.getInt(1) + 1 : 1;
        }
    }

    // ------------------------------------------------------------ projects
    private static final String PROJECT_SELECT = "SELECT p.id, p.name, p.contact_id, p.item_id, p.rate, p.closed, "
            + "c.cname, i.cnumber FROM pz_projects p "
            + "LEFT JOIN contacts c ON c.ids = p.contact_id "
            + "LEFT JOIN items i ON i.ids = p.item_id ";

    public static List<Project> projects(Connection conn, boolean withClosed) throws SQLException {
        List<Project> list = new ArrayList<Project>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(PROJECT_SELECT + (withClosed ? "" : "WHERE p.closed = 0 ") + "ORDER BY p.name")) {
            while (rs.next()) {
                list.add(readProject(rs));
            }
        }
        return list;
    }

    /**
     * @return the open project of one of these documents (an invoice and the
     * order it was made from), null if none
     */
    public static Project projectOf(Connection conn, int... itemIds) throws SQLException {
        for (int itemId : itemIds) {
            if (itemId <= 0) {
                continue;
            }
            try (PreparedStatement ps = conn.prepareStatement(PROJECT_SELECT + "WHERE p.item_id = ? ORDER BY p.closed, p.id DESC")) {
                ps.setInt(1, itemId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return readProject(rs);
                    }
                }
            }
        }
        return null;
    }

    private static Project readProject(ResultSet rs) throws SQLException {
        Project p = new Project();
        p.id = rs.getInt(1);
        p.name = nn(rs.getString(2));
        p.contactId = rs.getInt(3);
        p.itemId = rs.getInt(4);
        p.rate = rs.getBigDecimal(5);
        p.closed = rs.getInt(6) != 0;
        p.contactName = nn(rs.getString(7));
        p.itemNumber = nn(rs.getString(8));
        return p;
    }

    /**
     * Inserts (id 0) or updates the project
     */
    public static void save(Connection conn, Project p) throws SQLException {
        boolean insert = p.id <= 0;
        if (insert) {
            p.id = nextId(conn, "pz_projects");
        }
        try (PreparedStatement ps = conn.prepareStatement(insert
                ? "INSERT INTO pz_projects (name, contact_id, item_id, rate, closed, id) VALUES (?, ?, ?, ?, ?, ?)"
                : "UPDATE pz_projects SET name = ?, contact_id = ?, item_id = ?, rate = ?, closed = ? WHERE id = ?")) {
            ps.setString(1, p.name.trim());
            ps.setInt(2, p.contactId);
            ps.setInt(3, p.itemId);
            ps.setBigDecimal(4, p.rate == null ? BigDecimal.ZERO : p.rate);
            ps.setInt(5, p.closed ? 1 : 0);
            ps.setInt(6, p.id);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------ members
    public static List<UserRef> users(Connection conn) throws SQLException {
        List<UserRef> list = new ArrayList<UserRef>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT ids, cname, fullname FROM users ORDER BY cname")) {
            while (rs.next()) {
                UserRef u = new UserRef();
                u.id = rs.getInt(1);
                String full = nn(rs.getString(3)).trim();
                u.name = full.isEmpty() ? nn(rs.getString(2)) : full;
                list.add(u);
            }
        }
        return list;
    }

    public static List<Integer> members(Connection conn, int projectId) throws SQLException {
        List<Integer> list = new ArrayList<Integer>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT user_id FROM pz_members WHERE project_id = ?")) {
            ps.setInt(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(rs.getInt(1));
                }
            }
        }
        return list;
    }

    public static void setMembers(Connection conn, int projectId, List<Integer> userIds) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM pz_members WHERE project_id = ?")) {
            ps.setInt(1, projectId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO pz_members (project_id, user_id) VALUES (?, ?)")) {
            for (Integer u : userIds) {
                ps.setInt(1, projectId);
                ps.setInt(2, u);
                ps.executeUpdate();
            }
        }
    }

    // ------------------------------------------------------------ entries
    public static void addEntry(Connection conn, Entry e) throws SQLException {
        e.id = nextId(conn, "pz_entries");
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO pz_entries "
                + "(id, project_id, user_id, work_date, hours, activity, billed) VALUES (?, ?, ?, ?, ?, ?, 0)")) {
            ps.setInt(1, e.id);
            ps.setInt(2, e.projectId);
            ps.setInt(3, e.userId);
            ps.setString(4, e.date);
            ps.setBigDecimal(5, e.hours);
            ps.setString(6, e.activity == null ? "" : e.activity);
            ps.executeUpdate();
        }
    }

    /**
     * Deletes an entry that is not billed yet
     *
     * @return false if it is billed (or gone)
     */
    public static boolean deleteEntry(Connection conn, int entryId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM pz_entries WHERE id = ? AND billed = 0")) {
            ps.setInt(1, entryId);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * @param onlyUnbilled true: only the entries not billed yet
     * @return oldest first
     */
    public static List<Entry> entries(Connection conn, int projectId, boolean onlyUnbilled) throws SQLException {
        List<Entry> list = new ArrayList<Entry>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT e.id, e.project_id, e.user_id, e.work_date, e.hours, "
                + "e.activity, e.billed, u.cname, u.fullname FROM pz_entries e LEFT JOIN users u ON u.ids = e.user_id "
                + "WHERE e.project_id = ? " + (onlyUnbilled ? "AND e.billed = 0 " : "") + "ORDER BY e.work_date, e.id")) {
            ps.setInt(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Entry e = new Entry();
                    e.id = rs.getInt(1);
                    e.projectId = rs.getInt(2);
                    e.userId = rs.getInt(3);
                    e.date = nn(rs.getString(4));
                    e.hours = rs.getBigDecimal(5);
                    e.activity = nn(rs.getString(6));
                    e.billed = rs.getInt(7) != 0;
                    String full = nn(rs.getString(9)).trim();
                    e.userName = full.isEmpty() ? nn(rs.getString(8)) : full;
                    list.add(e);
                }
            }
        }
        return list;
    }

    public static void markBilled(Connection conn, int entryId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE pz_entries SET billed = 1 WHERE id = ?")) {
            ps.setInt(1, entryId);
            ps.executeUpdate();
        }
    }

    /**
     * @return the hours of the entries
     */
    public static BigDecimal sum(List<Entry> entries) {
        BigDecimal s = BigDecimal.ZERO;
        for (Entry e : entries) {
            s = s.add(e.hours);
        }
        return s;
    }

    /**
     * Finds a document by its number, orders first, then the newest
     *
     * @return its id and the id of its customer, null if not found
     */
    public static int[] findItem(Connection conn, String number) throws SQLException {
        if (number == null || number.trim().isEmpty()) {
            return null;
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT ids, contactsids FROM items WHERE cnumber = ? "
                + "ORDER BY CASE WHEN inttype = 1 THEN 0 ELSE 1 END, ids DESC")) {
            ps.setString(1, number.trim());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new int[]{rs.getInt(1), rs.getInt(2)} : null;
            }
        }
    }

    static String nn(String s) {
        return s == null ? "" : s;
    }
}
