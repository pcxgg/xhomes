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
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.service.DataService.SavedChange;
import sh.pcx.xhomes.common.service.DataService.SetOutcome;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;

/** The cache and write queue, against an in-memory storage that can be switched off. */
class DataServiceTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    /**
     * A storage whose rows live in a map and follow the contract of the real one; {@code down}
     * makes every call fail. Its clock is the test's plus {@code ahead}.
     */
    final class FakeStorage implements DataStorage {
        final Map<UUID, Map<String, Home>> rows = new LinkedHashMap<>();
        boolean down;
        boolean writesDown;
        long ahead;

        private void check() throws StorageException {
            if (down) {
                throw new StorageException("database down");
            }
        }

        void put(Home home) {
            rows.computeIfAbsent(home.owner(), owner -> new java.util.TreeMap<>()).put(home.name(), home);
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
        public List<Home> loadHomes() throws StorageException {
            check();
            List<Home> all = new ArrayList<>();
            rows.values().forEach(homes -> all.addAll(homes.values()));
            return all;
        }

        @Override
        public List<Home> loadHomes(UUID owner) throws StorageException {
            check();
            return List.copyOf(rows.getOrDefault(owner, Map.of()).values());
        }

        @Override
        public List<Home> setHome(Home home, int limit) throws StorageException {
            check();
            if (writesDown) {
                throw new StorageException("read-only database");
            }
            Map<String, Home> homes = rows.computeIfAbsent(home.owner(), owner -> new java.util.TreeMap<>());
            Home old = homes.get(home.name());
            if (old != null) {
                if (old.updatedAt() <= home.updatedAt()) {
                    homes.put(home.name(), old.movedTo(home));
                }
            } else if (HomeLimits.allowsAnother(limit, homes.size())) {
                homes.put(home.name(), home);
            }
            return loadHomes(home.owner());
        }

        @Override
        public List<Home> deleteHome(UUID owner, String name, long at) throws StorageException {
            check();
            if (writesDown) {
                throw new StorageException("read-only database");
            }
            Map<String, Home> homes = rows.getOrDefault(owner, new java.util.TreeMap<>());
            Home old = homes.get(name);
            if (old != null && old.updatedAt() <= at) {
                homes.remove(name);
            }
            return loadHomes(owner);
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

    private Home home(UUID owner, String name) {
        return Home.create(owner, name, "world", 1, 64, 1, 0, 0, clock.get());
    }

    private static List<String> names(List<Home> homes) {
        return homes.stream().map(Home::name).toList();
    }

    private List<String> stored(UUID owner) {
        return List.copyOf(storage.rows.getOrDefault(owner, Map.of()).keySet());
    }

    @Test
    void theCacheIsLoadedFromTheDatabaseOnTheFirstRound() {
        storage.put(home(ALICE, "base"));
        service.start();
        runStorageThread();

        assertTrue(service.status().loaded());
        assertEquals(List.of("base"), names(service.homes(ALICE)));
        assertEquals(1, service.status().cached());
        assertTrue(service.home(ALICE, "base").isPresent());
        assertTrue(service.home(ALICE, "other").isEmpty());
        assertEquals(List.of(), service.homes(BOB));
    }

    @Test
    void aHomeIsInTheCacheAtOnceAndInTheDatabaseAfterTheNextRound() {
        service.start();
        runStorageThread();

        DataService.HomeSet set = service.setHome(home(ALICE, "base"), 3);
        assertEquals(SetOutcome.CREATED, set.cached());
        assertEquals(List.of("base"), names(service.homes(ALICE)));
        assertEquals(1, service.status().pendingWrites());
        assertFalse(set.stored().isDone(), "decided by the database");

        runStorageThread();
        assertEquals(0, service.status().pendingWrites());
        assertEquals(List.of("base"), stored(ALICE));
        assertEquals(Optional.of(SetOutcome.CREATED), set.stored().join());
    }

    @Test
    void homesAreKeptSortedAndSettingOneAgainMovesIt() {
        service.start();
        runStorageThread();
        service.setHome(home(ALICE, "mine"), 3);
        service.setHome(home(ALICE, "base"), 3);
        clock.addAndGet(5_000);

        DataService.HomeSet moved = service.setHome(Home.create(ALICE, "mine", "nether", 9, 9, 9, 0, 0, clock.get()), 3);
        runStorageThread();

        assertEquals(SetOutcome.MOVED, moved.cached());
        assertEquals(Optional.of(SetOutcome.MOVED), moved.stored().join());
        assertEquals(List.of("base", "mine"), names(service.homes(ALICE)));
        assertEquals("nether", service.home(ALICE, "mine").orElseThrow().world());
        assertEquals("nether", storage.rows.get(ALICE).get("mine").world());
    }

    @Test
    void aHomeOverTheLimitTheCacheKnowsIsRefusedAtOnceAndNothingIsQueued() {
        service.start();
        runStorageThread();
        service.setHome(home(ALICE, "a"), 1);

        DataService.HomeSet refused = service.setHome(home(ALICE, "b"), 1);

        assertEquals(SetOutcome.LIMIT_REACHED, refused.cached());
        assertEquals(Optional.of(SetOutcome.LIMIT_REACHED), refused.stored().join());
        assertEquals(1, service.status().pendingWrites(), "only the first home");
        assertEquals(SetOutcome.MOVED, service.setHome(home(ALICE, "a"), 1).cached(), "moving is not one more home");
        assertEquals(SetOutcome.CREATED, service.setHome(home(ALICE, "b"), HomeLimits.UNLIMITED).cached());
    }

    @Test
    void aHomeTheCacheAllowsButTheDatabaseRefusesIsTakenBackOutOfTheCache() {
        // Alice set her one home on another server sharing the database; this server's cache
        // does not hold it until its next refresh.
        service.start();
        runStorageThread();
        storage.put(home(ALICE, "elsewhere"));
        List<SavedChange> announced = new ArrayList<>();
        service.onChangeSaved(announced::add);

        DataService.HomeSet set = service.setHome(home(ALICE, "base"), 1);
        assertEquals(SetOutcome.CREATED, set.cached(), "the cache cannot know better");

        runStorageThread();
        assertEquals(Optional.of(SetOutcome.LIMIT_REACHED), set.stored().join(), "the database can");
        assertEquals(List.of("elsewhere"), names(service.homes(ALICE)), "and corrects the cache");
        assertEquals(List.of(), announced, "nothing was saved, so nothing is announced");
    }

    @Test
    void aDeletedHomeLeavesTheCacheAtOnceAndTheDatabaseAfterTheNextRound() {
        service.start();
        runStorageThread();
        service.setHome(home(ALICE, "base"), 3);
        runStorageThread();

        assertTrue(service.deleteHome(ALICE, "base", clock.get()));
        assertEquals(List.of(), service.homes(ALICE));
        assertEquals(0, service.status().cached());
        runStorageThread();

        assertEquals(List.of(), stored(ALICE));
        assertFalse(service.deleteHome(ALICE, "base", clock.get()), "no such home any more");
        assertEquals(0, service.status().pendingWrites(), "and nothing queued for it");
    }

    @Test
    void aHomeTheDatabaseCannotTakeIsAnsweredAsUnknown() {
        storage.down = true;
        service.start();
        runStorageThread();

        DataService.HomeSet set = service.setHome(home(ALICE, "base"), 3);
        assertEquals(Optional.empty(), set.stored().getNow(null), "answered at once while the database is failing");

        DataService.HomeSet beforeTheFailureWasKnown = new DataService(storage, executor, clock::get, PluginLog.NONE,
                new DataService.Options(false, 30_000, 10_000), PendingJournal.NONE).setHome(home(ALICE, "base"), 3);
        runStorageThread();
        assertEquals(Optional.empty(), beforeTheFailureWasKnown.stored().getNow(null),
                "answered when the first attempt fails");
        assertEquals(1, service.status().pendingWrites(), "the home itself stays queued");
    }

    @Test
    void writesStillQueuedAtShutdownLeaveTheirOutcomeUnknown() {
        storage.down = true;
        DataService.HomeSet set = service.setHome(home(ALICE, "base"), 3);

        service.close();

        assertEquals(Optional.empty(), set.stored().getNow(null));
    }

    @Test
    void aFailedWriteStaysQueuedAndIsRetriedAfterTheRetryInterval() {
        service.start();
        runStorageThread();
        storage.down = true;

        service.setHome(home(ALICE, "base"), 3);
        runStorageThread();
        assertEquals(1, service.status().pendingWrites());
        assertFalse(service.status().healthy());
        assertEquals(List.of("base"), names(service.homes(ALICE)), "the cache keeps serving the change");

        storage.down = false;
        service.maintenance();
        assertEquals(1, service.status().pendingWrites(), "not before the retry interval");

        clock.addAndGet(10_000);
        service.maintenance();
        assertEquals(0, service.status().pendingWrites());
        assertTrue(service.status().healthy());
        assertEquals(List.of("base"), stored(ALICE));
    }

    @Test
    void aRefreshDoesNotOverwriteAPlayerWithQueuedWrites() {
        service.start();
        runStorageThread();
        storage.writesDown = true;
        storage.put(home(BOB, "bobs"));

        service.setHome(home(ALICE, "base"), 3);
        clock.addAndGet(30_000);
        service.maintenance();

        assertEquals(1, service.status().pendingWrites());
        assertEquals(List.of("base"), names(service.homes(ALICE)), "the queued change wins over the database");
        assertEquals(List.of("bobs"), names(service.homes(BOB)), "everyone else is refreshed");
    }

    @Test
    void aRefreshDropsHomesThatWereDeletedOnAnotherServer() {
        storage.put(home(ALICE, "a"));
        storage.put(home(ALICE, "b"));
        storage.put(home(BOB, "only"));
        service.start();
        runStorageThread();

        storage.rows.get(ALICE).remove("a");
        storage.rows.remove(BOB);
        clock.addAndGet(30_000);
        service.maintenance();

        assertEquals(List.of("b"), names(service.homes(ALICE)));
        assertEquals(List.of(), service.homes(BOB));
    }

    @Test
    void homesTheDatabaseReturnsInAnyOrderAreCachedSortedByName() {
        Map<String, Home> unsorted = new LinkedHashMap<>();
        unsorted.put("mine", home(ALICE, "mine"));
        unsorted.put("base", home(ALICE, "base"));
        unsorted.put("farm", home(ALICE, "farm"));
        storage.rows.put(ALICE, unsorted);
        service.start();
        runStorageThread();

        assertEquals(List.of("base", "farm", "mine"), names(service.homes(ALICE)));
        assertEquals(3, service.status().cached());
    }

    @Test
    void writesQueuedAtShutdownAreWrittenByClose() {
        service.start();
        runStorageThread();
        service.setHome(home(ALICE, "base"), 3);

        service.close();

        assertEquals(List.of("base"), stored(ALICE));
    }

    @Test
    void aReadOnlyServiceRefusesWrites() {
        DataService readOnly = new DataService(storage, executor, clock::get, PluginLog.NONE,
                new DataService.Options(true, 30_000, 10_000), PendingJournal.NONE);
        assertThrows(IllegalStateException.class, () -> readOnly.setHome(home(ALICE, "base"), 3));
        assertThrows(IllegalStateException.class, () -> readOnly.deleteHome(ALICE, "base", 1));
    }

    @Test
    void writesQueuedWhileTheDatabaseIsDownAreJournalledAtTheNextRound() {
        storage.down = true;
        DataService journalled = journalled(new ArrayList<>());
        journalled.start();
        runStorageThread();

        journalled.setHome(home(ALICE, "base"), 3);
        assertFalse(Files.exists(journal().file()), "not before the storage thread's round");
        runStorageThread();

        assertEquals(1, journal().load().writes().size(), "on disk before any shutdown, so a crash keeps it");
    }

    @Test
    void aRestartDuringAnOutageReplaysTheJournalAndWritesItOnceTheDatabaseIsBack() {
        storage.put(home(ALICE, "old"));
        DataService before = journalled(new ArrayList<>());
        before.start();
        runStorageThread();
        storage.down = true;
        List<String> firstRun = new ArrayList<>();
        before = journalled(firstRun);
        before.start();
        runStorageThread();
        before.setHome(home(ALICE, "base"), 3);
        before.setHome(home(ALICE, "old"), 3);
        before.deleteHome(ALICE, "old", clock.get());
        before.close();
        assertTrue(firstRun.stream().anyMatch(line -> line.startsWith("WARN 3 change(s)")
                && line.contains("saved to " + PendingJournal.FILE_NAME)), String.valueOf(firstRun));
        assertTrue(Files.exists(journal().file()));

        List<String> secondRun = new ArrayList<>();
        DataService after = journalled(secondRun);
        after.start();
        assertTrue(secondRun.stream().anyMatch(line -> line.contains("read back from")), String.valueOf(secondRun));
        assertEquals(List.of("base"), names(after.homes(ALICE)), "the cache has the changes before the database");
        assertEquals(3, after.status().pendingWrites());

        storage.down = false;
        clock.addAndGet(10_000);
        runStorageThread();

        assertEquals(List.of("base"), stored(ALICE));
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

        journalled.setHome(home(ALICE, "base"), 3);
        runStorageThread();
        journalled.close();

        assertEquals(List.of("base"), stored(ALICE));
        assertFalse(Files.exists(journal().file()));
    }

    @Test
    void timesAreTakenFromTheDatabaseClockWhenThisServersClockDiffers() {
        storage.ahead = 90_000;
        service.start();
        runStorageThread();

        assertEquals(clock.get() + 90_000, service.now());
    }

    @Test
    void aClockDifferenceUnderASecondIsIgnored() {
        storage.ahead = 400;
        service.start();
        runStorageThread();

        assertEquals(clock.get(), service.now());
    }

    @Test
    void aHomeSavedAtOnceIsAnnouncedOnceAsCreatedAndNotLate() {
        List<SavedChange> announced = new ArrayList<>();
        service.onChangeSaved(announced::add);
        service.start();
        runStorageThread();

        service.setHome(home(ALICE, "base"), 3);
        runStorageThread();
        clock.addAndGet(60_000);
        runStorageThread();
        service.maintenance();

        assertEquals(1, announced.size());
        SavedChange.HomeSaved saved = (SavedChange.HomeSaved) announced.get(0);
        assertEquals("base", saved.home().name());
        assertTrue(saved.created());
        assertFalse(saved.late());
    }

    @Test
    void aMoveAndADeletionAreAnnouncedAsWhatTheyAre() {
        List<SavedChange> announced = new ArrayList<>();
        service.onChangeSaved(announced::add);
        service.start();
        runStorageThread();
        service.setHome(home(ALICE, "base"), 3);
        runStorageThread();
        clock.addAndGet(1_000);

        service.setHome(home(ALICE, "base"), 3);
        service.deleteHome(ALICE, "base", clock.get());
        runStorageThread();

        assertEquals(3, announced.size());
        assertFalse(((SavedChange.HomeSaved) announced.get(1)).created(), "a move");
        assertEquals(new SavedChange.HomeDeleted(ALICE, "base", false), announced.get(2));
    }

    @Test
    void aHomeSavedAfterAnOutageIsAnnouncedOnceWhenSaved() {
        List<SavedChange> announced = new ArrayList<>();
        service.onChangeSaved(announced::add);
        storage.down = true;
        service.start();
        runStorageThread();

        DataService.HomeSet set = service.setHome(home(ALICE, "base"), 3);
        runStorageThread();
        assertEquals(Optional.empty(), set.stored().getNow(null));
        assertEquals(List.of(), announced, "nothing is known yet");

        storage.down = false;
        clock.addAndGet(10_000);
        service.maintenance();
        clock.addAndGet(60_000);
        service.maintenance();

        assertEquals(1, announced.size(), "once, when saved");
        SavedChange.HomeSaved saved = (SavedChange.HomeSaved) announced.get(0);
        assertTrue(saved.created());
        assertTrue(saved.late());
        assertEquals(Optional.empty(), set.stored().join(), "the player's answer stays the first one");
    }

    @Test
    void aHomeSetDuringAnOutageThatTheDatabaseRefusesLaterIsLoggedAndLeavesTheCache() {
        List<String> log = new ArrayList<>();
        DataService journalled = journalled(log);
        List<SavedChange> announced = new ArrayList<>();
        journalled.onChangeSaved(announced::add);
        storage.down = true;
        journalled.start();
        runStorageThread();
        journalled.setHome(home(ALICE, "base"), 1);
        runStorageThread();

        // Meanwhile another server gave Alice her one home.
        storage.put(home(ALICE, "elsewhere"));
        storage.down = false;
        clock.addAndGet(10_000);
        journalled.maintenance();

        assertEquals(List.of("elsewhere"), names(journalled.homes(ALICE)));
        assertEquals(List.of(), announced);
        assertTrue(log.stream().anyMatch(line -> line.startsWith("WARN The home base of " + ALICE)
                && line.contains("was not saved")), String.valueOf(log));
    }

    @Test
    void aHomeFromTheJournalIsAnnouncedAfterTheRestartAndNeverAgain() {
        storage.down = true;
        DataService before = journalled(new ArrayList<>());
        before.start();
        runStorageThread();
        before.setHome(home(ALICE, "base"), 3);
        before.close();

        storage.down = false;
        List<SavedChange> announced = new ArrayList<>();
        DataService after = journalled(new ArrayList<>());
        after.onChangeSaved(saved -> {
            assertFalse(Files.exists(journal().file()), "the journal lets go of the home before it is announced");
            announced.add(saved);
        });
        after.start();
        runStorageThread();
        after.close();

        List<SavedChange> third = new ArrayList<>();
        DataService again = journalled(new ArrayList<>());
        again.onChangeSaved(third::add);
        again.start();
        runStorageThread();

        assertEquals(1, announced.size());
        SavedChange.HomeSaved saved = (SavedChange.HomeSaved) announced.get(0);
        assertTrue(saved.late());
        assertTrue(saved.created());
        assertEquals(List.of(), third, "not replayed a second time");
    }

    @Test
    void aListenerThatFailsIsLoggedAndTheQueueGoesOn() {
        List<String> log = new ArrayList<>();
        DataService journalled = journalled(log);
        journalled.onChangeSaved(saved -> {
            throw new IllegalStateException("boom");
        });
        journalled.start();
        runStorageThread();

        DataService.HomeSet alice = journalled.setHome(home(ALICE, "base"), 3);
        journalled.setHome(home(BOB, "base"), 3);
        runStorageThread();

        assertEquals(0, journalled.status().pendingWrites());
        assertEquals(Optional.of(SetOutcome.CREATED), alice.stored().join(), "the player is still answered");
        assertEquals(2, log.stream().filter(line -> line.startsWith("ERROR Could not announce")).count(),
                String.valueOf(log));
    }
}
