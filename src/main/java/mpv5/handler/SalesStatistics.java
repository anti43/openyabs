/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.handler;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mpv5.db.objects.Item;
import mpv5.globals.Constants;

/**
 * Sales per product in a period, compared with the stock movements of the
 * warehouse (stocktaking audit): what was sold on invoices, what was booked out
 * of the warehouse for them, what else changed the stock.
 * <p>
 * Sold: the quantity of the positions on invoices minus credit notes (not
 * cancelled, like the journal), by document date. Movements: by their date.
 */
public final class SalesStatistics {

    /**
     * Status of a product in the audit, the most important first
     */
    public enum Status {
        /**
         * stock below zero
         */
        NEGATIVE,
        /**
         * sold and booked out of the warehouse differ
         */
        MISMATCH,
        /**
         * stock went out for offers, orders or credit notes
         */
        OTHER_DOCUMENTS,
        /**
         * stock corrected by hand (stocktaking difference)
         */
        CORRECTED,
        /**
         * sold, but the product has no stock tracking
         */
        UNTRACKED,
        /**
         * nothing to note
         */
        OK
    }

    /**
     * One product
     */
    public static final class Row {

        public int productId;
        public String number = "";
        public String name = "";
        public String measure = "";
        public boolean tracked;
        /**
         * sold on invoices minus credit notes
         */
        public BigDecimal sold = BigDecimal.ZERO;
        /**
         * the part of {@link #sold} on documents dated on or after the first
         * warehouse movement (the part the movements can be compared with)
         */
        public BigDecimal soldComparable = BigDecimal.ZERO;
        /**
         * net revenue (after the discount of the position)
         */
        public BigDecimal revenue = BigDecimal.ZERO;
        public int documents;
        public int customers;
        public LocalDate lastSale;
        /**
         * booked out of the warehouse for sales (positive): for the documents
         * that reduce the stock ({@link Warehouse#saleDocumentType()}) and
         * material put on an invoice
         */
        public BigDecimal outSales = BigDecimal.ZERO;
        /**
         * booked out for other documents: offers, credit notes, orders or
         * invoices (positive)
         */
        public BigDecimal outOther = BigDecimal.ZERO;
        /**
         * booked out without a document (positive)
         */
        public BigDecimal outManual = BigDecimal.ZERO;
        /**
         * goods received
         */
        public BigDecimal in = BigDecimal.ZERO;
        /**
         * corrections (stocktaking differences, signed)
         */
        public BigDecimal corrections = BigDecimal.ZERO;
        public BigDecimal stock = BigDecimal.ZERO;
        final Set<Integer> docIds = new HashSet<Integer>();
        final Set<Integer> customerIds = new HashSet<Integer>();

        /**
         * @return sold but not booked out (positive: the stock is too high)
         */
        public BigDecimal difference() {
            return soldComparable.subtract(outSales);
        }

        public Status status() {
            if (tracked && stock.signum() < 0) {
                return Status.NEGATIVE;
            }
            if (tracked && difference().signum() != 0) {
                return Status.MISMATCH;
            }
            if (outOther.signum() != 0) {
                //never with the setting manual: every withdrawal for a document is a sale
                return Status.OTHER_DOCUMENTS;
            }
            if (corrections.signum() != 0) {
                return Status.CORRECTED;
            }
            if (!tracked && sold.signum() != 0) {
                return Status.UNTRACKED;
            }
            return Status.OK;
        }
    }

    /**
     * The result
     */
    public static final class Result {

        public final List<Row> rows = new ArrayList<Row>();
        /**
         * the date of the first warehouse movement, null if none
         */
        public LocalDate firstMove;
        /**
         * the document type that reduces the stock
         */
        public int saleType;
        public BigDecimal revenue = BigDecimal.ZERO;
        public int documents;
    }

    private SalesStatistics() {
    }

