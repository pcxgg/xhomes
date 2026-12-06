package sh.pcx.xhomes.common.storage;

/**
 * The two SQL flavours the plugin speaks. MariaDB uses {@link #MYSQL}. Only DDL differs; the
 * queries are written to run on both.
 */
public enum SqlDialect {
    SQLITE,
    MYSQL;

    /** The suffix of a CREATE TABLE statement. */
    public String tableOptions() {
        return this == MYSQL ? " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4" : "";
    }

    /** The column definition of an auto-increment primary key named {@code id}. */
    public String autoIncrementId() {
        return this == MYSQL ? "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY" : "id INTEGER PRIMARY KEY AUTOINCREMENT";
    }
}
