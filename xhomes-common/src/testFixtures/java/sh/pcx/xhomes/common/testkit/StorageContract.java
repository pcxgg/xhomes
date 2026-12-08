package sh.pcx.xhomes.common.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.storage.DataSources;
import sh.pcx.xhomes.common.storage.Migrations;
import sh.pcx.xhomes.common.storage.SchemaNotReadyException;
import sh.pcx.xhomes.common.storage.SqlDataStorage;
import sh.pcx.xhomes.common.storage.SqlDialect;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * Test kit: what every SQL storage must do, whatever its tables. A plugin's storage test extends
 * this once (its own operations go in the subclass) and runs it on SQLite and on MySQL/MariaDB
 * by overriding {@link #settings()} with {@link TestDatabases#sqlite()} or
 * {@link TestDatabases#mysql(String)}.
 *
 * <p>The contract: an empty database is migrated to {@link Migrations#CURRENT_VERSION}; preparing it
 * again changes nothing; every step can run again after it was applied (MySQL commits DDL on its
 * own, so a step that died half-way runs again from its start); a step that fails is not
 * recorded; a schema from a newer plugin is refused; a read-only client waits for a writer; two
 * servers preparing one empty database at the same moment both start; a shared database reports
 * its clock. {@link #together} runs two storage handles at once for a plugin's own
 * check-then-insert writes.
 */
public abstract class StorageContract {

    @TempDir
    protected Path dataFolder;

    protected StorageSettings settings;
    /** What the storages opened here reported through their info callback. */
    protected final List<String> infos = new CopyOnWriteArrayList<>();
    private final List<SqlDataStorage> opened = new CopyOnWriteArrayList<>();

    /** Settings for an empty database; on a shared server, a table prefix of its own. */
    protected abstract StorageSettings settings();

    @BeforeEach
    void openContract() {
        settings = settings();
    }

    @AfterEach
    void closeContract() throws Exception {
        for (SqlDataStorage storage : opened) {
            storage.close();
        }
        if (DataSources.dialect(settings) == SqlDialect.MYSQL) {
            dropAll();
        }
    }

    /** A storage handle on {@link #settings}, closed after the test; not yet initialised. */
    protected SqlDataStorage open(boolean readOnly) {
        SqlDataStorage storage = new SqlDataStorage(settings, dataFolder, readOnly, infos::add, "test");
        opened.add(storage);
        return storage;
    }

    /** A writing storage handle, initialised (migrated). */
    protected SqlDataStorage writer() throws StorageException {
        SqlDataStorage storage = open(false);
        storage.init();
        return storage;
    }

    /** Runs {@code sql} on a fresh connection. */
    protected void execute(String... sql) throws StorageException, SQLException {
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection();
             Statement statement = connection.createStatement()) {
            for (String line : sql) {
                statement.execute(line);
            }
        }
    }

    protected int schemaVersion() throws StorageException, SQLException {
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection()) {
            return Migrations.currentVersion(connection, settings.tablePrefix());
        }
    }

    /** The tables in the database that carry the plugin's table prefix. */
    protected List<String> tables() throws StorageException, SQLException {
        String query = DataSources.dialect(settings) == SqlDialect.MYSQL
                ? "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()"
                : "SELECT name FROM sqlite_master WHERE type = 'table'";
        List<String> found = new ArrayList<>();
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                String name = rows.getString(1);
                if (name.toLowerCase(Locale.ROOT).startsWith(settings.tablePrefix().toLowerCase(Locale.ROOT))) {
                    found.add(name);
                }
            }
        }
        return found;
    }

    /** Drops every table with the plugin's prefix; for databases that outlive the test. */
    protected void dropAll() throws StorageException, SQLException {
        List<String> drops = new ArrayList<>();
        for (String table : tables()) {
            drops.add("DROP TABLE IF EXISTS " + table);
        }
        if (!drops.isEmpty()) {
            execute(drops.toArray(String[]::new));
        }
    }

    /** One round of {@link #together}: what one of the two servers does. */
    @FunctionalInterface
    protected interface Side<T> {
        T run(SqlDataStorage storage, int round) throws Exception;
    }

    /** Checks the two answers of one round of {@link #together}. */
    @FunctionalInterface
    protected interface Check<T> {
        void check(int round, T first, T second) throws Exception;
    }

    /**
     * Two servers on one database (two handles, each with its own pool), each running its side
     * at the same moment, {@code rounds} times; {@code check} sees both answers of each round.
     * The shape every check-then-insert write needs a test of.
     */
    protected <T> void together(int rounds, Side<T> first, Side<T> second, Check<T> check) throws Exception {
        SqlDataStorage one = writer();
        SqlDataStorage two = writer();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < rounds; round++) {
                int r = round;
                CyclicBarrier start = new CyclicBarrier(2);
                Future<T> a = threads.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return first.run(one, r);
                });
                Future<T> b = threads.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return second.run(two, r);
                });
                check.check(round, a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void anEmptyDatabaseIsMigratedToTheCurrentVersion() throws Exception {
        writer();
        assertEquals(Migrations.CURRENT_VERSION, schemaVersion());
        assertTrue(infos.stream().anyMatch(line -> line.contains("from version 0")), infos.toString());
    }

    @Test
    public void preparingTheDatabaseAgainChangesNothing() throws Exception {
        writer().close();
        infos.clear();
        writer();
        assertEquals(Migrations.CURRENT_VERSION, schemaVersion());
        assertEquals(List.of(), infos);
    }

    @Test
    public void everyStepCanRunAgainAfterItWasApplied() throws Exception {
        writer().close();
        SqlDialect dialect = DataSources.dialect(settings);
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection()) {
            for (Migrations.Step step : Migrations.STEPS) {
                try {
                    step.body().apply(connection, dialect, settings.tablePrefix());
                } catch (SQLException e) {
                    fail("step " + step.version() + " (" + step.description() + ") cannot run again: " + e);
                }
            }
        }
    }

    @Test
    public void aSchemaFromANewerPluginIsRefused() throws Exception {
        writer().close();
        execute("INSERT INTO " + settings.table("schema_version") + " (version, applied_at) VALUES ("
                + (Migrations.CURRENT_VERSION + 1) + ", 0)");

        StorageException error = assertThrows(StorageException.class, this::writer);
        assertTrue(error.getMessage().contains("newer"), error.getMessage());
    }

    @Test
    public void aStepThatFailsIsNotRecordedAndRunsAgainNextTime() throws Exception {
        List<Migrations.Step> steps = new ArrayList<>(Migrations.STEPS);
        int broken = steps.size() + 1;
        steps.add(new Migrations.Step(broken, "broken", (connection, dialect, prefix) -> {
            throw new SQLException("boom");
        }));
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection()) {
            assertThrows(SQLException.class, () -> Migrations.migrate(connection, DataSources.dialect(settings),
                    settings.tablePrefix(), steps, 0));
            assertEquals(broken - 1, Migrations.currentVersion(connection, settings.tablePrefix()));
        }
    }

    @Test
    public void aReadOnlyClientWaitsUntilAWriterHasCreatedTheSchema() throws Exception {
        SqlDataStorage reader = open(true);
        assertThrows(SchemaNotReadyException.class, reader::init);

        writer();
        reader.init();
    }

    /**
     * Two servers starting at once on an empty shared database both run the migration. The one
     * that records a version second must take it as done, not fail on the duplicate key ("Cannot
     * prepare the database: Duplicate entry '1' for key 'PRIMARY'", found with two backends behind
     * a proxy).
     */
    @Test
    public void twoServersPreparingAnEmptyDatabaseAtOnceBothStart() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 8; round++) {
                dropAll();
                SqlDataStorage one = open(false);
                SqlDataStorage two = open(false);
                CyclicBarrier start = new CyclicBarrier(2);
                Future<?> a = threads.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    one.init();
                    return null;
                });
                Future<?> b = threads.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    two.init();
                    return null;
                });
                try {
                    a.get(30, TimeUnit.SECONDS);
                    b.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    fail("round " + round + ": " + e.getCause(), e.getCause());
                }
                one.close();
                two.close();
                assertEquals(Migrations.CURRENT_VERSION, schemaVersion(), "round " + round);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void aSharedDatabaseReportsItsClockAndALocalFileLeavesItToThisMachine() throws Exception {
        long before = System.currentTimeMillis();
        OptionalLong storageClock = writer().currentTimeMillis();
        if (DataSources.dialect(settings) == SqlDialect.MYSQL) {
            // The database server's clock; a test database runs nearby.
            assertTrue(Math.abs(storageClock.orElseThrow() - before) < 60_000, storageClock + ", local " + before);
        } else {
            assertEquals(OptionalLong.empty(), storageClock);
        }
    }
}
