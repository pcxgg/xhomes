package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.testkit.TestDatabases;

/**
 * Opening a SQLite file that another connection holds locked waits for it, within the busy
 * timeout, instead of failing with SQLITE_BUSY: the switch to WAL, and a transaction that reads
 * before it writes.
 */
class SqliteLockingTest {

    @TempDir
    Path dataFolder;

    private final StorageSettings settings = TestDatabases.sqlite();

    private Connection other() throws Exception {
        Path file = dataFolder.resolve(settings.sqliteFile());
        Files.createDirectories(file.getParent());
        return DriverManager.getConnection("jdbc:sqlite:" + file);
    }

    @Test
    void theSwitchToWalWaitsForALockHeldElsewhere() throws Exception {
        try (Connection other = other(); Statement statement = other.createStatement()) {
            // A new file in rollback-journal mode, locked the way a second server's first
            // statements lock it.
            statement.execute("CREATE TABLE elsewhere (id INTEGER)");
            statement.execute("BEGIN EXCLUSIVE");
            statement.execute("INSERT INTO elsewhere VALUES (1)");
            CompletableFuture<HikariDataSource> opening = CompletableFuture.supplyAsync(() -> {
                try {
                    return DataSources.create(settings, dataFolder, "test-wal");
                } catch (StorageException e) {
                    throw new IllegalStateException(e);
                }
            });
            Thread.sleep(300);
            assertFalse(opening.isDone(), "opened while the file was locked");
            statement.execute("COMMIT");
            try (HikariDataSource source = opening.get(10, TimeUnit.SECONDS);
                 Connection connection = source.getConnection();
                 Statement query = connection.createStatement();
                 ResultSet mode = query.executeQuery("PRAGMA journal_mode")) {
                assertTrue(mode.next());
                assertEquals("wal", mode.getString(1));
            }
        }
    }

    @Test
    void aTransactionThatReadsBeforeItWritesWaitsForAnotherWriter() throws Exception {
        try (HikariDataSource source = DataSources.create(settings, dataFolder, "test-immediate")) {
            try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE counter (n INTEGER NOT NULL)");
                statement.execute("INSERT INTO counter VALUES (0)");
            }
            try (Connection other = other(); Statement elsewhere = other.createStatement()) {
                elsewhere.execute("BEGIN IMMEDIATE");
                elsewhere.execute("UPDATE counter SET n = n + 1");
                CompletableFuture<Integer> increment = CompletableFuture.supplyAsync(() -> {
                    try (Connection connection = source.getConnection()) {
                        connection.setAutoCommit(false);
                        int n;
                        try (Statement statement = connection.createStatement();
                             ResultSet row = statement.executeQuery("SELECT n FROM counter")) {
                            row.next();
                            n = row.getInt(1);
                        }
                        try (Statement statement = connection.createStatement()) {
                            statement.executeUpdate("UPDATE counter SET n = " + (n + 1));
                        }
                        connection.commit();
                        return n + 1;
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });
                Thread.sleep(300);
                elsewhere.execute("COMMIT");
                // It read after the other writer's commit, not a stale 0 it could not write on.
                assertEquals(2, increment.get(10, TimeUnit.SECONDS));
            }
        }
    }
}