    /**
     * @param from first day
     * @param to last day (included, also with a time of day)
     */
    public static Result load(Connection conn, LocalDate from, LocalDate to) throws SQLException {
        Result result = new Result();
        result.saleType = Warehouse.saleDocumentType();
        Map<Integer, Row> rows = new LinkedHashMap<Integer, Row>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT MIN(dateadded) FROM warehousemoves");
                ResultSet rs = ps.executeQuery()) {
            if (rs.next() && rs.getDate(1) != null) {
                result.firstMove = rs.getDate(1).toLocalDate();
            }
        }
        Set<Integer> allDocs = new HashSet<Integer>();
        //the positions of invoices and credit notes
        try (PreparedStatement ps = conn.prepareStatement("SELECT s.originalproductsids, i.inttype, s.quantityvalue, s.totalnetvalue, "
                + "s.discount, i.ids, i.contactsids, i.dateadded FROM subitems s JOIN items i ON i.ids = s.itemsids "
                + "WHERE s.originalproductsids > 0 AND (s.invisible IS NULL OR s.invisible = 0) "
                + "AND (i.invisible IS NULL OR i.invisible = 0) AND i.inttype IN (?, ?) AND i.intstatus <> ? "
                + "AND i.dateadded >= ? AND i.dateadded < ?")) {
            ps.setInt(1, Constants.TYPE_INVOICE);
            ps.setInt(2, Constants.TYPE_CREDIT);
            ps.setInt(3, Item.STATUS_CANCELLED);
            ps.setDate(4, java.sql.Date.valueOf(from));
            ps.setDate(5, java.sql.Date.valueOf(to.plusDays(1)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Row r = rows.computeIfAbsent(rs.getInt(1), SalesStatistics::row);
                    boolean credit = rs.getInt(2) == Constants.TYPE_CREDIT;
                    BigDecimal qty = dec(rs.getDouble(3)).abs();
                    BigDecimal net = dec(rs.getDouble(4)).abs();
                    BigDecimal discount = dec(rs.getDouble(5));
                    if (discount.signum() != 0) {
                        net = net.multiply(BigDecimal.valueOf(100).subtract(discount)).divide(BigDecimal.valueOf(100), 2,
                                RoundingMode.HALF_UP);
                    }
                    LocalDate date = rs.getDate(8) == null ? null : rs.getDate(8).toLocalDate();
                    if (credit) {
                        qty = qty.negate();
                        net = net.negate();
                    }
                    r.sold = r.sold.add(qty);
                    if (result.firstMove != null && date != null && !date.isBefore(result.firstMove)) {
                        r.soldComparable = r.soldComparable.add(qty);
                    }
                    r.revenue = r.revenue.add(net);
                    if (!credit) {
                        r.docIds.add(rs.getInt(6));
                        allDocs.add(rs.getInt(6));
                        if (rs.getInt(7) > 0) {
                            r.customerIds.add(rs.getInt(7));
                        }
                        if (date != null && (r.lastSale == null || date.isAfter(r.lastSale))) {
                            r.lastSale = date;
                        }
                    }
                }
            }
        }
        //the movements: by kind and by the type of their document
        //a withdrawal with a pair: the material was put on that invoice
        try (PreparedStatement ps = conn.prepareStatement("SELECT w.productsids, w.kind, w.quantity, i.inttype, w.itemsids, w.pairids, w.billed "
                + "FROM warehousemoves w LEFT JOIN items i ON i.ids = w.itemsids WHERE w.dateadded >= ? AND w.dateadded < ?")) {
            ps.setDate(1, java.sql.Date.valueOf(from));
            ps.setDate(2, java.sql.Date.valueOf(to.plusDays(1)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String kind = rs.getString(2);
                    if (Warehouse.TRANSFER.equals(kind)) {
                        continue;
                    }
                    Row r = rows.computeIfAbsent(rs.getInt(1), SalesStatistics::row);
                    BigDecimal q = dec(rs.getDouble(3));
                    if (Warehouse.CORRECTION.equals(kind)) {
                        r.corrections = r.corrections.add(q);
                    } else if (Warehouse.IN.equals(kind)) {
                        r.in = r.in.add(q);
                    } else if (rs.getInt(5) <= 0) {
                        r.outManual = r.outManual.subtract(q);
                    } else if (result.saleType == Warehouse.SALE_MANUAL || rs.getInt(4) == result.saleType || rs.getInt(6) > 0) {
                        //manual: any withdrawal for a document is a sale
                        r.outSales = r.outSales.subtract(q);
                    } else {
                        r.outOther = r.outOther.subtract(q);
                    }
                }
            }
        }
        //the products
        try (PreparedStatement ps = conn.prepareStatement("SELECT cnumber, cname, measure, intinventorytype, stockvalue FROM products WHERE ids = ?")) {
            for (Row r : rows.values()) {
                ps.setInt(1, r.productId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        continue;
                    }
                    r.number = nn(rs.getString(1));
                    r.name = nn(rs.getString(2));
                    r.measure = nn(rs.getString(3));
                    r.tracked = rs.getInt(4) == 1;
                    r.stock = dec(rs.getDouble(5));
                }
                r.documents = r.docIds.size();
                r.customers = r.customerIds.size();
                result.revenue = result.revenue.add(r.revenue);
                result.rows.add(r);
            }
        }
        result.documents = allDocs.size();
        result.rows.sort((a, b) -> b.revenue.compareTo(a.revenue));
        return result;
    }

    private static Row row(Integer id) {
        Row r = new Row();
        r.productId = id;
        return r;
    }

    private static BigDecimal dec(double d) {
        return BigDecimal.valueOf(d).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }
}
