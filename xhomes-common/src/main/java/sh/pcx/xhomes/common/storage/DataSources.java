package sh.pcx.xhomes.common.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertPathBuilderException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.net.ssl.SSLPeerUnverifiedException;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.config.StorageType;
import sh.pcx.xhomes.common.pcxapi.ServiceClient;

/**
 * Builds the HikariCP pool for a {@link StorageSettings}: one place that knows the JDBC URLs,
 * driver names and pool sizes of both backends. Called on the storage thread.
 */
public final class DataSources {

    /** How long a SQLite statement waits for a lock another connection holds. */
    static final int SQLITE_BUSY_TIMEOUT_MS = 5_000;
    private static final long SQLITE_BUSY_RETRY_MS = 20;

    private DataSources() {
    }

    public static SqlDialect dialect(StorageSettings settings) {
        return settings.type() == StorageType.SQLITE ? SqlDialect.SQLITE : SqlDialect.MYSQL;
    }

    /**
     * @param dataFolder base for a relative SQLite file name
     * @throws StorageException if the pool cannot be created (no driver on the server, database
     *                          down, bad credentials); nothing is left open in that case
     */
    public static HikariDataSource create(StorageSettings settings, Path dataFolder, String poolName)
            throws StorageException {
        return create(settings, dataFolder, poolName, JdbcDrivers::find);
    }

