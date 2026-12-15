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
package org.openyabs.projecttime;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Projects, members and hours on an H2 database in memory
 */
class ProjectTimeStoreTest {

    @Test
    void projectsMembersAndEntries() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:projecttime;DB_CLOSE_DELAY=-1")) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE users (ids INTEGER PRIMARY KEY, cname VARCHAR(250), fullname VARCHAR(250))");
                st.executeUpdate("CREATE TABLE contacts (ids INTEGER PRIMARY KEY, cname VARCHAR(250))");
                st.executeUpdate("CREATE TABLE items (ids INTEGER PRIMARY KEY, cnumber VARCHAR(50), inttype INTEGER, contactsids INTEGER)");
                st.executeUpdate("INSERT INTO users VALUES (1, 'admin', ''), (2, 'max', 'Max Muster')");
                st.executeUpdate("INSERT INTO contacts VALUES (5, 'Kunde GmbH')");
                st.executeUpdate("INSERT INTO items VALUES (20, 'A-1', 1, 5), (21, 'R-1', 0, 5)");
            }
            ProjectTimeStore.initSchema(conn);
            ProjectTimeStore.initSchema(conn);

            int[] item = ProjectTimeStore.findItem(conn, "A-1");
            assertArrayEquals(new int[]{20, 5}, item);
            assertNull(ProjectTimeStore.findItem(conn, "nope"));

            ProjectTimeStore.Project p = new ProjectTimeStore.Project();
            p.name = "Bad Meier";
            p.itemId = item[0];
            p.contactId = item[1];
            p.rate = new BigDecimal("55");
            ProjectTimeStore.save(conn, p);
            assertTrue(p.id > 0);
            ProjectTimeStore.setMembers(conn, p.id, Arrays.asList(2));
            assertEquals(Arrays.asList(2), ProjectTimeStore.members(conn, p.id));

            ProjectTimeStore.Project found = ProjectTimeStore.projectOf(conn, 21, 20);
            assertNotNull(found, "found through the order of the invoice");
            assertEquals("Kunde GmbH", found.contactName);
            assertEquals("A-1", found.itemNumber);

            for (String h : new String[]{"8", "4.5"}) {
                ProjectTimeStore.Entry e = new ProjectTimeStore.Entry();
                e.projectId = p.id;
                e.userId = 2;
                e.date = "2026-12-14";
                e.hours = new BigDecimal(h);
                e.activity = "Fliesen";
                ProjectTimeStore.addEntry(conn, e);
            }
            List<ProjectTimeStore.Entry> open = ProjectTimeStore.entries(conn, p.id, true);
            assertEquals(2, open.size());
            assertEquals("Max Muster", open.get(0).userName);
            assertEquals(0, new BigDecimal("12.5").compareTo(ProjectTimeStore.sum(open)));

            ProjectTimeStore.markBilled(conn, open.get(0).id);
            assertFalse(ProjectTimeStore.deleteEntry(conn, open.get(0).id), "billed hours stay");
            assertTrue(ProjectTimeStore.deleteEntry(conn, open.get(1).id));
            assertEquals(1, ProjectTimeStore.entries(conn, p.id, false).size());
            assertTrue(ProjectTimeStore.entries(conn, p.id, true).isEmpty());

            p.closed = true;
            ProjectTimeStore.save(conn, p);
            assertTrue(ProjectTimeStore.projects(conn, false).isEmpty());
            assertEquals(1, ProjectTimeStore.projects(conn, true).size());
        }
    }
}
