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
package mpv5.handler;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseUpdater;
import mpv5.logging.Log;

/**
 * The warehouse: storage locations ({@code warehouselocations}) and stock
 * movements ({@code warehousemoves}).
 * <p>
 * The stock of a product stays where YaBS always kept it, in
 * {@code products.stockvalue}. The movements are its history and say where the
 * stock is: the stock of a location is the sum of its movements, except for the
 * <b>main location</b> (the first one), which holds the rest - the stock of the
 * product less the stock of all other locations. So stock from before the
 * warehouse, and stock changed without it, is at the main location; with one
 * location nothing changes for the user.
 * <p>
 * Bookings in and out change the stock of the product, transfers between
 * locations do not. Every other change of the stock (invoice positions, the
 * stock manager, editing the product) is logged as a movement of the main
 * location by {@link #logChange}, with the reason set by {@link #reason}.
 */
public final class Warehouse {

    public static final String IN = "IN";
    public static final String OUT = "OUT";
    public static final String TRANSFER = "TRANSFER";
    /**
     * A change of the stock without a booking in the warehouse: stocktaking,
     * the product edited, imported
     */
    public static final String CORRECTION = "CORRECTION";
    /**
     * The table, see {@link DatabaseUpdater#hasTable}
     */
    public static final String TABLE = "warehousemoves";
    /**
     * Rounding of quantities (the columns are DOUBLE)
     */
    private static final int SCALE = 3;

    private Warehouse() {
    }

    /**
     * A storage location (warehouse, van ...)
     */
    public static final class Location {

        public int id;
        public String name = "";
        /**
         * The first location: holds the stock not at another location, cannot
         * be deleted
         */
        public boolean main;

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
        /**
         * The other half of a transfer
         */
        public int pairId;
        public String date = "";
        public String note = "";
        public boolean billed;
        // joined for the list
        public String productNumber = "";
        public String productName = "";
        public String locationName = "";
        public String userName = "";
        public String itemNumber = "";
        public int itemType;
    }

    /**
     * Stock of a product at a location
     */
    public static final class Stock {

        public int productId;
        public int locationId;
        public String productNumber = "";
        public String productName = "";
        public String locationName = "";
        public String measure = "";
        public BigDecimal quantity = BigDecimal.ZERO;
        /**
         * The stock of the product over all locations ({@code products.stockvalue})
         */
        public BigDecimal total = BigDecimal.ZERO;
        /**
         * The minimum stock of the product ({@code products.thresholdvalue}), 0: none
         */
        public BigDecimal threshold = BigDecimal.ZERO;
    }

    /**
     * A product or document found while typing (for the suggestions)
     */
    public static final class Hit {

        public int id;
        public String number = "";
        public String name = "";
        /**
         * Products: the EAN; documents: the contact
         */
        public String detail = "";
        public String measure = "";
        public BigDecimal stock = BigDecimal.ZERO;
        public int type;

        @Override
        public String toString() {
            return number + " " + name;
        }
    }

    /**
     * The figures shown in the tiles on top of the view
     */
    public static final class Summary {

        public int locations;
        public int productsInStock;
        public int belowMinimum;
        public int unbilled;
        public int today;
    }

    /**
     * Why the stock of a product changes, for the movement {@link #logChange}
     * writes: set it around the save of the product
     */
    public static final class Reason {

        /**
         * {@link #IN}, {@link #OUT}, {@link #CORRECTION}; null: in or out by
         * the sign of the change
         */
        public final String kind;
        public final int itemId;
        public final boolean billed;
        public final String note;

        public Reason(String kind, int itemId, boolean billed, String note) {
            this.kind = kind;
            this.itemId = itemId;
            this.billed = billed;
            this.note = note;
        }
    }

    private static final ThreadLocal<Reason> REASON = new ThreadLocal<Reason>();

