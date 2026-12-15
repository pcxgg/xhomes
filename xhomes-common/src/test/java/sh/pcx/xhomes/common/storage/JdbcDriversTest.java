package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.testkit.TestDatabases;

/**
 * The JDBC driver is the server's: the MySQL one first, then MariaDB's, then Connector/J 5, each
 * with its own URL scheme and SSL settings. A server without one gets a message that says what
 * to do, as a storage failure (the outage mode), never an unexpected error.
 */
class JdbcDriversTest {

    @TempDir
    Path dataFolder;

    private static Optional<JdbcDrivers.Driver> mysqlWith(String... classes) {
        Set<String> present = Set.of(classes);
        return JdbcDrivers.find(JdbcDrivers.MYSQL, present::contains);
    }

    @Test
    void mysqlConnectorIsPreferred() {
        assertEquals("com.mysql.cj.jdbc.Driver",
                mysqlWith("com.mysql.jdbc.Driver", "org.mariadb.jdbc.Driver", "com.mysql.cj.jdbc.Driver")
                        .orElseThrow().className());
    }

    @Test
    void mariadbDriverUsesItsOwnScheme() {
        JdbcDrivers.Driver driver = mysqlWith("org.mariadb.jdbc.Driver", "com.mysql.jdbc.Driver").orElseThrow();
        assertEquals("org.mariadb.jdbc.Driver", driver.className());
        // MariaDB Connector/J 3 refuses jdbc:mysql:// unless told to permit it.
        assertEquals("jdbc:mariadb://", driver.urlPrefix());
    }

    @Test
    void legacyConnectorIsTheLastChoice() {
        JdbcDrivers.Driver driver = mysqlWith("com.mysql.jdbc.Driver").orElseThrow();
        assertEquals("com.mysql.jdbc.Driver", driver.className());
        assertEquals("jdbc:mysql://", driver.urlPrefix());
    }

    @Test
    void noDriverFindsNothing() {
        assertTrue(mysqlWith().isEmpty());
    }

    @Test
    void theClassLoaderThatHasTheDriverIsUsed() {
        // The test class path has mysql-connector-j, as a server's has.
        assertEquals("com.mysql.cj.jdbc.Driver", JdbcDrivers.find(JdbcDrivers.MYSQL).orElseThrow().className());
        assertEquals("org.sqlite.JDBC", JdbcDrivers.find(JdbcDrivers.SQLITE).orElseThrow().className());
        // A loader that cannot see it: only the next one in the list finds it.
        ClassLoader blind = new ClassLoader(null) {
        };
        ClassLoader app = JdbcDriversTest.class.getClassLoader();
        assertTrue(JdbcDrivers.find(JdbcDrivers.MYSQL, List.of(blind)).isEmpty());
        assertEquals("com.mysql.cj.jdbc.Driver",
                JdbcDrivers.find(JdbcDrivers.MYSQL, List.of(blind, app)).orElseThrow().className());
    }

    @Test
    void aClassThatIsNoDriverIsNotOne() {
        assertFalse(JdbcDrivers.loads("java.lang.String", JdbcDriversTest.class.getClassLoader()));
        assertTrue(JdbcDrivers.loads("com.mysql.cj.jdbc.Driver", JdbcDriversTest.class.getClassLoader()));
    }

    @Test
    void eachDriverGetsItsOwnSslSettings() {
        assertEquals("DISABLED", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(0), false, true).get("sslMode"));
        assertEquals("disable", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(1), false, true).get("sslMode"));
        assertEquals("false", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(2), false, true).get("useSSL"));
        assertEquals("false", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(2), false, true)
                .get("verifyServerCertificate"), "nothing to verify without ssl");
    }

    @Test
    void sslWithVerifyChecksTheCertificateAndTheHostName() {
        assertEquals("VERIFY_IDENTITY", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(0), true, true).get("sslMode"));
        assertEquals("verify-full", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(1), true, true).get("sslMode"));
        var legacy = DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(2), true, true);
        assertEquals("true", legacy.get("useSSL"));
        assertEquals("true", legacy.get("requireSSL"));
        assertEquals("true", legacy.get("verifyServerCertificate"));
    }

    @Test
    void sslWithoutVerifyEncryptsWithoutChecking() {
        assertEquals("REQUIRED", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(0), true, false).get("sslMode"));
        assertEquals("trust", DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(1), true, false).get("sslMode"));
        var legacy = DataSources.mysqlProperties(JdbcDrivers.MYSQL.get(2), true, false);
        assertEquals("true", legacy.get("requireSSL"));
        assertEquals("false", legacy.get("verifyServerCertificate"));
    }

    @Test
    void theOwnersTrustStorePropertiesReachTheDriver() {
        var base = TestDatabases.mysql("mysql://u:p@db.example:3306/db");
        var settings = new sh.pcx.xhomes.common.config.StorageSettings(base.type(), base.sqliteFile(), base.host(),
                base.port(), base.database(), base.username(), base.password(), true, true,
                java.util.Map.of("trustCertificateKeyStoreUrl", "file:/srv/db/truststore.p12"),
                base.tablePrefix(), 1, 5_000, 30_000, 10_000);
        var props = DataSources.dataSourceProperties(JdbcDrivers.MYSQL.get(0), settings);
        assertEquals("VERIFY_IDENTITY", props.get("sslMode"));
        assertEquals("file:/srv/db/truststore.p12", props.get("trustCertificateKeyStoreUrl"));
        assertEquals("5000", props.get("connectTimeout"));

        var own = new sh.pcx.xhomes.common.config.StorageSettings(base.type(), base.sqliteFile(), base.host(),
                base.port(), base.database(), base.username(), base.password(), true, true,
                java.util.Map.of("sslMode", "VERIFY_CA"), base.tablePrefix(), 1, 5_000, 30_000, 10_000);
        assertEquals("VERIFY_CA", DataSources.dataSourceProperties(JdbcDrivers.MYSQL.get(0), own).get("sslMode"),
                "the owner's own properties win");
    }

    @Test
    void aServerWithoutAMysqlDriverIsAStorageFailureThatSaysWhatToDo() {
        StorageException failure = assertThrows(StorageException.class, () -> DataSources.create(
                TestDatabases.mysql("mysql://u:p@127.0.0.1:1/db"), dataFolder, "test", list -> Optional.empty()));
        String message = failure.getMessage();
        assertTrue(message.contains("com.mysql.cj.jdbc.Driver, org.mariadb.jdbc.Driver, com.mysql.jdbc.Driver"),
                message);
        assertTrue(message.contains("storage.type"), message);
    }

    @Test
    void aServerWithoutSqliteIsAStorageFailureThatSaysWhatToDo() {
        StorageException failure = assertThrows(StorageException.class, () -> DataSources.create(
                TestDatabases.sqlite(), dataFolder, "test", list -> Optional.empty()));
        assertTrue(failure.getMessage().contains("org.sqlite.JDBC"), failure.getMessage());
    }
}
