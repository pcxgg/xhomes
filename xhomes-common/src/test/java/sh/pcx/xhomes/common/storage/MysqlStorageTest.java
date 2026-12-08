package sh.pcx.xhomes.common.storage;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.testkit.TestDatabases;

/**
 * The storage contract against a real MySQL or MariaDB server. Skipped unless
 * {@code XHOMES_TEST_MYSQL_URL} is set, e.g.
 * {@code mysql://user:password@127.0.0.1:3306/xhomes_test}. Every test uses its own table prefix
 * and drops its tables afterwards.
 */
@EnabledIfEnvironmentVariable(named = TestDatabases.MYSQL_URL, matches = ".+")
class MysqlStorageTest extends StorageContractTest {

    @Override
    protected StorageSettings settings() {
        return TestDatabases.mysql();
    }
}