    /**
     * Runs the save of products with a reason for the movements it logs
     *
     * @param reason
     * @param save
     */
    /**
     * Global setting: the document type whose positions reduce the stock
     */
    public static final String SALE_DOCUMENT = "warehouse.saledocument";
    /**
     * {@link #saleDocumentType()}: no document reduces the stock, the goods
     * are booked out in the warehouse (when the delivery is prepared)
     */
    public static final int SALE_MANUAL = -1;
    private static final ThreadLocal<Boolean> BILLING = new ThreadLocal<Boolean>();

    /**
     * @return the document type whose product positions reduce the stock:
     * {@link mpv5.globals.Constants#TYPE_INVOICE} (default),
     * {@link mpv5.globals.Constants#TYPE_ORDER} (orders as delivery notes) or
     * {@link #SALE_MANUAL} (withdrawals in the warehouse only)
     */
    public static int saleDocumentType() {
        try {
            String v = mpv5.globals.GlobalSettings.getProperty(SALE_DOCUMENT, String.valueOf(mpv5.globals.Constants.TYPE_INVOICE));
            return valid(Integer.parseInt(v.trim()));
        } catch (Exception e) {
            return mpv5.globals.Constants.TYPE_INVOICE;
        }
    }

    /**
     * @param type {@link mpv5.globals.Constants#TYPE_INVOICE},
     * {@link mpv5.globals.Constants#TYPE_ORDER} or {@link #SALE_MANUAL}
     */
    public static void setSaleDocumentType(int type) {
        mpv5.globals.GlobalSettings.setProperty(SALE_DOCUMENT, String.valueOf(valid(type)));
        mpv5.globals.GlobalSettings.save();
    }

    private static int valid(int type) {
        return type == mpv5.globals.Constants.TYPE_ORDER || type == SALE_MANUAL ? type
                : mpv5.globals.Constants.TYPE_INVOICE;
    }

    /**
     * @param itemType the type of a document
     * @return true if a new product position of the document reduces the
     * stock (not for positions of booked material put on an invoice)
     */
    public static boolean reducesStock(int itemType) {
        return BILLING.get() == null && itemType == saleDocumentType();
    }

    public static void reason(Reason reason, Runnable save) {
        Reason before = REASON.get();
        REASON.set(reason);
        try {
            save.run();
        } finally {
            if (before == null) {
                REASON.remove();
            } else {
                REASON.set(before);
            }
        }
    }

    // ------------------------------------------------------------ connection
    /**
     * @return true with a database whose warehouse tables exist
     */
    public static boolean available() {
        if (!DatabaseUpdater.hasTable(TABLE)) {
            return false;
        }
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

    // ------------------------------------------------------------ logging stock changes
    /**
     * @param productId
     * @return the stock of the product in the database, null if it does not
     * exist (or without warehouse)
     */
    public static BigDecimal storedStock(int productId) {
        if (productId <= 0 || !available()) {
            return null;
        }
        try (PreparedStatement ps = connection().prepareStatement("SELECT stockvalue FROM products WHERE ids = ?")) {
            ps.setInt(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? dec(rs.getDouble(1)) : null;
            }
        } catch (Exception e) {
            Log.Debug(Warehouse.class, e.getMessage());
            return null;
        }
    }

    /**
     * Logs a change of the stock of a product, made without the warehouse, as
     * a movement of the main location (the stock does not change again). Never
     * fails: the save of the product goes on without the movement.
     *
     * @param productId
     * @param before the stock before ({@link #storedStock}), null: a new product
     * @param after the stock saved
     * @param userId
     */
    public static void logChange(int productId, BigDecimal before, BigDecimal after, int userId) {
        if (productId <= 0 || !available()) {
            return;
        }
        BigDecimal delta = round(nz(after).subtract(nz(before)));
        if (delta.signum() == 0) {
            return;
        }
        Reason r = REASON.get();
        String kind = r == null ? CORRECTION : r.kind != null ? r.kind : delta.signum() > 0 ? IN : OUT;
        try {
            Connection c = connection();
            int main = mainLocation(c, null);
            insertMove(c, productId, main, delta, kind, userId, r == null ? 0 : r.itemId, 0,
                    r == null ? null : r.note, r != null && r.billed);
        } catch (Exception e) {
            Log.Debug(Warehouse.class, e.getMessage());
        }
    }

    // ------------------------------------------------------------ locations
    /**
     * @param conn
     * @param name the name of the main location if none exists (null:
     * "Warehouse" in the language of the user)
     * @return the id of the main location, created if there is none
     * @throws SQLException
     */
    public static synchronized int mainLocation(Connection conn, String name) throws SQLException {
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT MIN(ids) FROM warehouselocations")) {
            if (rs.next() && rs.getInt(1) > 0) {
                return rs.getInt(1);
            }
        }
        return addLocation(conn, name == null || name.trim().isEmpty() ? mpv5.globals.Messages.WAREHOUSE_LOCATION_DEFAULT.toString() : name);
    }

