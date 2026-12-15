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
package org.openyabs.warehouse;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import mpv5.db.common.DatabaseConnection;

/**
 * The tables of the warehouse plugin: storage locations ({@code warehouse_locations})
 * and stock movements ({@code warehouse_moves}). Every movement is one row with a
 * signed quantity, so the stock of a location is the sum of its rows. Bookings
 * in and out also change the stock of the product ({@code products.stockvalue}),
 * transfers between locations do not.
 */
public final class WarehouseStore {

    public static final String IN = "IN";
    public static final String OUT = "OUT";
    public static final String TRANSFER = "TRANSFER";

    private WarehouseStore() {
    }

    /**
     * A storage location (warehouse, van ...)
     */
    public static final class Location {

        public int id;
        public String name = "";

        @Override
        public String toString() {
            return name;
        }
    }

    /**
     * A stock movement, as shown in the list
     */
    public static final class Move {

        public int id;
        public int productId;
        public int locationId;
        public BigDecimal quantity = BigDecimal.ZERO;
        public String kind = OUT;
        public int userId;
        public int itemId;
        public String date = "";
        public String note = "";
        public boolean billed;
        // joined for the list
        public String productNumber = "";
        public String productName = "";
        public String locationName = "";
        public String userName = "";
        public String itemNumber = "";
    }

    /**
     * Stock of a product at a location
     */
    public static final class Stock {

        public int productId;
        public String productNumber = "";
        public String productName = "";
        public String locationName = "";
        public BigDecimal quantity = BigDecimal.ZERO;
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
    /**
     * @param defaultLocation the name of the location set up on the first
     * start (in the language of the user)
     */
    public static void initSchema(Connection conn, String defaultLocation) throws SQLException {
        createTable(conn, "CREATE TABLE warehouse_locations ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "name VARCHAR(128) NOT NULL"
                + ")");
        createTable(conn, "CREATE TABLE warehouse_moves ("
                + "id INTEGER NOT NULL PRIMARY KEY, "
                + "product_id INTEGER NOT NULL, "
                + "location_id INTEGER NOT NULL, "
                + "quantity DECIMAL(14,3) NOT NULL, "
                + "kind VARCHAR(16) NOT NULL, "
                + "user_id INTEGER NOT NULL DEFAULT 0, "
                + "item_id INTEGER NOT NULL DEFAULT 0, "
                + "move_date VARCHAR(10) NOT NULL, "
                + "note VARCHAR(500), "
                + "billed INTEGER NOT NULL DEFAULT 0"
                + ")");
        if (locations(conn).isEmpty()) {
            addLocation(conn, defaultLocation);
        }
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

    // ------------------------------------------------------------ locations
    public static List<Location> locations(Connection conn) throws SQLException {
        List<Location> list = new ArrayList<Location>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT id, name FROM warehouse_locations ORDER BY name")) {
            while (rs.next()) {
                Location l = new Location();
                l.id = rs.getInt(1);
                l.name = rs.getString(2);
                list.add(l);
            }
        }
        return list;
    }

    public static int addLocation(Connection conn, String name) throws SQLException {
        int id = nextId(conn, "warehouse_locations");
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO warehouse_locations (id, name) VALUES (?, ?)")) {
            ps.setInt(1, id);
            ps.setString(2, name.trim());
            ps.executeUpdate();
        }
        return id;
    }

    public static void renameLocation(Connection conn, int id, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE warehouse_locations SET name = ? WHERE id = ?")) {
            ps.setString(1, name.trim());
            ps.setInt(2, id);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------ bookings
    /**
     * Books stock in (quantity &gt; 0) or out of a location and changes the
     * stock of the product by the same amount
     *
     * @param conn
     * @param productId
     * @param locationId
     * @param quantity positive
     * @param kind {@link #IN} or {@link #OUT}
     * @param userId who booked
     * @param itemId the order (or other document) the material is for, 0: none
     * @param note may be empty
     * @throws SQLException
     */
    public static void book(Connection conn, int productId, int locationId, BigDecimal quantity, String kind,
            int userId, int itemId, String note) throws SQLException {
        BigDecimal signed = OUT.equals(kind) ? quantity.abs().negate() : quantity.abs();
        insertMove(conn, productId, locationId, signed, OUT.equals(kind) ? OUT : IN, userId, itemId, note);
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE products SET stockvalue = COALESCE(stockvalue, 0) + ? WHERE ids = ?")) {
            ps.setBigDecimal(1, signed);
            ps.setInt(2, productId);
            ps.executeUpdate();
        }
    }

    /**
     * Moves stock from one location to another (the stock of the product
     * stays the same)
     */
    public static void transfer(Connection conn, int productId, int fromLocation, int toLocation, BigDecimal quantity,
            int userId, String note) throws SQLException {
        insertMove(conn, productId, fromLocation, quantity.abs().negate(), TRANSFER, userId, 0, note);
        insertMove(conn, productId, toLocation, quantity.abs(), TRANSFER, userId, 0, note);
    }

