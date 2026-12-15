package sh.pcx.xhomes.common.testkit;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.config.StorageType;

/**
 * Test kit: storage settings for the databases tests run on. SQLite is a file in the test's data
 * folder; MySQL/MariaDB is a real server named by an environment variable
 * ({@code mysql://user:password@host:port/database}), with a table prefix of its own per call so
 * tests on one database never meet.
 */
public final class TestDatabases {

    /** The environment variable that names the MySQL/MariaDB server for tests. */
    public static final String MYSQL_URL = "XHOMES_TEST_MYSQL_URL";

    private TestDatabases() {
    }

    /** SQLite in {@code data/test.db} under the data folder. */
    public static StorageSettings sqlite() {
        return new StorageSettings(StorageType.SQLITE, "data/test.db", "localhost", 3306, "minecraft", "root", "",
                false, true, Map.of(), StorageSettings.DEFAULT_TABLE_PREFIX, 2, 5_000, 30_000, 10_000);
    }

    /** The server {@link #MYSQL_URL} names, with a fresh table prefix; fails when it is unset. */
    public static StorageSettings mysql() {
        String url = System.getenv(MYSQL_URL);
        if (url == null || url.isBlank()) {
            throw new IllegalStateException(MYSQL_URL + " is not set; guard the test with "
                    + "@EnabledIfEnvironmentVariable(named = \"" + MYSQL_URL + "\", matches = \".+\")");
        }
        return mysql(url);
    }

    /** The server {@code url} names ({@code mysql://user:password@host:port/database}). */
    public static StorageSettings mysql(String url) {
        URI uri = URI.create(url);
        String user = "root";
        String password = "";
        if (uri.getRawUserInfo() != null) {
            String[] parts = uri.getRawUserInfo().split(":", 2);
            user = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            password = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
        }
        String database = uri.getPath() == null || uri.getPath().length() <= 1 ? "xhomes_test"
                : uri.getPath().substring(1);
        String prefix = "t" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x10000, 0xfffff)) + "_";
        return new StorageSettings(StorageType.MYSQL, "unused.db", uri.getHost(),
                uri.getPort() < 0 ? 3306 : uri.getPort(), database, user, password, false, true,
                Map.of("allowPublicKeyRetrieval", "true"), prefix, 2, 5_000, 30_000, 10_000);
    }
}