    /**
     * @return the main location first, then by name; the main location is
     * created if there is none
     */
    public static List<Location> locations(Connection conn) throws SQLException {
        int main = mainLocation(conn, null);
        List<Location> list = new ArrayList<Location>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT ids, cname FROM warehouselocations ORDER BY cname")) {
            while (rs.next()) {
                Location l = new Location();
                l.id = rs.getInt(1);
                l.name = nn(rs.getString(2));
                l.main = l.id == main;
                if (l.main) {
                    list.add(0, l);
                } else {
                    list.add(l);
                }
            }
        }
        return list;
    }

    public static int addLocation(Connection conn, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO warehouselocations (cname) VALUES (?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name.trim());
            ps.executeUpdate();
            return generated(ps);
        }
    }

    public static void renameLocation(Connection conn, int id, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE warehouselocations SET cname = ? WHERE ids = ?")) {
            ps.setString(1, name.trim());
            ps.setInt(2, id);
            ps.executeUpdate();
        }
    }

    /**
     * Removes a location which was never used (not the main location)
     *
     * @return false if the location has movements or is the main location (it
     * is kept)
     */
    public static boolean deleteLocation(Connection conn, int id) throws SQLException {
        if (id == mainLocation(conn, null)) {
            return false;
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM warehousemoves WHERE warehouselocationsids = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getInt(1) > 0) {
                    return false;
                }
            }
        }
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM warehouselocations WHERE ids = ?")) {
            ps.setInt(1, id);
            ps.executeUpdate();
        }
        return true;
    }

    // ------------------------------------------------------------ bookings
    /**
     * Books stock in (quantity &gt; 0) or out of a location and changes the
     * stock of the product by the same amount. Stock tracking of the product
     * is switched on.
     *
     * @param conn
     * @param productId
     * @param locationId
     * @param quantity positive
     * @param kind {@link #IN} or {@link #OUT}
     * @param userId who booked
     * @param itemId the order (or other document) the material is for, 0: none
     * @param note may be empty
     * @return the id of the movement
     * @throws SQLException
     */
    public static int book(Connection conn, int productId, int locationId, BigDecimal quantity, String kind,
            int userId, int itemId, String note) throws SQLException {
        BigDecimal signed = OUT.equals(kind) ? quantity.abs().negate() : quantity.abs();
        int id = insertMove(conn, productId, locationId, signed, OUT.equals(kind) ? OUT : IN, userId, itemId, 0, note, false);
        changeProductStock(conn, productId, signed);
        return id;
    }

    private static void changeProductStock(Connection conn, int productId, BigDecimal delta) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE products SET stockvalue = COALESCE(stockvalue, 0) + ?, intinventorytype = 1 WHERE ids = ?")) {
            ps.setDouble(1, delta.doubleValue());
            ps.setInt(2, productId);
            ps.executeUpdate();
        }
    }

    /**
     * Moves stock from one location to another (the stock of the product
     * stays the same)
     *
     * @return the ids of the two movements (out of the source, into the target)
     */
    /**
     * Sets the stock of a product at a location (edit mode, stocktaking): the
     * difference is booked as a correction
     *
     * @return the id of the movement, 0 if nothing changed
     */
    public static int setStock(Connection conn, int productId, int locationId, BigDecimal quantity, int userId, String note)
            throws SQLException {
        BigDecimal now = nz(stockOf(conn, productId).get(locationId));
        BigDecimal delta = quantity.subtract(now);
        if (delta.signum() == 0) {
            return 0;
        }
        int id = insertMove(conn, productId, locationId, delta, CORRECTION, userId, 0, 0, note, false);
        changeProductStock(conn, productId, delta);
        return id;
    }

    /**
     * Sets the minimum stock of a product (0: none)
     */
    public static void setThreshold(Connection conn, int productId, BigDecimal threshold) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE products SET thresholdvalue = ? WHERE ids = ?")) {
            ps.setDouble(1, nz(threshold).doubleValue());
            ps.setInt(2, productId);
            ps.executeUpdate();
        }
    }

    public static int[] transfer(Connection conn, int productId, int fromLocation, int toLocation, BigDecimal quantity,
            int userId, String note) throws SQLException {
        int out = insertMove(conn, productId, fromLocation, quantity.abs().negate(), TRANSFER, userId, 0, 0, note, false);
        int in = insertMove(conn, productId, toLocation, quantity.abs(), TRANSFER, userId, 0, out, note, false);
        try (PreparedStatement ps = conn.prepareStatement("UPDATE warehousemoves SET pairids = ? WHERE ids = ?")) {
            ps.setInt(1, in);
            ps.setInt(2, out);
            ps.executeUpdate();
        }
        return new int[]{out, in};
    }

    /**
     * Takes a booking back: the movement is removed and the stock of the
     * product is changed back (all but transfers). For a transfer both of its
     * movements are removed. Billed material cannot be taken back.
     *
     * @param conn
     * @param moveId any movement of the booking
     * @return the product of the booking, 0 if the movement does not exist
     * @throws SQLException also if the material was billed already
     */
    public static int undo(Connection conn, int moveId) throws SQLException {
        Move m = move(conn, moveId);
        if (m == null) {
            return 0;
        }
        if (m.billed) {
            throw new SQLException("The material was billed already");
        }
        if (TRANSFER.equals(m.kind)) {
            if (m.pairId > 0) {
                deleteMove(conn, m.pairId);
            }
        } else {
            changeProductStock(conn, m.productId, m.quantity.negate());
        }
        deleteMove(conn, moveId);
        return m.productId;
    }

    private static void deleteMove(Connection conn, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM warehousemoves WHERE ids = ?")) {
            ps.setInt(1, id);
            ps.executeUpdate();
        }
    }

    /**
     * @return the movement, null if it does not exist
     */
    public static Move move(Connection conn, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(MOVE_SELECT + "WHERE m.ids = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readMove(rs) : null;
            }
        }
    }

    private static int insertMove(Connection conn, int productId, int locationId, BigDecimal quantity, String kind,
            int userId, int itemId, int pairId, String note, boolean billed) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO warehousemoves "
                + "(productsids, warehouselocationsids, quantity, kind, intaddedby, itemsids, pairids, dateadded, description, billed) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, productId);
            ps.setInt(2, locationId);
            ps.setDouble(3, round(quantity).doubleValue());
            ps.setString(4, kind);
            ps.setInt(5, userId);
            ps.setInt(6, itemId);
            ps.setInt(7, pairId);
            ps.setDate(8, java.sql.Date.valueOf(LocalDate.now()));
            ps.setString(9, note == null ? "" : note.trim());
            ps.setInt(10, billed ? 1 : 0);
            ps.executeUpdate();
            return generated(ps);
        }
    }

    private static int generated(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.getGeneratedKeys()) {
            if (rs != null && rs.next()) {
                return rs.getInt(1);
            }
        }
        throw new SQLException("No id generated");
    }

    // ------------------------------------------------------------ billing
    /**
     * @return the price of the customer of the document, else the normal price
     */
    private static BigDecimal ownPrice(mpv5.db.objects.Product p, mpv5.db.objects.Item item, BigDecimal quantity) {
        return mpv5.db.objects.Product.priceFor(CustomerPrices.tiers(p, item.__getContactsids(), item.__getDateadded()),
                quantity, p.__getExternalnetvalue());
    }

    /**
     * Takes the material booked out for a document (or for the order it was
     * made from) and not yet billed into it as positions. The positions are
     * not linked to the product: the stock was booked out already, the invoice
     * must not book it out a second time.
     *
     * @param conn
     * @param item a saved document
     * @return the number of positions added
     * @throws Exception
     */
    public static int billInto(Connection conn, mpv5.db.objects.Item item) throws Exception {
        List<Move> moves = unbilledOut(conn, item.__getIDS(), item.__getRefOrderIDS() == null ? 0 : item.__getRefOrderIDS());
        mpv5.db.objects.SubItem[] existing = item.getSubitems();
        int orderNr = existing == null ? 0 : existing.length;
        int added = 0;
        for (Move m : moves) {
            mpv5.db.objects.Product p = (mpv5.db.objects.Product) mpv5.db.common.DatabaseObject.getObject(
                    mpv5.db.common.Context.getProduct(), m.productId);
            mpv5.db.objects.SubItem si = new mpv5.db.objects.SubItem();
            si.setItemsids(item.__getIDS());
            si.setOrdernr(orderNr++);
            si.setInttype(mpv5.db.objects.SubItem.TYPE_NORMAL);
            si.setCountvalue(BigDecimal.ONE);
            si.setQuantityvalue(m.quantity.abs());
            si.setMeasure(p.__getMeasure());
            si.setExternalvalue(ownPrice(p, item, m.quantity.abs()));
            si.setInternalvalue(p.__getInternalnetvalue());
            si.setTaxpercentvalue(mpv5.db.objects.Tax.getTaxValue(p.__getTaxids()));
            si.setDateadded(new java.util.Date());
            si.setGroupsids(item.__getGroupsids());
            si.setCname(p.__getCnumber());
            si.setDescription(p.__getCname() + (m.note.isEmpty() ? "" : " (" + m.note + ")"));
            //linked to the product (sales statistics), the stock was reduced by the movement already
            si.setOriginalproductsids(m.productId);
            mpv5.db.objects.SubItem.calculate(si);
            boolean saved;
            BILLING.set(Boolean.TRUE);
            try {
                saved = si.save(true);
            } finally {
                BILLING.remove();
            }
            if (saved) {
                markBilled(conn, m.id, item.__getIDS());
                added++;
            }
        }
        if (added > 0) {
            ItemService.updateTotals(item);
            item.save(true);
        }
        return added;
    }

    // ------------------------------------------------------------ lists
    private static final String MOVE_SELECT = "SELECT m.ids, m.productsids, m.warehouselocationsids, m.quantity, m.kind, m.intaddedby, "
            + "m.itemsids, m.dateadded, m.description, m.billed, p.cnumber, p.cname, l.cname, u.cname, i.cnumber, i.inttype, m.pairids "
            + "FROM warehousemoves m "
            + "LEFT JOIN products p ON p.ids = m.productsids "
            + "LEFT JOIN warehouselocations l ON l.ids = m.warehouselocationsids "
            + "LEFT JOIN users u ON u.ids = m.intaddedby "
            + "LEFT JOIN items i ON i.ids = m.itemsids ";

    /**
     * @param conn
     * @param locationId 0: all locations
     * @param limit the newest n movements
     * @return newest first
     */
    public static List<Move> moves(Connection conn, int locationId, int limit) throws SQLException {
        return moves(conn, locationId > 0 ? "WHERE m.warehouselocationsids = ? " : "", locationId, limit);
    }

    /**
     * @return the newest movements of a product
     */
    public static List<Move> movesOf(Connection conn, int productId, int limit) throws SQLException {
        return moves(conn, "WHERE m.productsids = ? ", productId, limit);
    }

    /**
     * @return the material booked for a document (out and back in), oldest
     * first
     */
    public static List<Move> movesFor(Connection conn, int itemId) throws SQLException {
        List<Move> list = moves(conn, "WHERE m.itemsids = ? ", itemId, 10000);
        java.util.Collections.reverse(list);
        return list;
    }

    private static List<Move> moves(Connection conn, String where, int param, int limit) throws SQLException {
        List<Move> list = new ArrayList<Move>();
        try (PreparedStatement ps = conn.prepareStatement(MOVE_SELECT + where + "ORDER BY m.ids DESC")) {
            if (!where.isEmpty()) {
                ps.setInt(1, param);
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
                    + "WHERE m.itemsids = ? AND m.kind = ? AND m.billed = 0 ORDER BY m.ids")) {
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
        markBilled(conn, moveId, 0);
    }

    /**
     * @param invoiceId the invoice the material was put on (kept in the pair
     * column of a withdrawal: only transfers have a pair), 0: unknown
     */
    public static void markBilled(Connection conn, int moveId, int invoiceId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE warehousemoves SET billed = 1, "
                + "pairids = CASE WHEN kind = 'TRANSFER' THEN pairids ELSE ? END WHERE ids = ?")) {
            ps.setInt(1, invoiceId);
            ps.setInt(2, moveId);
            ps.executeUpdate();
        }
    }

    private static Move readMove(ResultSet rs) throws SQLException {
        Move m = new Move();
        m.id = rs.getInt(1);
        m.productId = rs.getInt(2);
        m.locationId = rs.getInt(3);
        m.quantity = dec(rs.getDouble(4));
        m.kind = rs.getString(5);
        m.userId = rs.getInt(6);
        m.itemId = rs.getInt(7);
        java.sql.Date d = rs.getDate(8);
        m.date = d == null ? "" : d.toLocalDate().toString();
        m.note = nn(rs.getString(9));
        m.billed = rs.getInt(10) != 0;
        m.productNumber = nn(rs.getString(11));
        m.productName = nn(rs.getString(12));
        m.locationName = nn(rs.getString(13));
        m.userName = nn(rs.getString(14));
        m.itemNumber = nn(rs.getString(15));
        m.itemType = rs.getInt(16);
        m.pairId = rs.getInt(17);
        return m;
    }

    /**
     * The products the warehouse shows: with stock tracking, with movements or
     * with stock
     */
    private static final String PRODUCTS = "FROM products p WHERE (p.invisible IS NULL OR p.invisible = 0) AND (p.intinventorytype = 1 "
            + "OR COALESCE(p.stockvalue, 0) <> 0 OR EXISTS (SELECT 1 FROM warehousemoves w WHERE w.productsids = p.ids)) ";

    /**
     * @return the stock per product and location, with the unit, the total
     * stock and the minimum stock of the product: one row of the main location
     * per product (also with no stock), rows of other locations not zero
     */
    public static List<Stock> stock(Connection conn) throws SQLException {
        List<Location> locations = locations(conn);
        Map<Integer, String> names = new LinkedHashMap<Integer, String>();
        for (Location l : locations) {
            names.put(l.id, l.name);
        }
        int main = locations.get(0).id;
        //stock at the other locations: product -> location -> quantity
        Map<Integer, Map<Integer, BigDecimal>> other = new LinkedHashMap<Integer, Map<Integer, BigDecimal>>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT productsids, warehouselocationsids, SUM(quantity) FROM warehousemoves "
                + "WHERE warehouselocationsids <> ? GROUP BY productsids, warehouselocationsids")) {
            ps.setInt(1, main);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BigDecimal q = dec(rs.getDouble(3));
                    if (q.signum() != 0) {
                        other.computeIfAbsent(rs.getInt(1), k -> new LinkedHashMap<Integer, BigDecimal>()).put(rs.getInt(2), q);
                    }
                }
            }
        }
        List<Stock> list = new ArrayList<Stock>();
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery("SELECT p.ids, p.cnumber, p.cname, p.measure, p.stockvalue, p.thresholdvalue "
                        + PRODUCTS + "ORDER BY p.cnumber")) {
            while (rs.next()) {
                Stock base = new Stock();
                base.productId = rs.getInt(1);
                base.productNumber = nn(rs.getString(2));
                base.productName = nn(rs.getString(3));
                base.measure = nn(rs.getString(4));
                base.total = dec(rs.getDouble(5));
                base.threshold = dec(rs.getDouble(6));
                Map<Integer, BigDecimal> at = other.getOrDefault(base.productId, Map.of());
                BigDecimal rest = base.total;
                for (Map.Entry<Integer, BigDecimal> e : at.entrySet()) {
                    rest = rest.subtract(e.getValue());
                }
                base.locationId = main;
                base.locationName = names.get(main);
                base.quantity = round(rest);
                list.add(base);
                for (Map.Entry<Integer, BigDecimal> e : at.entrySet()) {
                    Stock s = copy(base);
                    s.locationId = e.getKey();
                    s.locationName = nn(names.get(e.getKey()));
                    s.quantity = e.getValue();
                    list.add(s);
                }
            }
        }
        return list;
    }

    private static Stock copy(Stock b) {
        Stock s = new Stock();
        s.productId = b.productId;
        s.productNumber = b.productNumber;
        s.productName = b.productName;
        s.measure = b.measure;
        s.total = b.total;
        s.threshold = b.threshold;
        return s;
    }

    /**
     * @return the stock of a product per location id (only locations not
     * zero; the main location with the rest of the stock of the product)
     */
    public static Map<Integer, BigDecimal> stockOf(Connection conn, int productId) throws SQLException {
        int main = mainLocation(conn, null);
        Map<Integer, BigDecimal> map = new LinkedHashMap<Integer, BigDecimal>();
        BigDecimal rest = BigDecimal.ZERO;
        try (PreparedStatement ps = conn.prepareStatement("SELECT stockvalue FROM products WHERE ids = ?")) {
            ps.setInt(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    rest = dec(rs.getDouble(1));
                }
            }
        }
        map.put(main, rest);
        try (PreparedStatement ps = conn.prepareStatement("SELECT warehouselocationsids, SUM(quantity) FROM warehousemoves "
                + "WHERE productsids = ? AND warehouselocationsids <> ? GROUP BY warehouselocationsids")) {
            ps.setInt(1, productId);
            ps.setInt(2, main);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BigDecimal q = dec(rs.getDouble(2));
                    if (q.signum() != 0) {
                        map.put(rs.getInt(1), q);
                        rest = rest.subtract(q);
                    }
                }
            }
        }
        map.put(main, round(rest));
        if (map.get(main).signum() == 0) {
            map.remove(main);
        }
        return map;
    }

    /**
     * The products whose number, EAN, reference or name contains the text
     * (case ignored), numbers starting with it first
     *
     * @param limit the most hits
     */
    public static List<Hit> searchProducts(Connection conn, String text, int limit) throws SQLException {
        List<Hit> list = new ArrayList<Hit>();
        String t = text == null ? "" : text.trim().toLowerCase();
        if (t.isEmpty()) {
            return list;
        }
        String like = "%" + escape(t) + "%";
        try (PreparedStatement ps = conn.prepareStatement("SELECT ids, cnumber, cname, ean, measure, stockvalue FROM products "
                + "WHERE (invisible IS NULL OR invisible = 0) AND (LOWER(cnumber) LIKE ? ESCAPE '!' OR LOWER(cname) LIKE ? ESCAPE '!' "
                + "OR LOWER(ean) LIKE ? ESCAPE '!' OR LOWER(reference) LIKE ? ESCAPE '!') "
                + "ORDER BY CASE WHEN LOWER(cnumber) LIKE ? ESCAPE '!' THEN 0 ELSE 1 END, cname")) {
            for (int i = 1; i <= 4; i++) {
                ps.setString(i, like);
            }
            ps.setString(5, escape(t) + "%");
            ps.setMaxRows(limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Hit h = new Hit();
                    h.id = rs.getInt(1);
                    h.number = nn(rs.getString(2));
                    h.name = nn(rs.getString(3));
                    h.detail = nn(rs.getString(4));
                    h.measure = nn(rs.getString(5));
                    h.stock = dec(rs.getDouble(6));
                    list.add(h);
                }
            }
        }
        return list;
    }

    /**
     * The documents whose number or contact contains the text (case
     * ignored), orders first, then the newest
     *
     * @param limit the most hits
     */
    public static List<Hit> searchItems(Connection conn, String text, int limit) throws SQLException {
        List<Hit> list = new ArrayList<Hit>();
        String t = text == null ? "" : text.trim().toLowerCase();
        if (t.isEmpty()) {
            return list;
        }
        String like = "%" + escape(t) + "%";
        try (PreparedStatement ps = conn.prepareStatement("SELECT i.ids, i.cnumber, i.cname, c.cname, i.inttype FROM items i "
                + "LEFT JOIN contacts c ON c.ids = i.contactsids "
                + "WHERE (i.invisible IS NULL OR i.invisible = 0) AND (LOWER(i.cnumber) LIKE ? ESCAPE '!' OR LOWER(c.cname) LIKE ? ESCAPE '!') "
                + "ORDER BY CASE WHEN i.inttype = 1 THEN 0 ELSE 1 END, i.ids DESC")) {
            ps.setString(1, like);
            ps.setString(2, like);
            ps.setMaxRows(limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Hit h = new Hit();
                    h.id = rs.getInt(1);
                    h.number = nn(rs.getString(2));
                    h.name = nn(rs.getString(3));
                    h.detail = nn(rs.getString(4));
                    h.type = rs.getInt(5);
                    list.add(h);
                }
            }
        }
        return list;
    }

    /**
     * @param today the date of today
     * @return the figures of the tiles
     */
    public static Summary summary(Connection conn, LocalDate today) throws SQLException {
        Summary s = new Summary();
        s.locations = Math.max(1, count(conn, "SELECT COUNT(*) FROM warehouselocations"));
        s.productsInStock = count(conn, "SELECT COUNT(*) " + PRODUCTS + "AND COALESCE(p.stockvalue, 0) > 0");
        //as the products list of YaBS: tracked products at or below their minimum stock
        s.belowMinimum = count(conn, "SELECT COUNT(*) FROM products p WHERE (p.invisible IS NULL OR p.invisible = 0) "
                + "AND p.intinventorytype = 1 AND p.thresholdvalue > 0 AND COALESCE(p.stockvalue, 0) <= p.thresholdvalue");
        s.unbilled = count(conn, "SELECT COUNT(*) FROM warehousemoves WHERE kind = '" + OUT + "' AND itemsids > 0 AND billed = 0");
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM warehousemoves WHERE dateadded = ? "
                + "AND NOT (kind = '" + TRANSFER + "' AND quantity > 0)")) {
            ps.setDate(1, java.sql.Date.valueOf(today));
            try (ResultSet rs = ps.executeQuery()) {
                s.today = rs.next() ? rs.getInt(1) : 0;
            }
        }
        return s;
    }

    private static int count(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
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

    private static String escape(String like) {
        return like.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    public static BigDecimal nz(BigDecimal b) {
        return b == null ? BigDecimal.ZERO : b;
    }

    static String nn(String s) {
        return s == null ? "" : s;
    }

    private static BigDecimal dec(double d) {
        return round(BigDecimal.valueOf(d));
    }

    /**
     * @return rounded to 3 decimals, without trailing zeros
     */
    static BigDecimal round(BigDecimal b) {
        BigDecimal r = nz(b).setScale(SCALE, RoundingMode.HALF_UP).stripTrailingZeros();
        return r.signum() == 0 ? BigDecimal.ZERO : r;
    }
}