    private static void insertMove(Connection conn, int productId, int locationId, BigDecimal quantity, String kind,
            int userId, int itemId, String note) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO warehouse_moves "
                + "(id, product_id, location_id, quantity, kind, user_id, item_id, move_date, note, billed) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)")) {
            ps.setInt(1, nextId(conn, "warehouse_moves"));
            ps.setInt(2, productId);
            ps.setInt(3, locationId);
            ps.setBigDecimal(4, quantity);
            ps.setString(5, kind);
            ps.setInt(6, userId);
            ps.setInt(7, itemId);
            ps.setString(8, LocalDate.now().toString());
            ps.setString(9, note == null ? "" : note);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------ lists
    private static final String MOVE_SELECT = "SELECT m.id, m.product_id, m.location_id, m.quantity, m.kind, m.user_id, "
            + "m.item_id, m.move_date, m.note, m.billed, p.cnumber, p.cname, l.name, u.cname, i.cnumber "
            + "FROM warehouse_moves m "
            + "LEFT JOIN products p ON p.ids = m.product_id "
            + "LEFT JOIN warehouse_locations l ON l.id = m.location_id "
            + "LEFT JOIN users u ON u.ids = m.user_id "
            + "LEFT JOIN items i ON i.ids = m.item_id ";

    /**
     * @param conn
     * @param locationId 0: all locations
     * @param limit the newest n movements
     * @return newest first
     */
    public static List<Move> moves(Connection conn, int locationId, int limit) throws SQLException {
        String sql = MOVE_SELECT + (locationId > 0 ? "WHERE m.location_id = ? " : "") + "ORDER BY m.id DESC";
        List<Move> list = new ArrayList<Move>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (locationId > 0) {
                ps.setInt(1, locationId);
            }
            ps.setMaxRows(limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(readMove(rs));
                }
            }
        }
        return list;
    }

    /**
     * @return the material booked out for these documents and not yet billed
     */
    public static List<Move> unbilledOut(Connection conn, int... itemIds) throws SQLException {
        List<Move> list = new ArrayList<Move>();
        for (int itemId : itemIds) {
            if (itemId <= 0) {
                continue;
            }
            try (PreparedStatement ps = conn.prepareStatement(MOVE_SELECT
                    + "WHERE m.item_id = ? AND m.kind = ? AND m.billed = 0 ORDER BY m.id")) {
                ps.setInt(1, itemId);
                ps.setString(2, OUT);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(readMove(rs));
                    }
                }
            }
        }
        return list;
    }

    public static void markBilled(Connection conn, int moveId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE warehouse_moves SET billed = 1 WHERE id = ?")) {
            ps.setInt(1, moveId);
            ps.executeUpdate();
        }
    }

    private static Move readMove(ResultSet rs) throws SQLException {
        Move m = new Move();
        m.id = rs.getInt(1);
        m.productId = rs.getInt(2);
        m.locationId = rs.getInt(3);
        m.quantity = rs.getBigDecimal(4);
        m.kind = rs.getString(5);
        m.userId = rs.getInt(6);
        m.itemId = rs.getInt(7);
        m.date = rs.getString(8);
        m.note = nn(rs.getString(9));
        m.billed = rs.getInt(10) != 0;
        m.productNumber = nn(rs.getString(11));
        m.productName = nn(rs.getString(12));
        m.locationName = nn(rs.getString(13));
        m.userName = nn(rs.getString(14));
        m.itemNumber = nn(rs.getString(15));
        return m;
    }

    /**
     * @return the stock per product and location (only rows not zero)
     */
    public static List<Stock> stock(Connection conn) throws SQLException {
        List<Stock> list = new ArrayList<Stock>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT m.product_id, p.cnumber, p.cname, l.name, SUM(m.quantity) "
                        + "FROM warehouse_moves m "
                        + "LEFT JOIN products p ON p.ids = m.product_id "
                        + "LEFT JOIN warehouse_locations l ON l.id = m.location_id "
                        + "GROUP BY m.product_id, p.cnumber, p.cname, l.name "
                        + "ORDER BY p.cnumber, l.name")) {
            while (rs.next()) {
                Stock s = new Stock();
                s.productId = rs.getInt(1);
                s.productNumber = nn(rs.getString(2));
                s.productName = nn(rs.getString(3));
                s.locationName = nn(rs.getString(4));
                s.quantity = rs.getBigDecimal(5);
                if (s.quantity != null && s.quantity.signum() != 0) {
                    list.add(s);
                }
            }
        }
        return list;
    }

    /**
     * Finds a document by its number, orders first, then the newest
     *
     * @return its id, 0 if not found
     */
    public static int findItem(Connection conn, String number) throws SQLException {
        if (number == null || number.trim().isEmpty()) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT ids FROM items WHERE cnumber = ? ORDER BY CASE WHEN inttype = 1 THEN 0 ELSE 1 END, ids DESC")) {
            ps.setString(1, number.trim());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    static String nn(String s) {
        return s == null ? "" : s;
    }
}
