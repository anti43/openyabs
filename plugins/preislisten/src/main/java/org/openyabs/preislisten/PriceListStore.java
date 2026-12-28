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
package org.openyabs.preislisten;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mpv5.db.common.DatabaseConnection;
import mpv5.globals.GlobalSettings;
import org.openyabs.preislisten.PriceRules.Entry;
import org.openyabs.preislisten.PriceRules.PriceList;

/**
 * The tables of the plugin (pl_*) and its settings. Portable SQL for H2,
 * Derby, MySQL / MariaDB and PostgreSQL; the connection belongs to YaBS and is
 * never closed here.
 */
final class PriceListStore {

    static final int SCHEMA_VERSION = 1;

    private PriceListStore() {
    }

    // ------------------------------------------------------------- settings
    static final class Settings {

        private static final String PREFIX = "pricelists.";

        String mailSubject = "";
        String mailText = "";
        String closing = "";
        int remindDays = 30;

        static Settings load() {
            Settings s = new Settings();
            s.mailSubject = get("mailsubject");
            s.mailText = get("mailtext");
            s.closing = get("closing");
            try {
                s.remindDays = Integer.parseInt(get("reminddays"));
            } catch (NumberFormatException e) {
                //not set: the default
            }
            return s;
        }

        private static String get(String key) {
            String v = GlobalSettings.hasProperty(PREFIX + key) ? GlobalSettings.getProperty(PREFIX + key) : null;
            return v == null || "null".equals(v) ? "" : v;
        }

        void save() {
            GlobalSettings.setProperty(PREFIX + "mailsubject", mailSubject);
            GlobalSettings.setProperty(PREFIX + "mailtext", mailText);
            GlobalSettings.setProperty(PREFIX + "closing", closing);
            GlobalSettings.setProperty(PREFIX + "reminddays", String.valueOf(Math.max(0, remindDays)));
            GlobalSettings.save();
        }
    }

    // ------------------------------------------------------------- database
    static boolean hasDatabase() {
        try {
            DatabaseConnection dc = DatabaseConnection.getConnector();
            return dc != null && dc.getConnection() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    static Connection connection() throws SQLException {
        DatabaseConnection dc = DatabaseConnection.getConnector();
        Connection c = dc == null ? null : dc.getConnection();
        if (c == null) {
            throw new SQLException("No active database connection");
        }
        return c;
    }

    static void initSchema(Connection c) throws SQLException {
        create(c, "CREATE TABLE pl_schema_version (version INTEGER NOT NULL PRIMARY KEY, applied_at VARCHAR(32) NOT NULL)");
        create(c, "CREATE TABLE pl_lists ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "list_name VARCHAR(250) NOT NULL, "
                + "status VARCHAR(16) NOT NULL, "
                + "valid_from VARCHAR(10), "
                + "valid_to VARCHAR(10), "
                + "discount DECIMAL(9,4), "
                + "decimals INTEGER DEFAULT 2 NOT NULL, "
                + "gross INTEGER DEFAULT 0 NOT NULL, "
                + "show_standard INTEGER DEFAULT 0 NOT NULL, "
                + "note VARCHAR(2000), "
                + "replaces_id INTEGER DEFAULT 0 NOT NULL)");
        create(c, "CREATE TABLE pl_groups ("
                + "list_id INTEGER NOT NULL, "
                + "group_id INTEGER NOT NULL, "
                + "discount DECIMAL(9,4) NOT NULL, "
                + "PRIMARY KEY (list_id, group_id))");
        create(c, "CREATE TABLE pl_prices ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "list_id INTEGER NOT NULL, "
                + "product_id INTEGER NOT NULL, "
                + "min_qty DECIMAL(18,4) NOT NULL, "
                + "price DECIMAL(18,6), "
                + "discount DECIMAL(9,4), "
                + "UNIQUE (list_id, product_id, min_qty))");
        create(c, "CREATE TABLE pl_customers ("
                + "contact_id INTEGER NOT NULL, "
                + "list_id INTEGER NOT NULL, "
                + "rank_no INTEGER DEFAULT 0 NOT NULL, "
                + "PRIMARY KEY (contact_id, list_id))");
        create(c, "CREATE TABLE pl_sent ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "list_id INTEGER NOT NULL, "
                + "contact_id INTEGER NOT NULL, "
                + "sent_at VARCHAR(19) NOT NULL, "
                + "recipient VARCHAR(500), "
                + "digest VARCHAR(64) NOT NULL, "
                + "file_name VARCHAR(250))");
        try (PreparedStatement ps = c.prepareStatement("SELECT version FROM pl_schema_version WHERE version = ?")) {
            ps.setInt(1, SCHEMA_VERSION);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return;
                }
            }
        }
        update(c, "INSERT INTO pl_schema_version (version, applied_at) VALUES (?, ?)", SCHEMA_VERSION, LocalDate.now().toString());
    }

