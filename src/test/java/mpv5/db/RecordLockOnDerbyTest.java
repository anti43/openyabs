package mpv5.db;

import mpv5.db.common.ConnectionTypeHandler;
import org.junit.jupiter.api.Test;

/**
 * Record locks (auto lock, manual lock, reconnect, release) on Derby, see
 * {@link AppOnDatabase#recordLocking}
 */
class RecordLockOnDerbyTest extends AppOnDatabase {

    @Test
    void recordLocks() throws Exception {
        recordLocking(ConnectionTypeHandler.DERBY_DRIVER, tmp.resolve("derby").toString(), "yabs", "", "");
    }
}
