package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.model.PlayerRecord;

// TEMPLATE-SAMPLE: the join tests and dropAll() use the sample feature's players table. Keep the
// migration and read-only tests; replace the rest with the contract of your own operations.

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
        execute("DROP TABLE IF EXISTS " + settings.table("players"),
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

    @Test
    void aJoinCreatesThePlayerAndLaterJoinsCountUp() throws Exception {
        SqlDataStorage storage = writer();
        storage.recordJoin(ALICE, "Alice", 1000);
        storage.recordJoin(ALICE, "AliceRenamed", 5000);

        PlayerRecord alice = storage.findPlayer(ALICE).orElseThrow();
        assertEquals(new PlayerRecord(ALICE, "AliceRenamed", 2, 1000, 5000), alice);
    }

    @Test
    void aRetriedJoinIsNotCountedTwice() throws Exception {
        SqlDataStorage storage = writer();
        storage.recordJoin(ALICE, "Alice", 1000);
        storage.recordJoin(ALICE, "Alice", 1000);
        storage.recordJoin(ALICE, "Alice", 2000);
        storage.recordJoin(ALICE, "Alice", 2000);

        assertEquals(2, storage.findPlayer(ALICE).orElseThrow().joins());
    }

    @Test
    void aJoinReturnsTheRowAsStoredSoOnlyANewPlayerCountsOne() throws Exception {
        SqlDataStorage storage = writer();
        assertEquals(new PlayerRecord(ALICE, "Alice", 1, 1000, 1000), storage.recordJoin(ALICE, "Alice", 1000));
        assertEquals(1, storage.recordJoin(ALICE, "Alice", 1000).joins(), "a retry of the first join");
        assertEquals(2, storage.recordJoin(ALICE, "Alice", 2000).joins());
    }

    @Test
    void aJoinStampedBeforeTheStoredOneIsNotTakenForAFirstJoin() throws Exception {
        // A server whose clock is behind records a join of a player another server already has.
        SqlDataStorage storage = writer();
        storage.recordJoin(ALICE, "Alice", 5000);

        PlayerRecord stored = storage.recordJoin(ALICE, "Alice", 3000);

        assertFalse(stored.isFirstJoin(3000), "the row existed before this join");
        assertTrue(storage.recordJoin(BOB, "Bob", 3000).isFirstJoin(3000));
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
    void playersAreFoundByNameInAnyCaseAndAllAreLoaded() throws Exception {
        SqlDataStorage storage = writer();
        storage.recordJoin(ALICE, "Alice", 1000);
        storage.recordJoin(BOB, "Bob", 2000);

        assertEquals(ALICE, storage.findPlayer("aLICE").orElseThrow().uuid());
        assertTrue(storage.findPlayer("Carol").isEmpty());
        assertEquals(2, storage.loadPlayers().size());
    }

    @Test
    void aReadOnlyClientWaitsUntilAWriterHasCreatedTheSchema() throws Exception {
        SqlDataStorage reader = open(true);
        assertThrows(SchemaNotReadyException.class, reader::init);

        writer().recordJoin(ALICE, "Alice", 1000);
        reader.init();
        assertEquals("Alice", reader.findPlayer(ALICE).orElseThrow().name());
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
