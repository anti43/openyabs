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
package org.openyabs.unterwegs;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tokens, shipped pages and actions, and running actions with their
 * parameters, on an H2 database in memory
 */
class UnterwegsStoreTest {

    @Test
    void tokensPagesAndActions() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:unterwegs;DB_CLOSE_DELAY=-1")) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE users (ids INTEGER PRIMARY KEY, cname VARCHAR(250), fullname VARCHAR(250))");
                st.executeUpdate("INSERT INTO users VALUES (3, 'max', 'Max Muster')");
                st.executeUpdate("CREATE TABLE pz_projects (id INTEGER PRIMARY KEY, name VARCHAR(255), closed INTEGER)");
                st.executeUpdate("CREATE TABLE pz_members (project_id INTEGER, user_id INTEGER)");
                st.executeUpdate("CREATE TABLE pz_entries (id INTEGER PRIMARY KEY, project_id INTEGER, user_id INTEGER, "
                        + "work_date VARCHAR(10), hours DECIMAL(8,2), activity VARCHAR(500), billed INTEGER)");
                st.executeUpdate("INSERT INTO pz_projects VALUES (1, 'Bad', 0), (2, 'Dach', 0)");
                st.executeUpdate("INSERT INTO pz_members VALUES (2, 99)");
            }
            UnterwegsStore.initSchema(conn);
            UnterwegsStore.initSchema(conn);

            // shipped: all pages, the actions of the project times, not those of the warehouse (no table)
            assertTrue(UnterwegsStore.install(conn, false) > 0);
            assertTrue(UnterwegsStore.page(conn, "index").contains("app.js"));
            assertNotNull(UnterwegsStore.page(conn, "app.js"));
            assertNotNull(UnterwegsStore.action(conn, "zeit_add"));
            assertNull(UnterwegsStore.action(conn, "lager_out"));
            UnterwegsStore.putPage(conn, "index", "mine");
            assertEquals(0, UnterwegsStore.install(conn, false), "own changes stay");
            assertEquals("mine", UnterwegsStore.page(conn, "index"));

            // tokens
            String token = UnterwegsStore.createToken(conn, 3, "Handy");
            assertEquals(3, UnterwegsStore.userOf(conn, token));
            assertEquals(0, UnterwegsStore.userOf(conn, token + "x"));
            assertEquals(0, UnterwegsStore.userOf(conn, null));
            assertEquals("Max Muster", UnterwegsStore.userName(conn, 3));

            // actions: user from the token, only own projects (or those without members)
            assertEquals(1, UnterwegsStore.run(conn, UnterwegsStore.action(conn, "zeit_projects"), 3, new HashMap<>()).rows.size());
            Map<String, String> p = new HashMap<String, String>();
            p.put("project", "1");
            p.put("date", "2026-12-15");
            p.put("hours", "7.5");
            p.put("activity", "Fliesen: 10:30 Uhr");
            p.put("user_id", "99"); // ignored
            assertEquals(1, UnterwegsStore.run(conn, UnterwegsStore.action(conn, "zeit_add"), 3, p).updated);
            p.put("project", "2"); // not a member
            assertEquals(0, UnterwegsStore.run(conn, UnterwegsStore.action(conn, "zeit_add"), 3, p).updated);
            UnterwegsStore.Result mine = UnterwegsStore.run(conn, UnterwegsStore.action(conn, "zeit_mine"), 3, new HashMap<>());
            assertEquals(1, mine.rows.size());
            assertEquals(0, new BigDecimal("7.5").compareTo((BigDecimal) mine.rows.get(0).get("hours")));
            assertEquals("Fliesen: 10:30 Uhr", mine.rows.get(0).get("activity"));

            String token2 = UnterwegsStore.createToken(conn, 3, "");
            UnterwegsStore.revoke(conn, UnterwegsStore.tokens(conn).get(0).id);
            assertEquals(0, UnterwegsStore.userOf(conn, token2));
            assertEquals(3, UnterwegsStore.userOf(conn, token));
        }
    }

    @Test
    void parsing() {
        Map<String, String[]> a = UnterwegsStore.parseActions("-- name: a\n-- needs: t\nSELECT 1\n-- name: b\nSELECT 2;\nSELECT 3\n");
        assertEquals("t", a.get("a")[0]);
        assertEquals("SELECT 1", a.get("a")[1]);
        assertNull(a.get("b")[0]);
        assertEquals(Integer.valueOf(5), UnterwegsStore.typed("5"));
        assertEquals(new BigDecimal("4.5"), UnterwegsStore.typed("4.5"));
        assertEquals("2026-12-15", UnterwegsStore.typed("2026-12-15"));
        assertEquals("a b", UnterwegsServer.parseForm("x=a+b&y=").get("x"));
        assertEquals("\"\\u003cb\\u003e\\n\"", UnterwegsServer.q("<b>\n"));
        assertFalse(UnterwegsStore.validName("../x"));
        assertTrue(UnterwegsStore.validName("app.js"));
    }
}
