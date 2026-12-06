package sh.pcx.xhomes.common.storage;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.model.PlayerRecord;

/**
 * {@link DataStorage} on SQLite or MySQL/MariaDB through a small HikariCP pool. The SQL is
 * portable; the dialect only matters for DDL (see {@link Migrations}) and for reading the
 * database server's clock. Storage thread only.
 */
public final class SqlDataStorage implements DataStorage {

    private final StorageSettings settings;
    private final Path dataFolder;
    private final SqlDialect dialect;
    private final boolean readOnly;
    private final Consumer<String> info;
    private final String poolName;
    // TEMPLATE-SAMPLE: the sample feature's table.
    private final String players;

    private volatile HikariDataSource dataSource;

    /**
     * @param readOnly never create or migrate tables; {@link #init} fails with
     *                 {@link SchemaNotReadyException} until a writer has done so (a proxy)
     * @param info     receives one-line progress messages (migration results)
     * @param poolName names the pool's threads, e.g. the plugin name
     */
    public SqlDataStorage(StorageSettings settings, Path dataFolder, boolean readOnly, Consumer<String> info,
                          String poolName) {
        this.settings = settings;
        this.dataFolder = dataFolder;
        this.dialect = DataSources.dialect(settings);
        this.readOnly = readOnly;
        this.info = info;
        this.poolName = poolName;
        this.players = settings.table("players");
    }

    @Override
    public synchronized void init() throws StorageException {
        close();
        HikariDataSource created = DataSources.create(settings, dataFolder, poolName);
        try (Connection connection = created.getConnection()) {
            if (readOnly) {
                int version = Migrations.currentVersion(connection, settings.tablePrefix());
                if (version < Migrations.CURRENT_VERSION) {
                    throw new SchemaNotReadyException(version == 0
                            ? "the database has no tables with prefix '" + settings.tablePrefix() + "' yet"
                            : "the database schema is at version " + version + " and a server has not updated it");
                }
                if (version > Migrations.CURRENT_VERSION) {
                    throw new SchemaNotReadyException("the database schema (version " + version
                            + ") is newer than this plugin understands; update it");
                }
            } else {
                Migrations.Result result = Migrations.migrate(connection, dialect, settings.tablePrefix(),
                        System.currentTimeMillis());
                if (result.changed()) {
                    info.accept("Database schema updated from version " + result.fromVersion() + " to "
                            + result.toVersion());
                }
            }
        } catch (SQLException e) {
            created.close();
            throw new StorageException("Cannot prepare the database: " + DataSources.rootMessage(e), e);
        } catch (StorageException e) {
            created.close();
            throw e;
        }
        dataSource = created;
    }

    private Connection connection() throws SQLException {
        HikariDataSource source = dataSource;
        if (source == null || source.isClosed()) {
            throw new SQLException("storage is not connected");
        }
        return source.getConnection();
    }

    /** The database server's clock on MySQL/MariaDB; empty on SQLite, a file on this machine. */
    @Override
    public OptionalLong currentTimeMillis() throws StorageException {
        if (dialect != SqlDialect.MYSQL) {
            return OptionalLong.empty();
        }
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT ROUND(UNIX_TIMESTAMP(NOW(3)) * 1000)")) {
            if (!rows.next()) {
                throw new SQLException("the database did not return its clock");
            }
            return OptionalLong.of(rows.getLong(1));
        } catch (SQLException e) {
            throw failure("read the database clock", e);
        }
    }

    // TEMPLATE-SAMPLE begin: the sample feature's queries. Replace them with your own.

    @Override
    public List<PlayerRecord> loadPlayers() throws StorageException {
        List<PlayerRecord> out = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT uuid, player_name, joins, first_seen, last_seen FROM " + players);
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                PlayerRecord record = read(rows);
                if (record != null) {
                    out.add(record);
                }
            }
        } catch (SQLException e) {
            throw failure("load the players", e);
        }
        return out;
    }

    @Override
    public Optional<PlayerRecord> findPlayer(UUID uuid) throws StorageException {
        try (Connection connection = connection()) {
            return selectPlayer(connection, uuid.toString());
        } catch (SQLException e) {
            throw failure("look up a player", e);
        }
    }

    @Override
    public Optional<PlayerRecord> findPlayer(String name) throws StorageException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT uuid, player_name, joins, first_seen, last_seen FROM " + players
                             + " WHERE LOWER(player_name) = LOWER(?) ORDER BY last_seen DESC")) {
            statement.setString(1, name);
            statement.setMaxRows(1);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? Optional.ofNullable(read(rows)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw failure("look up a player", e);
        }
    }

    @Override
    public PlayerRecord recordJoin(UUID uuid, String name, long at) throws StorageException {
        String id = uuid.toString();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                int updated;
                try (PreparedStatement update = connection.prepareStatement(
                        "UPDATE " + players + " SET player_name = ?, joins = joins + 1, last_seen = ?"
                                + " WHERE uuid = ? AND last_seen < ?")) {
                    update.setString(1, clip(name, 36));
                    update.setLong(2, at);
                    update.setString(3, id);
                    update.setLong(4, at);
                    updated = update.executeUpdate();
                }
                // No row was updated: either the player is new, or this join is already in the
                // row (a retry). Only the first case inserts.
                if (updated == 0 && selectPlayer(connection, id).isEmpty()) {
                    try (PreparedStatement insert = connection.prepareStatement(
                            "INSERT INTO " + players + " (uuid, player_name, joins, first_seen, last_seen)"
                                    + " VALUES (?, ?, 1, ?, ?)")) {
                        insert.setString(1, id);
                        insert.setString(2, clip(name, 36));
                        insert.setLong(3, at);
                        insert.setLong(4, at);
                        insert.executeUpdate();
                    }
                }
                Optional<PlayerRecord> stored = selectPlayer(connection, id);
                connection.commit();
                return stored.orElseThrow(() -> new SQLException("the row of " + id + " is unreadable"));
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw failure("record the join of " + name, e);
        }
    }

    private Optional<PlayerRecord> selectPlayer(Connection connection, String id) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT uuid, player_name, joins, first_seen, last_seen FROM " + players + " WHERE uuid = ?")) {
            select.setString(1, id);
            try (ResultSet rows = select.executeQuery()) {
                return rows.next() ? Optional.ofNullable(read(rows)) : Optional.empty();
            }
        }
    }

    private static PlayerRecord read(ResultSet rows) throws SQLException {
        UUID uuid;
        try {
            uuid = UUID.fromString(rows.getString("uuid"));
        } catch (IllegalArgumentException | NullPointerException e) {
            // A row edited by hand; skipped rather than failing the whole load.
            return null;
        }
        return new PlayerRecord(uuid, rows.getString("player_name"), rows.getInt("joins"),
                rows.getLong("first_seen"), rows.getLong("last_seen"));
    }

    // TEMPLATE-SAMPLE end

    private static String clip(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    private StorageException failure(String action, SQLException e) {
        return new StorageException("Could not " + action + ": " + DataSources.rootMessage(e), e);
    }

    @Override
    public synchronized void close() {
        HikariDataSource source = dataSource;
        dataSource = null;
        if (source != null) {
            source.close();
        }
    }
}
