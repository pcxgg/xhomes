package sh.pcx.xhomes.common.config;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The {@code storage:} section, shared by every platform's config so they all describe the
 * same database the same way. Immutable; any thread.
 *
 * @param type                backend
 * @param sqliteFile          file name inside the plugin data folder, or an absolute path
 * @param ssl                 require TLS to the MySQL/MariaDB server
 * @param sslVerify           with {@code ssl}, check the server's certificate and that it names
 *                            {@code host}; without it the connection is encrypted but anyone who
 *                            can intercept it could pose as the database
 * @param properties          extra JDBC driver properties, passed through verbatim
 * @param tablePrefix         prefix of every table the plugin creates
 * @param poolSize            maximum pooled connections (MySQL/MariaDB; SQLite always uses 1)
 * @param connectionTimeoutMs how long to wait for a connection before a query fails
 * @param refreshIntervalMs   how often the cache is re-read from a shared database
 * @param retryIntervalMs     pause between reconnect / write retries while the database is down
 */
public record StorageSettings(StorageType type, String sqliteFile, String host, int port,
                              String database, String username, String password, boolean ssl,
                              boolean sslVerify,
                              Map<String, String> properties, String tablePrefix, int poolSize,
                              long connectionTimeoutMs, long refreshIntervalMs,
                              long retryIntervalMs) {

    public static final String DEFAULT_TABLE_PREFIX = "xhomes_";
    public static final String DEFAULT_SQLITE_FILE = "data.db";
    private static final Pattern TABLE_PREFIX = Pattern.compile("[A-Za-z0-9_]{0,32}");

    public StorageSettings {
        properties = Map.copyOf(properties);
    }

    /**
     * Reads the section; bad values are reported to {@code reader} and replaced by defaults.
     *
     * @param defaultType           type used when {@code storage.type} is absent or invalid
     * @param allowed               types this platform supports
     * @param defaultRefreshSeconds platform default for {@code storage.refresh-interval-seconds}
     */
    public static StorageSettings read(ConfigReader reader, StorageType defaultType,
                                       Set<StorageType> allowed, int defaultRefreshSeconds) {
        StorageType type = parseType(reader, defaultType, allowed);

        String prefix = reader.string("storage.table-prefix", DEFAULT_TABLE_PREFIX);
        if (!TABLE_PREFIX.matcher(prefix).matches()) {
            reader.problem("storage.table-prefix: '" + prefix + "' may only contain letters, digits and "
                    + "underscores (max 32), using '" + DEFAULT_TABLE_PREFIX + "'");
            prefix = DEFAULT_TABLE_PREFIX;
        }

        String sqliteFile = reader.string("storage.sqlite.file", DEFAULT_SQLITE_FILE).trim();
        if (sqliteFile.isEmpty()) {
            reader.problem("storage.sqlite.file: empty, using '" + DEFAULT_SQLITE_FILE + "'");
            sqliteFile = DEFAULT_SQLITE_FILE;
        }

        return new StorageSettings(
                type,
                sqliteFile,
                reader.string("storage.mysql.host", "localhost").trim(),
                reader.integer("storage.mysql.port", 3306, 1, 65535),
                reader.string("storage.mysql.database", "minecraft").trim(),
                reader.string("storage.mysql.username", "root"),
                reader.string("storage.mysql.password", ""),
                reader.bool("storage.mysql.ssl", false),
                reader.bool("storage.mysql.ssl-verify", true),
                reader.stringMap("storage.mysql.properties"),
                prefix,
                reader.integer("storage.pool.maximum-size", 2, 1, 16),
                reader.integer("storage.pool.connection-timeout-ms", 5000, 250, 60_000),
                reader.integer("storage.refresh-interval-seconds", defaultRefreshSeconds, 1, 3600) * 1000L,
                reader.integer("storage.retry-interval-seconds", 10, 1, 3600) * 1000L);
    }

    private static StorageType parseType(ConfigReader reader, StorageType def, Set<StorageType> allowed) {
        String raw = reader.string("storage.type", def.name()).trim().toLowerCase(Locale.ROOT);
        StorageType type = switch (raw) {
            case "sqlite" -> StorageType.SQLITE;
            case "mysql", "mariadb" -> StorageType.MYSQL;
            default -> null;
        };
        if (type == null) {
            reader.problem("storage.type: '" + raw + "' is not one of " + names(allowed) + ", using "
                    + def.name().toLowerCase(Locale.ROOT));
            return def;
        }
        if (!allowed.contains(type)) {
            reader.problem("storage.type: '" + raw + "' is not supported here (allowed: " + names(allowed)
                    + "), using " + def.name().toLowerCase(Locale.ROOT));
            return def;
        }
        return type;
    }

    private static String names(Set<StorageType> types) {
        return types.stream().map(t -> t.name().toLowerCase(Locale.ROOT)).sorted().toList().toString();
    }

    /** The full name of one of the plugin's tables. */
    public String table(String name) {
        return tablePrefix + name;
    }

    /** A description safe to log: never includes the password. */
    public String describe() {
        return switch (type) {
            case SQLITE -> "SQLite (" + sqliteFile + ")";
            case MYSQL -> "MySQL/MariaDB (" + username + "@" + host + ":" + port + "/" + database
                    + (!ssl ? "" : sslVerify ? ", TLS" : ", TLS without certificate check") + ")";
        };
    }
}
