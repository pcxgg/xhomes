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
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;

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
    private final String homes;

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
        this.homes = settings.table("homes");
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

    private static final String COLUMNS = "uuid, name, world, x, y, z, yaw, pitch, created_at, updated_at";

    @Override
    public List<Home> loadHomes() throws StorageException {
        List<Home> out = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("SELECT " + COLUMNS + " FROM " + homes);
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                Home home = read(rows);
                if (home != null) {
                    out.add(home);
                }
            }
        } catch (SQLException e) {
            throw failure("load the homes", e);
        }
        return out;
    }

    @Override
    public List<Home> loadHomes(UUID owner) throws StorageException {
        try (Connection connection = connection()) {
            return selectHomes(connection, owner.toString());
        } catch (SQLException e) {
            throw failure("load the homes of " + owner, e);
        }
    }

    @Override
    public List<Home> setHome(Home home, int limit) throws StorageException {
        String id = home.owner().toString();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                int updated;
                try (PreparedStatement update = connection.prepareStatement(
                        "UPDATE " + homes + " SET world = ?, x = ?, y = ?, z = ?, yaw = ?, pitch = ?, updated_at = ?"
                                + " WHERE uuid = ? AND name = ? AND updated_at <= ?")) {
                    update.setString(1, clip(home.world(), 255));
                    update.setDouble(2, home.x());
                    update.setDouble(3, home.y());
                    update.setDouble(4, home.z());
                    update.setDouble(5, home.yaw());
                    update.setDouble(6, home.pitch());
                    update.setLong(7, home.updatedAt());
                    update.setString(8, id);
                    update.setString(9, home.name());
                    update.setLong(10, home.updatedAt());
                    updated = update.executeUpdate();
                }
                // No row was updated: the home is new, or it was set later than this write (which
                // then loses). Only a new home is inserted, and only below the limit.
                if (updated == 0) {
                    List<Home> existing = selectHomes(connection, id);
                    boolean present = existing.stream().anyMatch(other -> other.name().equals(home.name()));
                    if (!present && HomeLimits.allowsAnother(limit, existing.size())) {
                        try (PreparedStatement insert = connection.prepareStatement(
                                "INSERT INTO " + homes + " (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                            insert.setString(1, id);
                            insert.setString(2, home.name());
                            insert.setString(3, clip(home.world(), 255));
                            insert.setDouble(4, home.x());
                            insert.setDouble(5, home.y());
                            insert.setDouble(6, home.z());
                            insert.setDouble(7, home.yaw());
                            insert.setDouble(8, home.pitch());
                            insert.setLong(9, home.updatedAt());
                            insert.setLong(10, home.updatedAt());
                            insert.executeUpdate();
                        }
                    }
                }
                List<Home> stored = selectHomes(connection, id);
                connection.commit();
                return stored;
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw failure("save the home " + home.name() + " of " + id, e);
        }
    }

    @Override
    public List<Home> deleteHome(UUID owner, String name, long at) throws StorageException {
        String id = owner.toString();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement delete = connection.prepareStatement(
                        "DELETE FROM " + homes + " WHERE uuid = ? AND name = ? AND updated_at <= ?")) {
                    delete.setString(1, id);
                    delete.setString(2, name);
                    delete.setLong(3, at);
                    delete.executeUpdate();
                }
                List<Home> stored = selectHomes(connection, id);
                connection.commit();
                return stored;
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw failure("delete the home " + name + " of " + id, e);
        }
    }

    private List<Home> selectHomes(Connection connection, String id) throws SQLException {
        List<Home> out = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT " + COLUMNS + " FROM " + homes + " WHERE uuid = ? ORDER BY name")) {
            select.setString(1, id);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    Home home = read(rows);
                    if (home != null) {
                        out.add(home);
                    }
                }
            }
        }
        return out;
    }

    private static Home read(ResultSet rows) throws SQLException {
        UUID uuid;
        try {
            uuid = UUID.fromString(rows.getString("uuid"));
        } catch (IllegalArgumentException | NullPointerException e) {
            // A row edited by hand; skipped rather than failing the whole load.
            return null;
        }
        return new Home(uuid, rows.getString("name"), rows.getString("world"), rows.getDouble("x"),
                rows.getDouble("y"), rows.getDouble("z"), (float) rows.getDouble("yaw"),
                (float) rows.getDouble("pitch"), rows.getLong("created_at"), rows.getLong("updated_at"));
    }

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