    private static void create(Connection c, String ddl) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.executeUpdate(ddl);
        } catch (SQLException e) {
            String state = String.valueOf(e.getSQLState());
            String msg = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
            //H2, MySQL: 42S01, Derby: X0Y32, PostgreSQL: 42P07
            if (!state.equals("42S01") && !state.equals("X0Y32") && !state.equals("42P07") && !msg.contains("already exists")) {
                throw e;
            }
        }
    }

    private static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                Object a = args[i];
                if (a == null) {
                    //empty are only price or discount of pl_prices, else texts and dates
                    ps.setNull(i + 1, sql.contains("pl_prices") ? java.sql.Types.DECIMAL : java.sql.Types.VARCHAR);
                } else if (a instanceof BigDecimal) {
                    ps.setBigDecimal(i + 1, (BigDecimal) a);
                } else if (a instanceof Integer) {
                    ps.setInt(i + 1, (Integer) a);
                } else {
                    ps.setString(i + 1, a.toString());
                }
            }
            return ps.executeUpdate();
        }
    }

    private static int nextId(Connection c, String table) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT MAX(id) FROM " + table)) {
            return rs.next() ? rs.getInt(1) + 1 : 1;
        }
    }

    // ------------------------------------------------------------- lists
    private static final String LIST = "l.id, l.list_name, l.status, l.valid_from, l.valid_to, l.discount, l.decimals, "
            + "l.gross, l.show_standard, l.note, l.replaces_id";

    private static List<PriceList> lists(Connection c, String rest, int... args) throws SQLException {
        Map<Integer, PriceList> m = new LinkedHashMap<Integer, PriceList>();
        try (PreparedStatement ps = c.prepareStatement("SELECT " + LIST + " FROM pl_lists l " + rest)) {
            for (int i = 0; i < args.length; i++) {
                ps.setInt(i + 1, args[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    PriceList l = new PriceList();
                    l.id = rs.getInt(1);
                    l.name = text(rs.getString(2));
                    l.status = text(rs.getString(3));
                    l.validFrom = date(rs.getString(4));
                    l.validTo = date(rs.getString(5));
                    l.discount = plain(rs.getBigDecimal(6));
                    l.decimals = rs.getInt(7);
                    l.gross = rs.getInt(8) != 0;
                    l.showStandard = rs.getInt(9) != 0;
                    l.note = text(rs.getString(10));
                    l.replacesId = rs.getInt(11);
                    m.put(l.id, l);
                }
            }
        }
        for (PriceList l : m.values()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT group_id, discount FROM pl_groups WHERE list_id = ?")) {
                ps.setInt(1, l.id);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        l.groups.put(rs.getInt(1), plain(rs.getBigDecimal(2)));
                    }
                }
            }
        }
        return new ArrayList<PriceList>(m.values());
    }

    static List<PriceList> all(Connection c) throws SQLException {
        return lists(c, "ORDER BY l.list_name, l.valid_from, l.id");
    }

    /**
     * @return the list, null if it is gone
     */
    static PriceList load(Connection c, int id) throws SQLException {
        List<PriceList> l = lists(c, "WHERE l.id = ?", id);
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * @return all lists of the customer in the order of their priority
     */
    static List<PriceList> ofCustomer(Connection c, int contactId) throws SQLException {
        return lists(c, "INNER JOIN pl_customers k ON k.list_id = l.id WHERE k.contact_id = ? ORDER BY k.rank_no, l.valid_from DESC, l.id DESC", contactId);
    }

    /**
     * Saves the list with its group discounts; a new list gets its id
     */
    static synchronized void save(Connection c, PriceList l) throws SQLException {
        Object[] v = {cut(l.name, 250), l.status, iso(l.validFrom), iso(l.validTo), l.decimals, l.gross ? 1 : 0, l.showStandard ? 1 : 0, cut(l.note, 2000), l.replacesId};
        if (l.id <= 0) {
            l.id = nextId(c, "pl_lists");
            update(c, "INSERT INTO pl_lists (list_name, status, valid_from, valid_to, decimals, gross, show_standard, note, replaces_id, id) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", with(v, l.id));
        } else {
            update(c, "UPDATE pl_lists SET list_name = ?, status = ?, valid_from = ?, valid_to = ?, decimals = ?, gross = ?, "
                    + "show_standard = ?, note = ?, replaces_id = ? WHERE id = ?", with(v, l.id));
        }
        if (l.discount == null) {
            update(c, "UPDATE pl_lists SET discount = NULL WHERE id = ?", l.id);
        } else {
            update(c, "UPDATE pl_lists SET discount = ? WHERE id = ?", l.discount, l.id);
        }
        update(c, "DELETE FROM pl_groups WHERE list_id = ?", l.id);
        for (Map.Entry<Integer, BigDecimal> g : l.groups.entrySet()) {
            if (g.getValue() != null) {
                update(c, "INSERT INTO pl_groups (list_id, group_id, discount) VALUES (?, ?, ?)", l.id, g.getKey(), g.getValue());
            }
        }
    }

    private static Object[] with(Object[] v, Object last) {
        Object[] r = java.util.Arrays.copyOf(v, v.length + 1);
        r[v.length] = last;
        return r;
    }

    static synchronized void delete(Connection c, int listId) throws SQLException {
        for (String t : new String[]{"pl_prices", "pl_groups", "pl_customers", "pl_sent"}) {
            update(c, "DELETE FROM " + t + " WHERE list_id = ?", listId);
        }
        update(c, "UPDATE pl_lists SET replaces_id = 0 WHERE replaces_id = ?", listId);
        update(c, "DELETE FROM pl_lists WHERE id = ?", listId);
    }

    // ------------------------------------------------------------- prices
    /**
     * @param productId 0: all products
     * @return product id to its entries, lowest quantity first
     */
    static Map<Integer, List<Entry>> entries(Connection c, int listId, int productId) throws SQLException {
        Map<Integer, List<Entry>> m = new HashMap<Integer, List<Entry>>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, product_id, min_qty, price, discount FROM pl_prices WHERE list_id = ?"
                + (productId > 0 ? " AND product_id = ?" : "") + " ORDER BY product_id, min_qty")) {
            ps.setInt(1, listId);
            if (productId > 0) {
                ps.setInt(2, productId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Entry e = new Entry(rs.getInt(2), plain(rs.getBigDecimal(3)), plain(rs.getBigDecimal(4)), plain(rs.getBigDecimal(5)));
                    e.id = rs.getInt(1);
                    m.computeIfAbsent(e.productId, k -> new ArrayList<Entry>()).add(e);
                }
            }
        }
        return m;
    }

    /**
     * Saves the price of a product from a minimum quantity on, replacing the
     * one of the same quantity
     */
    static synchronized void put(Connection c, int listId, Entry e) throws SQLException {
        remove(c, listId, e.productId, e.minimum);
        if (e.price == null && e.discount == null) {
            return;
        }
        e.id = nextId(c, "pl_prices");
        update(c, "INSERT INTO pl_prices (id, list_id, product_id, min_qty, price, discount) VALUES (?, ?, ?, ?, ?, ?)",
                e.id, listId, e.productId, e.minimum, e.price, e.price == null ? e.discount : null);
    }

    static synchronized void remove(Connection c, int listId, int productId, BigDecimal minimum) throws SQLException {
        update(c, "DELETE FROM pl_prices WHERE list_id = ? AND product_id = ? AND min_qty = ?", listId, productId, minimum);
    }

    // ------------------------------------------------------------- customers
    static List<Integer> customers(Connection c, int listId) throws SQLException {
        List<Integer> l = new ArrayList<Integer>();
        try (PreparedStatement ps = c.prepareStatement("SELECT contact_id FROM pl_customers WHERE list_id = ? ORDER BY contact_id")) {
            ps.setInt(1, listId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    l.add(rs.getInt(1));
                }
            }
        }
        return l;
    }

    /**
     * Gives the customer the list; the list added last has priority
     */
    static synchronized void assign(Connection c, int listId, int contactId) throws SQLException {
        if (customers(c, listId).contains(contactId)) {
            return;
        }
        int rank = 0;
        try (PreparedStatement ps = c.prepareStatement("SELECT MIN(rank_no) FROM pl_customers WHERE contact_id = ?")) {
            ps.setInt(1, contactId);
            try (ResultSet rs = ps.executeQuery()) {
                rank = rs.next() ? rs.getInt(1) - 1 : 0;
            }
        }
        update(c, "INSERT INTO pl_customers (contact_id, list_id, rank_no) VALUES (?, ?, ?)", contactId, listId, rank);
    }

    static void unassign(Connection c, int listId, int contactId) throws SQLException {
        update(c, "DELETE FROM pl_customers WHERE list_id = ? AND contact_id = ?", listId, contactId);
    }

    /**
     * @param listIds the lists of the customer, highest priority first
     */
    static void order(Connection c, int contactId, List<Integer> listIds) throws SQLException {
        for (int i = 0; i < listIds.size(); i++) {
            update(c, "UPDATE pl_customers SET rank_no = ? WHERE contact_id = ? AND list_id = ?", i, contactId, listIds.get(i));
        }
    }

    /**
     * Copies prices and customers (with their priority) to another list
     */
    static synchronized void copyInto(Connection c, int fromList, int toList, boolean customers) throws SQLException {
        for (List<Entry> l : entries(c, fromList, 0).values()) {
            for (Entry e : l) {
                put(c, toList, new Entry(e.productId, e.minimum, e.price, e.discount));
            }
        }
        if (customers) {
            update(c, "INSERT INTO pl_customers (contact_id, list_id, rank_no) SELECT contact_id, " + toList
                    + ", rank_no FROM pl_customers WHERE list_id = ?", fromList);
        }
    }

    /**
     * @return list id to {products with a price, customers, customers who got the list}
     */
    static Map<Integer, int[]> counts(Connection c) throws SQLException {
        Map<Integer, int[]> m = new HashMap<Integer, int[]>();
        String[] sql = {"SELECT list_id, COUNT(DISTINCT product_id) FROM pl_prices GROUP BY list_id",
            "SELECT list_id, COUNT(*) FROM pl_customers GROUP BY list_id",
            "SELECT k.list_id, COUNT(DISTINCT k.contact_id) FROM pl_customers k INNER JOIN pl_sent s "
            + "ON s.list_id = k.list_id AND s.contact_id = k.contact_id GROUP BY k.list_id"};
        for (int i = 0; i < sql.length; i++) {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql[i])) {
                while (rs.next()) {
                    m.computeIfAbsent(rs.getInt(1), k -> new int[3])[i] = rs.getInt(2);
                }
            }
        }
        return m;
    }

    // ------------------------------------------------------------- sent
    static final class Sent {

        int id;
        int listId;
        int contactId;
        LocalDateTime at;
        String recipient = "";
        String digest = "";
        String file = "";
    }

    static synchronized void addSent(Connection c, Sent s) throws SQLException {
        s.id = nextId(c, "pl_sent");
        update(c, "INSERT INTO pl_sent (id, list_id, contact_id, sent_at, recipient, digest, file_name) VALUES (?, ?, ?, ?, ?, ?, ?)",
                s.id, s.listId, s.contactId, s.at.truncatedTo(ChronoUnit.SECONDS).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")),
                cut(s.recipient, 500), s.digest, s.file);
    }

    /**
     * @param listId 0: all lists
     * @param contactId 0: all customers
     * @return newest first
     */
    static List<Sent> sent(Connection c, int listId, int contactId) throws SQLException {
        List<Sent> l = new ArrayList<Sent>();
        String where = (listId > 0 ? " AND list_id = " + listId : "") + (contactId > 0 ? " AND contact_id = " + contactId : "");
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT id, list_id, contact_id, sent_at, recipient, digest, file_name FROM pl_sent WHERE id > 0" + where + " ORDER BY id DESC")) {
            while (rs.next()) {
                Sent s = new Sent();
                s.id = rs.getInt(1);
                s.listId = rs.getInt(2);
                s.contactId = rs.getInt(3);
                s.at = LocalDateTime.parse(rs.getString(4));
                s.recipient = text(rs.getString(5));
                s.digest = text(rs.getString(6));
                s.file = text(rs.getString(7));
                l.add(s);
            }
        }
        return l;
    }

    static void deleteCustomer(Connection c, int contactId) throws SQLException {
        update(c, "DELETE FROM pl_customers WHERE contact_id = ?", contactId);
        update(c, "DELETE FROM pl_sent WHERE contact_id = ?", contactId);
    }

    // ------------------------------------------------------------- helpers
    private static String text(String s) {
        return s == null ? "" : s;
    }

    private static String cut(String s, int max) {
        String t = text(s).trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String iso(LocalDate d) {
        return d == null ? null : d.toString();
    }

    private static LocalDate date(String s) {
        return s == null || s.trim().isEmpty() ? null : LocalDate.parse(s.trim());
    }

    /**
     * 10.0000 as 10.00: the database fills up the scale
     */
    static BigDecimal plain(BigDecimal d) {
        if (d == null) {
            return null;
        }
        BigDecimal s = d.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }
}
