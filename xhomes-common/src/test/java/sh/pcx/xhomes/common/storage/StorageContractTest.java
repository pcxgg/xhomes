package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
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
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;

/** The behaviour every {@link DataStorage} backend must show; subclasses supply the database. */
abstract class StorageContractTest {

    static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @TempDir
    Path dataFolder;

    StorageSettings settings;
    final List<String> infos = new ArrayList<>();
    private final List<SqlDataStorage> opened = new ArrayList<>();

    /** Settings for an empty database (a unique table prefix on shared servers). */
    abstract StorageSettings settings();

    /** Drops what the test created. */
    abstract void cleanUp() throws Exception;

    @BeforeEach
    void setUp() {
        settings = settings();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (SqlDataStorage storage : opened) {
            storage.close();
        }
        cleanUp();
    }

    SqlDataStorage open(boolean readOnly) {
        SqlDataStorage storage = new SqlDataStorage(settings, dataFolder, readOnly, infos::add, "test");
        opened.add(storage);
        return storage;
    }

    SqlDataStorage writer() throws StorageException {
        SqlDataStorage storage = open(false);
        storage.init();
        return storage;
    }

    /** Runs {@code sql} on a fresh connection. */
    void execute(String... sql) throws StorageException, SQLException {
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection();
             Statement statement = connection.createStatement()) {
            for (String line : sql) {
                statement.execute(line);
            }
        }
    }

    int schemaVersion() throws StorageException, SQLException {
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-admin");
             Connection connection = source.getConnection()) {
            return Migrations.currentVersion(connection, settings.tablePrefix());
        }
    }

    /** Drops every table the plugin creates; for databases that outlive the test. */
    void dropAll() throws StorageException, SQLException {
        execute("DROP TABLE IF EXISTS " + settings.table("homes"),
                "DROP TABLE IF EXISTS " + settings.table("schema_version"));
    }

    @Test
    void anEmptyDatabaseIsMigratedToTheCurrentVersion() throws Exception {
        writer();
        assertEquals(Migrations.CURRENT_VERSION, schemaVersion());
        assertTrue(infos.stream().anyMatch(line -> line.contains("from version 0")), infos.toString());
    }

    @Test
    void preparingTheDatabaseAgainChangesNothing() throws Exception {
        writer().close();
        infos.clear();
        writer();
        assertEquals(Migrations.CURRENT_VERSION, schemaVersion());
        assertEquals(List.of(), infos);
    }

    /**
     * Two servers starting at once on an empty shared database both run the migration. The one
     * that records a version second must take it as done, not fail on the duplicate key ("Cannot
     * prepare the database: Duplicate entry '1' for key 'PRIMARY'", found with two backends behind
     * a proxy).
     */
    @Test
    void twoServersPreparingAnEmptyDatabaseAtOnceBothStart() throws Exception {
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

    static Home home(UUID owner, String name, double x, long at) {
        return Home.create(owner, name, "world", x, 64, -8.5, 90f, -12.5f, at);
    }

    static List<String> names(List<Home> homes) {
        return homes.stream().map(Home::name).toList();
    }

    @Test
    void aHomeIsStoredWithItsPlaceAndComesBackSortedByName() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "mine", 10.5, 1000), 3);
        List<Home> stored = storage.setHome(home(ALICE, "base", 20.25, 2000), 3);

        assertEquals(List.of(home(ALICE, "base", 20.25, 2000), home(ALICE, "mine", 10.5, 1000)), stored);
        assertEquals(stored, storage.loadHomes(ALICE));
        assertEquals(List.of(), storage.loadHomes(BOB));
    }

    @Test
    void settingAHomeAgainMovesItAndKeepsWhenItWasCreated() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 1000), 1);

        List<Home> stored = storage.setHome(home(ALICE, "base", 2, 5000), 1);

        assertEquals(1, stored.size());
        assertEquals(2, stored.get(0).x());
        assertEquals(1000, stored.get(0).createdAt());
        assertEquals(5000, stored.get(0).updatedAt());
        assertFalse(stored.get(0).isCreatedBy(5000), "a move, not a new home");
    }

    @Test
    void aNewHomeAtTheLimitIsRefusedButAnExistingOneCanStillBeMoved() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 2);
        storage.setHome(home(ALICE, "b", 1, 2000), 2);

        assertEquals(List.of("a", "b"), names(storage.setHome(home(ALICE, "c", 1, 3000), 2)), "refused");
        assertEquals(9, storage.setHome(home(ALICE, "a", 9, 4000), 2).get(0).x(), "moved at the limit");
        assertEquals(List.of("b"), names(storage.setHome(home(BOB, "b", 1, 3000), 2)), "limits are per player");
    }

    @Test
    void aLoweredLimitKeepsTheHomesThatAreThereAndNoLimitAllowsAnyNumber() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 5);
        storage.setHome(home(ALICE, "b", 1, 2000), 5);

        assertEquals(List.of("a", "b"), names(storage.setHome(home(ALICE, "c", 1, 3000), 1)));
        assertEquals(List.of("a", "b"), names(storage.setHome(home(ALICE, "c", 1, 3000), 0)));
        assertEquals(List.of("a", "b", "c"), names(storage.setHome(home(ALICE, "c", 1, 3000), HomeLimits.UNLIMITED)));
    }

    /**
     * Two servers on one database (two storage handles, each with its own storage thread) setting
     * a new home for the same player at the same moment: the limit holds, both writes answer,
     * and each answer is what the database then holds. Rounds alternate between a player without
     * homes (limit 1) and one with a home already (limit 2), because a database may lock the two
     * cases differently; the new names sort on either side of the existing one ("a" before "m",
     * "z" after), which on MySQL puts the two inserts in different index gaps.
     */
    @Test
    void twoServersSettingHomesAtOnceNeverTakeAPlayerPastTheLimit() throws Exception {
        SqlDataStorage first = writer();
        SqlDataStorage second = writer();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 40; round++) {
                UUID owner = new UUID(0x5eed, round);
                int limit = round % 2 == 0 ? 1 : 2;
                if (limit == 2) {
                    first.setHome(home(owner, "m", 0, 500), limit);
                }
                long at = 1000 + round;
                CyclicBarrier together = new CyclicBarrier(2);
                Future<List<Home>> fromFirst = threads.submit(() -> {
                    together.await(5, TimeUnit.SECONDS);
                    return first.setHome(home(owner, "a", 1, at), limit);
                });
                Future<List<Home>> fromSecond = threads.submit(() -> {
                    together.await(5, TimeUnit.SECONDS);
                    return second.setHome(home(owner, "z", 2, at), limit);
                });
                List<Home> answerA = fromFirst.get(30, TimeUnit.SECONDS);
                List<Home> answerB = fromSecond.get(30, TimeUnit.SECONDS);

                List<String> stored = names(first.loadHomes(owner));
                assertEquals(limit, stored.size(), "round " + round + ": " + stored);
                assertTrue(stored.contains("a") != stored.contains("z"), "round " + round + ": " + stored);
                assertTrue(answerA.size() <= limit && answerB.size() <= limit,
                        "round " + round + ": " + names(answerA) + " " + names(answerB));
                assertEquals(stored.contains("a"), names(answerA).contains("a"), "round " + round);
                assertEquals(stored.contains("z"), names(answerB).contains("z"), "round " + round);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void aRetriedSetChangesNothingAndStillCountsAsTheWriteThatCreatedTheHome() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 1000), 1);

        List<Home> stored = storage.setHome(home(ALICE, "base", 1, 1000), 1);

        assertEquals(List.of(home(ALICE, "base", 1, 1000)), stored);
        assertTrue(stored.get(0).isCreatedBy(1000));
    }

    @Test
    void aSetReplayedAfterANewerOneDoesNotUndoIt() throws Exception {
        // Queued during an outage on one server while another server moved the home.
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 1000), 1);
        storage.setHome(home(ALICE, "base", 7, 9000), 1);

        List<Home> stored = storage.setHome(home(ALICE, "base", 3, 5000), 1);

        assertEquals(7, stored.get(0).x());
        assertEquals(9000, stored.get(0).updatedAt());
    }

    @Test
    void aDeletedHomeIsGoneAndDeletingItAgainChangesNothing() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 3);
        storage.setHome(home(ALICE, "b", 1, 2000), 3);

        assertEquals(List.of("b"), names(storage.deleteHome(ALICE, "a", 3000)));
        assertEquals(List.of("b"), names(storage.deleteHome(ALICE, "a", 3000)));
        assertEquals(List.of("b"), names(storage.deleteHome(ALICE, "never-there", 3000)));
        assertEquals(List.of(), storage.deleteHome(ALICE, "b", 3000));
    }

    @Test
    void aDeleteReplayedAfterTheHomeWasSetAgainKeepsTheNewerHome() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 9000), 1);

        assertEquals(List.of("base"), names(storage.deleteHome(ALICE, "base", 5000)));
    }

    @Test
    void everyPlayersHomesAreLoadedTogether() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 3);
        storage.setHome(home(ALICE, "b", 1, 2000), 3);
        storage.setHome(home(BOB, "a", 1, 3000), 3);

        assertEquals(3, storage.loadHomes().size());
    }

    @Test
    void aSharedDatabaseReportsItsClockAndALocalFileLeavesItToThisMachine() throws Exception {
        long before = System.currentTimeMillis();
        OptionalLong storageClock = writer().currentTimeMillis();
        if (DataSources.dialect(settings) == SqlDialect.MYSQL) {
            // The database server's clock; a test database runs nearby.
            assertTrue(Math.abs(storageClock.orElseThrow() - before) < 60_000, storageClock + ", local " + before);
        } else {
            assertEquals(OptionalLong.empty(), storageClock);
        }
    }

    @Test
    void aReadOnlyClientWaitsUntilAWriterHasCreatedTheSchema() throws Exception {
        SqlDataStorage reader = open(true);
        assertThrows(SchemaNotReadyException.class, reader::init);

        writer().setHome(home(ALICE, "base", 1, 1000), 1);
        reader.init();
        assertEquals(List.of("base"), names(reader.loadHomes(ALICE)));
    }

    @Test
    void aSchemaFromANewerPluginIsRefused() throws Exception {
        writer().close();
        execute("INSERT INTO " + settings.table("schema_version") + " (version, applied_at) VALUES ("
                + (Migrations.CURRENT_VERSION + 1) + ", 0)");

        StorageException error = assertThrows(StorageException.class, () -> writer());
        assertTrue(error.getMessage().contains("newer"), error.getMessage());
    }

    @Test
    void aStepThatFailsIsNotRecordedAndRunsAgainNextTime() throws Exception {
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
}
