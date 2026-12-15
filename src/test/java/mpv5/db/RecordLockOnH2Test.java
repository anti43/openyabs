package mpv5.db;

import mpv5.db.common.ConnectionTypeHandler;
import org.junit.jupiter.api.Test;

/**
 * Record locks (auto lock, manual lock, reconnect, release) on H2, see
 * {@link AppOnDatabase#recordLocking}
 */
class RecordLockOnH2Test extends AppOnDatabase {

    @Test
    void recordLocks() throws Exception {
        recordLocking(ConnectionTypeHandler.H2_DRIVER, tmp.resolve("h2").toString(), "yabs", "", "");
    }
}
