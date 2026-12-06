package sh.pcx.xhomes.common.config;

/** Where the plugin keeps its data; chosen with {@code storage.type}. */
public enum StorageType {
    /** A local file; zero setup, one server. */
    SQLITE,
    /** A shared MySQL or MariaDB database; needed when several servers (or a proxy) share data. */
    MYSQL
}
