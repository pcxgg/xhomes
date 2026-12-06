package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.Map;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.config.StorageType;

/** The storage contract against a SQLite file in a temporary folder. */
class SqliteStorageTest extends StorageContractTest {

    @Override
    StorageSettings settings() {
        return new StorageSettings(StorageType.SQLITE, "data/test.db", "localhost", 3306, "minecraft", "root", "",
                false, Map.of(), StorageSettings.DEFAULT_TABLE_PREFIX, 2, 5_000, 30_000, 10_000);
    }

    @Override
    void cleanUp() {
        // The temporary folder, and the database file with it, is deleted by JUnit.
    }

    @Test
    void theDatabaseFileAndItsFolderAreCreated() throws Exception {
        writer();
        assertTrue(Files.isRegularFile(dataFolder.resolve("data/test.db")));
    }
}
