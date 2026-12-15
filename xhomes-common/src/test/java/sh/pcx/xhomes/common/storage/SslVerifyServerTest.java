package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.testkit.TestDatabases;

/**
 * {@code ssl-verify} against a real MySQL/MariaDB server whose certificate is for the name
 * {@code localhost} only and signed by a throwaway authority, with MySQL Connector/J (what Spigot,
 * Paper and Folia ship) and MariaDB Connector/J: with the authority given as a trust store through
 * {@code storage.mysql.properties} the connection is made and encrypted; without it, or under
 * another name for the same server ({@code 127.0.0.1}), it is refused; {@code ssl-verify: false}
 * connects, encrypted, without checking.
 *
 * <p>Runs when {@code XHOMES_TEST_MYSQL_SSL_URL} ({@code mysql://user:password@localhost:port/db})
 * and {@code XHOMES_TEST_MYSQL_SSL_CA} (the authority's PEM file) are set.
 */
@EnabledIfEnvironmentVariable(named = SslVerifyServerTest.CA, matches = ".+")
@EnabledIfEnvironmentVariable(named = SslVerifyServerTest.URL, matches = ".+")
class SslVerifyServerTest {

    static final String URL = "XHOMES_TEST_MYSQL_SSL_URL";
    static final String CA = "XHOMES_TEST_MYSQL_SSL_CA";

    @TempDir
    Path data;

    static JdbcDrivers.Driver driver(String name) {
        return JdbcDrivers.MYSQL.stream()
                .filter(d -> d.className().equals(name.equals("mariadb") ? "org.mariadb.jdbc.Driver" : "com.mysql.cj.jdbc.Driver"))
                .findFirst().orElseThrow();
    }

    /** The owner's trust store for {@code driver}, as config.yml's comments describe it. */
    Map<String, String> trustStore(String driver) throws Exception {
        String ca = System.getenv(CA);
        if (driver.equals("mariadb")) {
            return Map.of("serverSslCert", ca);
        }
        Path store = data.resolve("truststore.p12");
        keytool("-importcert", "-noprompt", "-alias", "ca", "-file", ca, "-keystore", store.toString(),
                "-storetype", "PKCS12", "-storepass", "changeit");
        return Map.of("trustCertificateKeyStoreUrl", store.toUri().toString(),
                "trustCertificateKeyStoreType", "PKCS12",
                "trustCertificateKeyStorePassword", "changeit");
    }

    static void keytool(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), out);
    }

    static StorageSettings settings(String host, boolean verify, Map<String, String> extra) {
        StorageSettings b = TestDatabases.mysql(System.getenv(URL));
        Map<String, String> properties = new HashMap<>(b.properties());
        properties.putAll(extra);
        return new StorageSettings(b.type(), b.sqliteFile(), host, b.port(), b.database(), b.username(),
                b.password(), true, verify, properties, b.tablePrefix(), 1, 3_000, 30_000, 10_000);
    }

    HikariDataSource open(String driver, StorageSettings s) throws StorageException {
        return DataSources.create(s, data, "ssl-test", list -> Optional.of(driver(driver)));
    }

    static String cipher(Connection c) throws Exception {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
            return rs.next() ? String.valueOf(rs.getString(2)) : "";
        }
    }

    static void assertEncrypted(HikariDataSource ds) throws Exception {
        try (Connection c = ds.getConnection()) {
            String cipher = cipher(c);
            assertFalse(cipher.isBlank() || cipher.equals("null"), "encrypted: " + cipher);
        }
    }

    /** Refused by the certificate or name check, not by anything else (a password, a port). */
    static void assertRefusedByTheCheck(StorageException refused) {
        String m = refused.getMessage();
        assertTrue(m.startsWith("Cannot connect to"), m);
        assertTrue(m.contains(": " + DataSources.CERTIFICATE_REFUSED), "explained in plain words: " + m);
        assertTrue(Pattern.compile("(?i)certificat|hostname|host name|trust anchor|identity|PKIX").matcher(m).find(), m);
    }

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "mariadb"})
    void verifiedWithTheOwnersTrustStoreConnectsEncrypted(String driver) throws Exception {
        try (HikariDataSource ds = open(driver, settings("localhost", true, trustStore(driver)))) {
            assertEncrypted(ds);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "mariadb"})
    void verifiedWithoutTheTrustStoreTheSelfSignedServerIsRefused(String driver) {
        assertRefusedByTheCheck(assertThrows(StorageException.class,
                () -> open(driver, settings("localhost", true, Map.of())).close()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "mariadb"})
    void aNameTheCertificateIsNotForIsRefusedEvenWithTheTrustStore(String driver) throws Exception {
        Map<String, String> trust = trustStore(driver);
        assertRefusedByTheCheck(assertThrows(StorageException.class,
                () -> open(driver, settings("127.0.0.1", true, trust)).close()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "mariadb"})
    void sslVerifyOffEncryptsWithoutChecking(String driver) throws Exception {
        try (HikariDataSource ds = open(driver, settings("127.0.0.1", false, Map.of()))) {
            assertEncrypted(ds);
        }
    }
}
