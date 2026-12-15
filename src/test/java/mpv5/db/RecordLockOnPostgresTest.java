package mpv5.db;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import mpv5.db.common.ConnectionTypeHandler;
import org.junit.jupiter.api.Test;

/**
 * Record locks (auto lock, manual lock, reconnect, release) on Postgres, see
 * {@link AppOnDatabase#recordLocking}; runs when YABS_TEST_POSTGRES contains a
 * JDBC URL (a new database yabs_lock_&lt;time&gt; is created)
 */
class RecordLockOnPostgresTest extends AppOnDatabase {

    @Test
    void recordLocks() throws Exception {
        String[] server = serverFromEnv("YABS_TEST_POSTGRES");
        assumeTrue(server != null, "YABS_TEST_POSTGRES not set");
        recordLocking(ConnectionTypeHandler.POSTGRES_DRIVER, server[0], "yabs_lock_" + System.currentTimeMillis(), server[1], server[2]);
    }
}
