package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/**
 * Which failures {@link SqlDataStorage#setHome} runs its transaction again for. The concurrent
 * behaviour itself is in {@link StorageContractTest} (two storage handles on one database).
 */
class TransactionRetryTest {

    @Test
    void aDeadlockIsRecognisedByMysqlsErrorCodeOrTheSqlState() {
        assertTrue(SqlDataStorage.isDeadlock(new SQLException(
                "Deadlock found when trying to get lock; try restarting transaction", "40001", 1213)));
        assertTrue(SqlDataStorage.isDeadlock(new SQLException("deadlock", null, 1213)));
        assertTrue(SqlDataStorage.isDeadlock(new SQLException("serialization failure", "40001", 0)));
    }

    @Test
    void otherFailuresAreNotRetried() {
        assertFalse(SqlDataStorage.isDeadlock(new SQLException("Duplicate entry", "23000", 1062)));
        assertFalse(SqlDataStorage.isDeadlock(new SQLException("Lock wait timeout exceeded", "HY000", 1205)));
        assertFalse(SqlDataStorage.isDeadlock(new SQLException("database is locked", null, 5)));
    }
}
