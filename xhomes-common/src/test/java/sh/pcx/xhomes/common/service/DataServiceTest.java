package sh.pcx.xhomes.common.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.model.PlayerRecord;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;

// TEMPLATE-SAMPLE: these tests drive the service through the sample feature's join write and
// PlayerRecord. Keep what they prove (the queue, retries, refresh, close, read-only, the stored
// outcome) and port them to your own writes.

/** The cache and write queue, against an in-memory storage that can be switched off. */
class DataServiceTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    /**
     * A storage whose rows live in a map; {@code down} makes every call fail. Its clock is the
     * test's plus {@code ahead}.
     */
    final class FakeStorage implements DataStorage {
        final Map<UUID, PlayerRecord> rows = new LinkedHashMap<>();
        boolean down;
        boolean writesDown;
        long ahead;

        private void check() throws StorageException {
            if (down) {
                throw new StorageException("database down");
            }
        }

        @Override
        public void init() throws StorageException {
            check();
        }

        @Override
        public OptionalLong currentTimeMillis() throws StorageException {
            check();
            return OptionalLong.of(clock.get() + ahead);
        }

        @Override
        public List<PlayerRecord> loadPlayers() throws StorageException {
            check();
            return new ArrayList<>(rows.values());
        }

        @Override
        public Optional<PlayerRecord> findPlayer(UUID uuid) throws StorageException {
            check();
            return Optional.ofNullable(rows.get(uuid));
        }

        @Override
        public Optional<PlayerRecord> findPlayer(String name) throws StorageException {
            check();
            return rows.values().stream().filter(r -> r.name().equalsIgnoreCase(name)).findFirst();
        }

        @Override
        public PlayerRecord recordJoin(UUID uuid, String name, long at) throws StorageException {
            check();
            if (writesDown) {
                throw new StorageException("read-only database");
            }
            PlayerRecord old = rows.get(uuid);
            if (old == null) {
                rows.put(uuid, PlayerRecord.firstJoin(uuid, name, at));
            } else if (old.lastSeen() < at) {
                rows.put(uuid, old.withJoin(name, at));
            }
            return rows.get(uuid);
        }

        @Override
        public void close() {
        }
    }

    private final AtomicLong clock = new AtomicLong(1_000_000);
    private final FakeStorage storage = new FakeStorage();
    private final List<Runnable> queued = new ArrayList<>();
    /** Runs storage-thread work only when the test says so. */
    private final Executor executor = queued::add;
    private final DataService service = new DataService(storage, executor, clock::get, PluginLog.NONE,
            new DataService.Options(false, 30_000, 10_000), PendingJournal.NONE);

    @TempDir
    Path folder;

    /** A service on the same storage that keeps its queue in a journal under {@link #folder}. */
    private DataService journalled(List<String> log) {
        return new DataService(storage, executor, clock::get, recording(log),
                new DataService.Options(false, 30_000, 10_000), journal());
    }

    private PendingJournal journal() {
        return new PendingJournal(folder.resolve(PendingJournal.FILE_NAME), clock::get);
    }

    private static PluginLog recording(List<String> lines) {
        return new PluginLog() {
            @Override
            public void info(String message) {
                lines.add("INFO " + message);
            }

            @Override
            public void warn(String message) {
                lines.add("WARN " + message);
            }

            @Override
            public void error(String message, Throwable error) {
                lines.add("ERROR " + message);
            }

            @Override
            public void debug(String message) {
            }
        };
    }

    private void runStorageThread() {
        while (!queued.isEmpty()) {
            queued.remove(0).run();
        }
    }

    @Test
    void theCacheIsLoadedFromTheDatabaseOnTheFirstRound() {
        storage.rows.put(ALICE, new PlayerRecord(ALICE, "Alice", 4, 1, 2));
        service.start();
        runStorageThread();

        assertTrue(service.status().loaded());
        assertEquals(4, service.player("alice").orElseThrow().joins());
    }

    @Test
    void aJoinIsInTheCacheAtOnceAndInTheDatabaseAfterTheNextRound() {
        service.start();
        runStorageThread();

        DataService.Join join = service.recordJoin(ALICE, "Alice", clock.get());
        assertEquals(1, join.cached().joins());
        assertEquals(1, service.status().pendingWrites());
        assertFalse(join.stored().isDone(), "decided by the database");

        runStorageThread();
        assertEquals(0, service.status().pendingWrites());
        assertEquals(1, storage.rows.get(ALICE).joins());
        assertEquals(1, join.stored().join().orElseThrow().joins());
    }

    @Test
    void aKnownPlayerTheCacheDoesNotHoldYetIsNotTakenForANewOne() {
        // Alice is in the database, but joins before the cache was loaded (or on a second
        // server sharing the database, before its next refresh).
        storage.rows.put(ALICE, new PlayerRecord(ALICE, "Alice", 4, 1, 2));

        DataService.Join join = service.recordJoin(ALICE, "Alice", clock.get());
        assertEquals(1, join.cached().joins(), "the cache cannot know better");

        service.start();
        runStorageThread();
        assertEquals(5, join.stored().join().orElseThrow().joins(), "the database can");
        assertEquals(5, service.player(ALICE).orElseThrow().joins(), "and corrects the cache");
    }

    @Test
    void aJoinTheDatabaseCannotTakeClaimsNothingAboutTheHistory() {
        storage.down = true;
        service.start();
        runStorageThread();

        DataService.Join join = service.recordJoin(ALICE, "Alice", clock.get());
        assertEquals(Optional.empty(), join.stored().getNow(null), "answered at once while the database is failing");

        DataService.Join beforeTheFailureWasKnown = new DataService(storage, executor, clock::get, PluginLog.NONE,
                new DataService.Options(false, 30_000, 10_000), PendingJournal.NONE)
                .recordJoin(ALICE, "Alice", clock.get());
        runStorageThread();
        assertEquals(Optional.empty(), beforeTheFailureWasKnown.stored().getNow(null),
                "answered when the first attempt fails");
        assertEquals(1, service.status().pendingWrites(), "the join itself stays queued");
    }

    @Test
    void writesStillQueuedAtShutdownLeaveTheirOutcomeUnknown() {
        storage.down = true;
        DataService.Join join = service.recordJoin(ALICE, "Alice", clock.get());

        service.close();

        assertEquals(Optional.empty(), join.stored().getNow(null));
    }

    @Test
    void aFailedWriteStaysQueuedAndIsRetriedAfterTheRetryInterval() {
        service.start();
        runStorageThread();
        storage.down = true;

        service.recordJoin(ALICE, "Alice", clock.get());
        runStorageThread();
        assertEquals(1, service.status().pendingWrites());
        assertFalse(service.status().healthy());
        assertEquals(1, service.player(ALICE).orElseThrow().joins(), "the cache keeps serving the change");

        storage.down = false;
        service.maintenance();
        assertEquals(1, service.status().pendingWrites(), "not before the retry interval");

        clock.addAndGet(10_000);
        service.maintenance();
        assertEquals(0, service.status().pendingWrites());
        assertTrue(service.status().healthy());
        assertEquals(1, storage.rows.get(ALICE).joins());
    }

    @Test
    void aRefreshDoesNotOverwriteAPlayerWithQueuedWrites() {
        service.start();
        runStorageThread();
        storage.writesDown = true;
        storage.rows.put(ALICE, new PlayerRecord(ALICE, "Alice", 0, 0, 0));

        service.recordJoin(ALICE, "Alice", clock.get());
        clock.addAndGet(30_000);
        service.maintenance();

        assertEquals(1, service.status().pendingWrites());
        assertEquals(1, service.player(ALICE).orElseThrow().joins(), "the queued change wins over the database");
    }

    @Test
    void writesQueuedAtShutdownAreWrittenByClose() {
        service.start();
        runStorageThread();
        service.recordJoin(ALICE, "Alice", clock.get());

        service.close();

        assertEquals(1, storage.rows.get(ALICE).joins());
    }

    @Test
    void anUnknownNameIsLookedUpInTheDatabase() {
        service.start();
        runStorageThread();
        storage.rows.put(ALICE, new PlayerRecord(ALICE, "Alice", 2, 1, 2));

        CompletableFuture<Optional<PlayerRecord>> future = service.findPlayer("ALICE");
        assertFalse(future.isDone(), "answered on the storage thread");
        runStorageThread();
        assertEquals(2, future.join().orElseThrow().joins());
    }

    @Test
    void aLookupWhileDisconnectedFailsInsteadOfHanging() {
        storage.down = true;
        service.start();
        runStorageThread();

        CompletableFuture<Optional<PlayerRecord>> future = service.findPlayer("Bob");
        runStorageThread();
        assertThrows(CompletionException.class, future::join);
    }

    @Test
    void aReadOnlyServiceRefusesWrites() {
        DataService readOnly = new DataService(storage, executor, clock::get, PluginLog.NONE,
                new DataService.Options(true, 30_000, 10_000), PendingJournal.NONE);
        assertThrows(IllegalStateException.class, () -> readOnly.recordJoin(ALICE, "Alice", 1));
    }

    @Test
    void namesAreCompletedFromTheCache() {
        service.start();
        runStorageThread();
        service.recordJoin(ALICE, "Alice", 1);
        service.recordJoin(UUID.randomUUID(), "albert", 1);
        service.recordJoin(UUID.randomUUID(), "Bob", 1);

        assertEquals(List.of("albert", "Alice"), service.namesStartingWith("AL", 10));
        assertEquals(List.of("albert"), service.namesStartingWith("al", 1));
    }

    @Test
    void writesQueuedWhileTheDatabaseIsDownAreJournalledAtTheNextRound() {
        storage.down = true;
        DataService journalled = journalled(new ArrayList<>());
        journalled.start();
        runStorageThread();

        journalled.recordJoin(ALICE, "Alice", clock.get());
        assertFalse(Files.exists(journal().file()), "not before the storage thread's round");
        runStorageThread();

        assertEquals(1, journal().load().writes().size(), "on disk before any shutdown, so a crash keeps it");
    }

    @Test
    void aRestartDuringAnOutageReplaysTheJournalAndWritesItOnceTheDatabaseIsBack() {
        storage.down = true;
        List<String> firstRun = new ArrayList<>();
        DataService before = journalled(firstRun);
        before.start();
        runStorageThread();
        before.recordJoin(ALICE, "Alice", clock.get());
        before.close();
        assertTrue(firstRun.stream().anyMatch(line -> line.startsWith("WARN 1 change(s)")
                && line.contains("saved to " + PendingJournal.FILE_NAME)), String.valueOf(firstRun));
        assertTrue(Files.exists(journal().file()));

        List<String> secondRun = new ArrayList<>();
        DataService after = journalled(secondRun);
        after.start();
        assertTrue(secondRun.stream().anyMatch(line -> line.contains("read back from")), String.valueOf(secondRun));
        assertEquals(1, after.player(ALICE).orElseThrow().joins(), "the cache has the join before the database");
        assertEquals(1, after.status().pendingWrites());

        storage.down = false;
        clock.addAndGet(10_000);
        runStorageThread();

        assertEquals(1, storage.rows.get(ALICE).joins());
        assertEquals(0, after.status().pendingWrites());
        assertFalse(Files.exists(journal().file()), "deleted once the queue is empty");
    }

    @Test
    void aDamagedJournalIsReportedAndTheServiceStartsWithoutIt() throws Exception {
        Files.writeString(journal().file(), "garbage");
        List<String> log = new ArrayList<>();
        DataService journalled = journalled(log);

        journalled.start();
        runStorageThread();

        assertTrue(log.stream().anyMatch(line -> line.startsWith("ERROR " + PendingJournal.FILE_NAME
                + " cannot be read")), String.valueOf(log));
        assertTrue(journalled.status().loaded(), "the service runs on");
        assertEquals(0, journalled.status().pendingWrites());
    }

    @Test
    void whenNothingIsStuckNoJournalIsWritten() {
        DataService journalled = journalled(new ArrayList<>());
        journalled.start();
        runStorageThread();

        journalled.recordJoin(ALICE, "Alice", clock.get());
        runStorageThread();
        journalled.close();

        assertEquals(1, storage.rows.get(ALICE).joins());
        assertFalse(Files.exists(journal().file()));
    }

    @Test
    void timesAreTakenFromTheDatabaseClockWhenThisServersClockDiffers() {
        storage.ahead = 90_000;
        service.start();
        runStorageThread();

        assertEquals(clock.get() + 90_000, service.now());

        service.recordJoin(ALICE, "Alice", service.now());
        runStorageThread();
        assertEquals(clock.get() + 90_000, storage.rows.get(ALICE).lastSeen(), "stamped on the database clock");
    }

    @Test
    void aClockDifferenceUnderASecondIsIgnored() {
        storage.ahead = 400;
        service.start();
        runStorageThread();

        assertEquals(clock.get(), service.now());
    }

    @Test
    void aServerWhoseClockIsBehindStillCountsAJoinAfterOneStampedByAServerAhead() {
        // Another server, its clock 90 seconds ahead of this one's, stamped Alice's first join
        // just now. With this server's own clock the next join would be "earlier" and not counted.
        storage.ahead = 90_000;
        storage.rows.put(ALICE, PlayerRecord.firstJoin(ALICE, "Alice", clock.get() + 90_000 - 5_000));
        service.start();
        runStorageThread();

        clock.addAndGet(1_000);
        long at = service.now();
        DataService.Join join = service.recordJoin(ALICE, "Alice", at);
        runStorageThread();

        PlayerRecord stored = join.stored().join().orElseThrow();
        assertEquals(2, stored.joins());
        assertFalse(stored.isFirstJoin(at));
    }

    @Test
    void aJoinSavedAtOnceIsAnnouncedOnceAsNotLate() {
        List<DataService.SavedJoin> announced = new ArrayList<>();
        service.onJoinSaved(announced::add);
        service.start();
        runStorageThread();

        service.recordJoin(ALICE, "Alice", clock.get());
        runStorageThread();
        clock.addAndGet(60_000);
        runStorageThread();
        service.maintenance();

        assertEquals(1, announced.size());
        assertTrue(announced.get(0).firstJoin());
        assertFalse(announced.get(0).late());
    }

    @Test
    void aJoinSavedAfterAnOutageIsAnnouncedOnceWhenSaved() {
        List<DataService.SavedJoin> announced = new ArrayList<>();
        service.onJoinSaved(announced::add);
        storage.down = true;
        service.start();
        runStorageThread();

        DataService.Join join = service.recordJoin(ALICE, "Alice", clock.get());
        runStorageThread();
        assertEquals(Optional.empty(), join.stored().getNow(null));
        assertEquals(List.of(), announced, "nothing is known yet");

        storage.down = false;
        clock.addAndGet(10_000);
        service.maintenance();
        clock.addAndGet(60_000);
        service.maintenance();

        assertEquals(1, announced.size(), "once, when saved");
        assertTrue(announced.get(0).firstJoin());
        assertTrue(announced.get(0).late());
        assertEquals(Optional.empty(), join.stored().join(), "the joining player's answer stays the first one");
    }

    @Test
    void aJoinFromTheJournalIsAnnouncedAfterTheRestartAndNeverAgain() {
        storage.down = true;
        DataService before = journalled(new ArrayList<>());
        before.start();
        runStorageThread();
        before.recordJoin(ALICE, "Alice", clock.get());
        before.close();

        storage.down = false;
        List<DataService.SavedJoin> announced = new ArrayList<>();
        DataService after = journalled(new ArrayList<>());
        after.onJoinSaved(saved -> {
            assertFalse(Files.exists(journal().file()), "the journal lets go of the join before it is announced");
            announced.add(saved);
        });
        after.start();
        runStorageThread();
        after.close();

        List<DataService.SavedJoin> third = new ArrayList<>();
        DataService again = journalled(new ArrayList<>());
        again.onJoinSaved(third::add);
        again.start();
        runStorageThread();

        assertEquals(1, announced.size());
        assertTrue(announced.get(0).late());
        assertTrue(announced.get(0).firstJoin());
        assertEquals(List.of(), third, "not replayed a second time");
    }

    @Test
    void aListenerThatFailsIsLoggedAndTheQueueGoesOn() {
        List<String> log = new ArrayList<>();
        DataService journalled = journalled(log);
        journalled.onJoinSaved(saved -> {
            throw new IllegalStateException("boom");
        });
        journalled.start();
        runStorageThread();

        DataService.Join alice = journalled.recordJoin(ALICE, "Alice", clock.get());
        journalled.recordJoin(UUID.randomUUID(), "Bob", clock.get());
        runStorageThread();

        assertEquals(0, journalled.status().pendingWrites());
        assertTrue(alice.stored().join().isPresent(), "the joining player is still answered");
        assertEquals(2, log.stream().filter(line -> line.startsWith("ERROR Could not announce")).count(),
                String.valueOf(log));
    }
}
