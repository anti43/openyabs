package mpv5.db.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * MySQL 8 reserves "groups": the table name is quoted, columns, literals,
 * comments and quoted names stay as they are
 */
class MySqlIdentifiersTest {

    @Test
    void tableNameQuoted() {
        assertEquals("SELECT `groups`.cname, groupsids FROM `groups` WHERE ids = 1",
                MySqlIdentifiers.quote("SELECT groups.cname, groupsids FROM groups WHERE ids = 1"));
        assertEquals("CREATE TABLE `GROUPS` (ids BIGINT)", MySqlIdentifiers.quote("CREATE TABLE GROUPS (ids BIGINT)"));
        assertEquals("ALTER TABLE x ADD FOREIGN KEY (groupsids) REFERENCES `groups` (ids)",
                MySqlIdentifiers.quote("ALTER TABLE x ADD FOREIGN KEY (groupsids) REFERENCES groups (ids)"));
        assertEquals("SELECT groups0.cname FROM items LEFT JOIN `groups` groups0 ON groups0.ids = items.groupsids",
                MySqlIdentifiers.quote("SELECT groups0.cname FROM items LEFT JOIN groups groups0 ON groups0.ids = items.groupsids"));
    }

    @Test
    void literalsCommentsAndQuotedNamesUnchanged() {
        assertEquals("INSERT INTO history (cname) VALUES ('all groups', 'it''s groups', 'a\\' groups')",
                MySqlIdentifiers.quote("INSERT INTO history (cname) VALUES ('all groups', 'it''s groups', 'a\\' groups')"));
        assertEquals("SELECT 1 FROM `groups` -- groups\n/* groups */", MySqlIdentifiers.quote("SELECT 1 FROM `groups` -- groups\n/* groups */"));
        assertEquals("SELECT \"groups\"", MySqlIdentifiers.quote("SELECT \"groups\""));
        assertEquals(null, MySqlIdentifiers.quote(null));
        assertEquals("SELECT 1", MySqlIdentifiers.quote("SELECT 1"));
    }
}
