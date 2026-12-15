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
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Bookings, transfers, stock per location and the material of an order, on an
 * H2 database in memory
 */
class WarehouseStoreTest {

    @Test
    void bookTransferAndStock() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:warehouse;DB_CLOSE_DELAY=-1")) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE products (ids INTEGER PRIMARY KEY, cnumber VARCHAR(50), cname VARCHAR(250), stockvalue DECIMAL(14,3))");
                st.executeUpdate("CREATE TABLE users (ids INTEGER PRIMARY KEY, cname VARCHAR(250))");
                st.executeUpdate("CREATE TABLE items (ids INTEGER PRIMARY KEY, cnumber VARCHAR(50), inttype INTEGER)");
                st.executeUpdate("INSERT INTO products VALUES (1, 'K-1', 'Kabel', 0)");
                st.executeUpdate("INSERT INTO users VALUES (7, 'max')");
                st.executeUpdate("INSERT INTO items VALUES (10, 'A-100', 0), (11, 'A-100', 1)");
            }
            WarehouseStore.initSchema(conn, "Storage");
            WarehouseStore.initSchema(conn, "Storage"); // twice: tables exist
            List<WarehouseStore.Location> locs = WarehouseStore.locations(conn);
            assertEquals(1, locs.size());
            assertEquals("Storage", locs.get(0).name);
            int hall = locs.get(0).id;
            int van = WarehouseStore.addLocation(conn, "Bus 1");

            assertEquals(11, WarehouseStore.findItem(conn, "A-100"), "orders first");
            assertEquals(0, WarehouseStore.findItem(conn, "nope"));

            WarehouseStore.book(conn, 1, hall, new BigDecimal("50"), WarehouseStore.IN, 7, 0, "");
            WarehouseStore.transfer(conn, 1, hall, van, new BigDecimal("20"), 7, "");
            WarehouseStore.book(conn, 1, van, new BigDecimal("5"), WarehouseStore.OUT, 7, 11, "Bad");

            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT stockvalue FROM products WHERE ids = 1")) {
                rs.next();
                assertEquals(0, new BigDecimal("45").compareTo(rs.getBigDecimal(1)), "transfers do not change the stock");
            }
            List<WarehouseStore.Stock> stock = WarehouseStore.stock(conn);
            assertEquals(2, stock.size());
            for (WarehouseStore.Stock s : stock) {
                assertEquals(0, ("Bus 1".equals(s.locationName) ? new BigDecimal("15") : new BigDecimal("30")).compareTo(s.quantity));
            }

            List<WarehouseStore.Move> open = WarehouseStore.unbilledOut(conn, 99, 11);
            assertEquals(1, open.size());
            assertEquals("max", open.get(0).userName);
            assertEquals("A-100", open.get(0).itemNumber);
            WarehouseStore.markBilled(conn, open.get(0).id);
            assertTrue(WarehouseStore.unbilledOut(conn, 11).isEmpty());
            assertEquals(4, WarehouseStore.moves(conn, 0, 100).size());
        }
    }
}