    /** @param drivers picks the driver from a list: {@link JdbcDrivers#find}, except in tests */
    static HikariDataSource create(StorageSettings settings, Path dataFolder, String poolName,
                                   Function<List<JdbcDrivers.Driver>, Optional<JdbcDrivers.Driver>> drivers)
            throws StorageException {
        HikariConfig config = new HikariConfig();
        config.setPoolName(poolName);
        config.setConnectionTimeout(settings.connectionTimeoutMs());
        // Fail fast in the constructor when the database is unreachable; DataService retries.
        config.setInitializationFailTimeout(settings.connectionTimeoutMs());

        switch (settings.type()) {
            case SQLITE -> {
                Path file = dataFolder.resolve(settings.sqliteFile()).toAbsolutePath();
                try {
                    Files.createDirectories(file.getParent());
                } catch (IOException e) {
                    throw new StorageException("Cannot create " + file.getParent() + ": " + e.getMessage(), e);
                }
                JdbcDrivers.Driver driver = drivers.apply(JdbcDrivers.SQLITE)
                        .orElseThrow(() -> new StorageException(JdbcDrivers.sqliteMissing()));
                useDriver(config, driver);
                config.setJdbcUrl(driver.urlPrefix() + file);
                // SQLite has a single writer; one connection avoids SQLITE_BUSY within this
                // plugin. Another process on the file (a second server, a tool, a backup) is
                // waited for: the driver sets the busy timeout first thing on a new connection.
                config.setMaximumPoolSize(1);
                config.addDataSourceProperty("busy_timeout", String.valueOf(SQLITE_BUSY_TIMEOUT_MS));
                // A transaction takes the write lock at BEGIN, where the busy timeout applies. A
                // deferred one that has read first fails at once with SQLITE_BUSY when it then
                // writes while another connection holds the lock.
                config.addDataSourceProperty("transaction_mode", "IMMEDIATE");
                // WAL is set once the pool is up (useWal), not as a connection property: the
                // switch does not wait for the busy timeout.
            }
            case MYSQL -> {
                JdbcDrivers.Driver driver = drivers.apply(JdbcDrivers.MYSQL)
                        .orElseThrow(() -> new StorageException(JdbcDrivers.mysqlMissing()));
                useDriver(config, driver);
                config.setJdbcUrl(driver.urlPrefix() + settings.host() + ":" + settings.port() + "/"
                        + settings.database());
                config.setUsername(settings.username());
                config.setPassword(settings.password());
                // A plugin like this issues a handful of queries a minute: a small pool that may
                // shrink to one idle connection is plenty.
                config.setMaximumPoolSize(settings.poolSize());
                config.setMinimumIdle(1);
                config.setKeepaliveTime(120_000);
                for (Map.Entry<String, String> property : dataSourceProperties(driver, settings).entrySet()) {
                    config.addDataSourceProperty(property.getKey(), property.getValue());
                }
            }
        }

        HikariDataSource source;
        try {
            source = new HikariDataSource(config);
        } catch (RuntimeException e) {
            throw new StorageException("Cannot connect to " + settings.describe() + ": " + rootMessage(e), e);
        }
        if (settings.type() == StorageType.SQLITE) {
            try (Connection connection = source.getConnection()) {
                useWal(connection);
            } catch (SQLException | RuntimeException e) {
                source.close();
                throw new StorageException("Cannot connect to " + settings.describe() + ": " + rootMessage(e), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                source.close();
                throw new StorageException("Interrupted while opening " + settings.describe(), e);
            }
        }
        return source;
    }

    /**
     * Has the pool load {@code driver} by name, which it does through the same class loaders
     * {@link JdbcDrivers#find} checked.
     */
    private static void useDriver(HikariConfig config, JdbcDrivers.Driver driver) throws StorageException {
        try {
            config.setDriverClassName(driver.className());
        } catch (RuntimeException e) {
            throw new StorageException("Cannot load the JDBC driver " + driver.className() + ": " + rootMessage(e), e);
        }
    }

    /**
     * Every driver property of the MySQL/MariaDB pool: encryption, timeouts, then the owner's
     * {@code storage.mysql.properties}, which win (a trust store, or an sslMode of their own).
     */
    static Map<String, String> dataSourceProperties(JdbcDrivers.Driver driver, StorageSettings settings) {
        Map<String, String> out = new LinkedHashMap<>(mysqlProperties(driver, settings.ssl(), settings.sslVerify()));
        out.put("connectTimeout", String.valueOf(settings.connectionTimeoutMs()));
        out.put("socketTimeout", "30000");
        out.putAll(settings.properties());
        return out;
    }

    /**
     * Encryption and character set for the MySQL/MariaDB driver in use; each names them its own
     * way. With {@code ssl} and {@code ssl-verify} the server's certificate is checked against
     * Java's trusted authorities (or the trust store the owner names in {@code properties}) and
     * its name against the host: MySQL Connector/J's {@code VERIFY_IDENTITY}, MariaDB's
     * {@code verify-full}. Connector/J 5 checks the certificate but cannot check the host name.
     * With {@code ssl-verify: false} the connection is encrypted and not checked, as MySQL's
     * {@code REQUIRED}.
     */
    static Map<String, String> mysqlProperties(JdbcDrivers.Driver driver, boolean ssl, boolean sslVerify) {
        boolean verify = ssl && sslVerify;
        return switch (driver.className()) {
            case "org.mariadb.jdbc.Driver" -> Map.of("sslMode", !ssl ? "disable" : verify ? "verify-full" : "trust");
            case "com.mysql.jdbc.Driver" -> Map.of(
                    "useSSL", String.valueOf(ssl),
                    "requireSSL", String.valueOf(ssl),
                    "verifyServerCertificate", String.valueOf(verify),
                    "characterEncoding", "UTF-8");
            default -> Map.of(
                    "sslMode", !ssl ? "DISABLED" : verify ? "VERIFY_IDENTITY" : "REQUIRED",
                    "characterEncoding", "UTF-8");
        };
    }

    /**
     * Switches the SQLite file to WAL, which lets readers (a backup, another tool) work while the
     * plugin writes. The mode is stored in the file, so every later connection uses it.
     *
     * <p>The switch does not wait for the busy timeout: while another connection opens the same
     * file at that moment it fails at once with SQLITE_BUSY. It is retried for as long as the
     * busy timeout would have waited.
     */
    static void useWal(Connection connection) throws SQLException, InterruptedException {
        long deadline = System.nanoTime() + SQLITE_BUSY_TIMEOUT_MS * 1_000_000L;
        try (Statement statement = connection.createStatement()) {
            while (true) {
                try {
                    statement.execute("PRAGMA journal_mode = WAL");
                    return;
                } catch (SQLException e) {
                    if (!isBusy(e) || System.nanoTime() - deadline > 0) {
                        throw e;
                    }
                    Thread.sleep(SQLITE_BUSY_RETRY_MS);
                }
            }
        }
    }

    /** SQLITE_BUSY, with or without an extended result code. */
    static boolean isBusy(SQLException e) {
        return (e.getErrorCode() & 0xff) == 5 || (e.getMessage() != null && e.getMessage().contains("SQLITE_BUSY"));
    }

    /**
     * What the console says first when the database server's certificate did not pass the check,
     * before the driver's own text (which on its own reads like "Path does not chain with any of
     * the trust anchors").
     */
    static final String CERTIFICATE_REFUSED = "The database server's certificate could not be verified, so "
            + "xHomes refused the connection (storage.mysql.ssl-verify is on: the certificate must be trusted "
            + "by Java and be for the host in storage.mysql.host). For a self-signed certificate or your own "
            + "authority, name a trust store under storage.mysql.properties (trustCertificateKeyStoreUrl for "
            + "MySQL Connector/J, serverSslCert for MariaDB Connector/J), or set storage.mysql.ssl-verify to "
            + "false to encrypt without the check. See " + ServiceClient.DOCS_URL + " (Storage). The driver said: ";

    /** The innermost message of {@code error}; a certificate refusal is explained first. */
    static String rootMessage(Throwable error) {
        Throwable root = error;
        boolean certificate = isCertificateFailure(root);
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
            certificate |= isCertificateFailure(root);
        }
        String message = root.getMessage();
        String text = message == null ? root.getClass().getSimpleName() : message.strip();
        return certificate ? CERTIFICATE_REFUSED + text : text;
    }

    /**
     * Whether {@code error} is the TLS certificate or host name check failing (not, say, a server
     * without TLS or a wrong password). Drivers wrap these differently, so both the exception
     * types and the JDK's and drivers' wording are recognised.
     */
    static boolean isCertificateFailure(Throwable error) {
        if (error instanceof CertificateException || error instanceof CertPathValidatorException
                || error instanceof CertPathBuilderException || error instanceof SSLPeerUnverifiedException) {
            return true;
        }
        String message = error.getMessage();
        return message != null && CERTIFICATE_WORDS.matcher(message).find();
    }

    private static final Pattern CERTIFICATE_WORDS = Pattern.compile(
            "(?i)PKIX|trust anchor|certification path|subject alternative name|certificate|hostname verification"
                    + "|host name verification|doesn't match any of the subject|does not match the host");
}
