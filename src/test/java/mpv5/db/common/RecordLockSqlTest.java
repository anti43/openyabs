package mpv5.db.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import org.junit.jupiter.api.Test;

/**
 * Record locks: a lock conflict (unique key violation) of each database is
 * told apart from other errors (a closed connection, a foreign key)
 */
class RecordLockSqlTest {

    @Test
    void duplicateKeyOfEachDatabase() {
        //MySQL / MariaDB: 23000 with error 1062
        assertTrue(QueryHandler.isDuplicateKey(new SQLIntegrityConstraintViolationException("Duplicate entry 'contacts-1' for key 'tablelock.cname'", "23000", 1062)));
        //PostgreSQL, H2, Derby: 23505
        assertTrue(QueryHandler.isDuplicateKey(new SQLException("duplicate key value violates unique constraint", "23505", 0)));
        assertTrue(QueryHandler.isDuplicateKey(new SQLException("Unique index or primary key violation", "23505", 23505)));
        assertTrue(QueryHandler.isDuplicateKey(new SQLException("The statement was aborted because it would have caused a duplicate key value", "23505", 20000)));
        //as the cause of another exception
        assertTrue(QueryHandler.isDuplicateKey(new SQLException("batch", "HY000", 0, new SQLException("dup", "23505", 0))));
    }

    @Test
    void otherErrorsAreNoLockConflict() {
        //MySQL foreign key (an unknown user), same SQLState 23000
        assertFalse(QueryHandler.isDuplicateKey(new SQLIntegrityConstraintViolationException("Cannot add or update a child row", "23000", 1452)));
        //closed statement / connection, lost connection (MySQL wait_timeout)
        assertFalse(QueryHandler.isDuplicateKey(new SQLException("No operations allowed after statement closed.", "S1009", 0)));
        assertFalse(QueryHandler.isDuplicateKey(new SQLException("Communications link failure", "08S01", 0)));
        assertFalse(QueryHandler.isDuplicateKey(new SQLException("Connection is closed", "08003", 0)));
        //PostgreSQL foreign key
        assertFalse(QueryHandler.isDuplicateKey(new SQLException("violates foreign key constraint", "23503", 0)));
    }

    @Test
    void lockTableWithValidPrefixOnly() throws Exception {
        java.lang.reflect.Field f = DatabaseConnection.class.getDeclaredField("prefix");
        f.setAccessible(true);
        Object before = f.get(null);
        try {
            for (String none : new String[]{null, "", "  ", "null", "NULL", "x; DROP TABLE users", "a-b"}) {
                f.set(null, none);
                assertEquals("", QueryHandler.validPrefix(), String.valueOf(none));
                assertEquals("tablelock", QueryHandler.lockTable());
            }
            f.set(null, "yabs_");
            assertEquals("yabs_tablelock", QueryHandler.lockTable());
        } finally {
            f.set(null, before);
        }
    }
}
