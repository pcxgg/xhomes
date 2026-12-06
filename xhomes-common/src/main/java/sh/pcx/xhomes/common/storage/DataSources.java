package sh.pcx.xhomes.common.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.config.StorageType;

/**
 * Builds the HikariCP pool for a {@link StorageSettings}: one place that knows the JDBC URLs,
 * driver names and pool sizes of both backends. Called on the storage thread.
 */
public final class DataSources {

    // Plain literals on purpose: a proxy jar that shades and relocates the MySQL driver has
    // this constant rewritten along with the classes. Spigot and Paper provide both drivers
    // themselves, so nothing is relocated there.
    private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";
    private static final String SQLITE_DRIVER = "org.sqlite.JDBC";

    private DataSources() {
    }

    public static SqlDialect dialect(StorageSettings settings) {
        return settings.type() == StorageType.SQLITE ? SqlDialect.SQLITE : SqlDialect.MYSQL;
    }

    /**
     * @param dataFolder base for a relative SQLite file name
     * @throws StorageException if the pool cannot be created (driver missing, server down,
     *                          bad credentials); nothing is left open in that case
     */
    public static HikariDataSource create(StorageSettings settings, Path dataFolder, String poolName)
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
                config.setDriverClassName(SQLITE_DRIVER);
                config.setJdbcUrl("jdbc:sqlite:" + file);
                // SQLite has a single writer; one connection avoids SQLITE_BUSY entirely.
                config.setMaximumPoolSize(1);
                config.addDataSourceProperty("journal_mode", "WAL");
                config.addDataSourceProperty("busy_timeout", "5000");
            }
            case MYSQL -> {
                config.setDriverClassName(MYSQL_DRIVER);
                config.setJdbcUrl("jdbc:mysql://" + settings.host() + ":" + settings.port() + "/"
                        + settings.database());
                config.setUsername(settings.username());
                config.setPassword(settings.password());
                // A plugin like this issues a handful of queries a minute: a small pool that may
                // shrink to one idle connection is plenty.
                config.setMaximumPoolSize(settings.poolSize());
                config.setMinimumIdle(1);
                config.setKeepaliveTime(120_000);
                config.addDataSourceProperty("sslMode", settings.ssl() ? "REQUIRED" : "DISABLED");
                config.addDataSourceProperty("characterEncoding", "UTF-8");
                config.addDataSourceProperty("connectTimeout", String.valueOf(settings.connectionTimeoutMs()));
                config.addDataSourceProperty("socketTimeout", "30000");
                // User-supplied properties win over the defaults above.
                for (Map.Entry<String, String> property : settings.properties().entrySet()) {
                    config.addDataSourceProperty(property.getKey(), property.getValue());
                }
            }
        }

        try {
            return new HikariDataSource(config);
        } catch (RuntimeException e) {
            throw new StorageException("Cannot connect to " + settings.describe() + ": " + rootMessage(e), e);
        }
    }

    static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null ? root.getClass().getSimpleName() : message.strip();
    }
}
