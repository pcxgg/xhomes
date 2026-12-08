package sh.pcx.xhomes.common.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.service.DataService;
import sh.pcx.xhomes.common.service.PendingJournal;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.SqlDataStorage;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * Test kit: what the {@link DataService} promises for every write a plugin adds, checked against a
 * real SQLite storage behind an {@link OutageStorage}. A plugin extends this once per kind of
 * write and says how to make change {@code n} ({@link #change}), whether the cache has it
 * ({@link #cached}) and how often the database holds it ({@link #stored}).
 *
 * <p>The contract: a change is in the cache at once and in the database after the storage
 * thread's next round; a change the database refuses stays queued, served from the cache, and is
 * written after the retry interval; a change queued when the server stops is written by
 * {@code close()}, or kept in the journal while the database is down and written once after the
 * restart; a damaged journal is reported and the service runs without it; a change made while the
 * database is read-only survives a cache refresh. When the plugin announces saved changes
 * ({@link #announces()}), each is announced exactly once, across restarts.
 *
 * <p>The storage thread runs only when a test calls {@link #round()}; the clock moves only when it
 * calls {@link #advance}.
 */
public abstract class DataServiceContract {

    @TempDir
    protected Path folder;

    protected final AtomicLong clock = new AtomicLong(1_000_000);
    protected final ManualExecutor storageThread = new ManualExecutor();
    protected OutageStorage outage;
    private final List<DataService> started = new ArrayList<>();
    private DataStorage checker;

    /** Makes change number {@code n} through the service, the way the plugin's code does. */
    protected abstract void change(DataService service, int n);

    /** Whether the service's cache holds change {@code n}. */
    protected abstract boolean cached(DataService service, int n);

    /** How many times {@code storage} holds change {@code n}: 1 once it is written, never more. */
    protected abstract int stored(DataStorage storage, int n) throws StorageException;

    /**
     * Whether the plugin announces saved changes; if so, {@link #onSaved} reports change
     * {@code n} each time the service announces it.
     */
    protected boolean announces() {
        return false;
    }

    /** Subscribes to the service's announcements of saved changes; see {@link #announces()}. */
    protected void onSaved(DataService service, IntConsumer saved) {
        throw new UnsupportedOperationException("announces() is true but onSaved is not overridden");
    }

    /** The real storage, uninitialised; by default SQLite in {@link #folder}. */
    protected DataStorage newStorage() {
        return new SqlDataStorage(TestDatabases.sqlite(), folder, false, line -> { }, "contract");
    }

    /** The plugin's service on {@code storage}; by default the template's options. */
    protected DataService newService(DataStorage storage, RecordingLog log, PendingJournal journal) {
        return new DataService(storage, storageThread, clock::get, log,
                new DataService.Options(false, 30_000, 10_000), journal);
    }

    @BeforeEach
    void openServiceContract() {
        outage = OutageStorage.wrap(newStorage());
    }

    @AfterEach
    void closeServiceContract() {
        for (DataService service : started) {
            service.close();
        }
        if (checker != null) {
            checker.close();
        }
    }

    protected PendingJournal journal() {
        return new PendingJournal(folder.resolve(PendingJournal.FILE_NAME), clock::get);
    }

    /** A started service with a journal, its first round run. */
    protected DataService start(RecordingLog log) {
        DataService service = newService(outage.storage(), log, journal());
        started.add(service);
        service.start();
        round();
        return service;
    }

    /** Closes a service started by {@link #start}, as the plugin does on disable. */
    protected void stop(DataService service) {
        started.remove(service);
        service.close();
    }

    /** One round of the storage thread. */
    protected void round() {
        storageThread.runAll();
    }

    protected void advance(long millis) {
        clock.addAndGet(millis);
    }

    /** How often the database holds change {@code n}, read through a storage of its own. */
    protected int storedNow(int n) throws StorageException {
        if (checker == null) {
            checker = newStorage();
            checker.init();
        }
        return stored(checker, n);
    }

    @Test
    public void aChangeIsCachedAtOnceAndStoredAfterTheNextRound() throws Exception {
        DataService service = start(new RecordingLog());

        change(service, 1);
        assertTrue(cached(service, 1), "in the cache at once");
        assertEquals(1, service.status().pendingWrites());
        assertEquals(0, storedNow(1), "not before the storage thread ran");

        round();
        assertEquals(0, service.status().pendingWrites());
        assertEquals(1, storedNow(1));
    }

    @Test
    public void aChangeTheDatabaseRefusesStaysQueuedAndIsWrittenAfterTheRetryInterval() throws Exception {
        DataService service = start(new RecordingLog());
        outage.down = true;

        change(service, 1);
        round();
        assertEquals(1, service.status().pendingWrites());
        assertFalse(service.status().healthy());
        assertTrue(cached(service, 1), "the cache keeps serving the change");

        outage.down = false;
        service.maintenance();
        assertEquals(1, service.status().pendingWrites(), "not before the retry interval");

        advance(10_000);
        service.maintenance();
        assertEquals(0, service.status().pendingWrites());
        assertTrue(service.status().healthy());
        assertEquals(1, storedNow(1));
    }

    @Test
    public void changesQueuedAtShutdownAreWrittenByClose() throws Exception {
        DataService service = start(new RecordingLog());
        change(service, 1);
        change(service, 2);

        stop(service);

        assertEquals(1, storedNow(1));
        assertEquals(1, storedNow(2));
        assertFalse(Files.exists(journal().file()), "nothing was left to keep");
    }

    @Test
    public void aRestartDuringAnOutageKeepsTheChangesAndWritesEachOnceTheDatabaseIsBack() throws Exception {
        outage.down = true;
        RecordingLog firstRun = new RecordingLog();
        DataService before = start(firstRun);
        change(before, 1);
        change(before, 2);
        stop(before);
        assertTrue(firstRun.has("WARN 2 change(s)"), firstRun.toString());
        assertTrue(Files.exists(journal().file()), "kept for the next start");

        RecordingLog secondRun = new RecordingLog();
        DataService after = start(secondRun);
        assertTrue(secondRun.lines.stream().anyMatch(line -> line.contains("read back from")), secondRun.toString());
        assertTrue(cached(after, 1) && cached(after, 2), "the cache has the changes before the database");
        assertEquals(2, after.status().pendingWrites());

        outage.down = false;
        advance(10_000);
        after.maintenance();
        assertEquals(0, after.status().pendingWrites());
        assertEquals(1, storedNow(1));
        assertEquals(1, storedNow(2));
        assertFalse(Files.exists(journal().file()), "deleted once the queue is empty");

        stop(after);
        DataService third = start(new RecordingLog());
        assertEquals(0, third.status().pendingWrites(), "not replayed a second time");
    }

    @Test
    public void aDamagedJournalIsReportedAndTheServiceStartsWithoutIt() throws Exception {
        Files.writeString(journal().file(), "garbage");
        RecordingLog log = new RecordingLog();

        DataService service = start(log);

        assertTrue(log.has("ERROR " + PendingJournal.FILE_NAME + " cannot be read"), log.toString());
        assertTrue(service.status().loaded(), "the service runs on");
        assertEquals(0, service.status().pendingWrites());
    }

    @Test
    public void aChangeMadeWhileTheDatabaseIsReadOnlySurvivesARefresh() {
        DataService service = start(new RecordingLog());
        outage.writesDown = true;

        change(service, 1);
        round();
        advance(30_000);
        service.maintenance();

        assertEquals(1, service.status().pendingWrites());
        assertTrue(cached(service, 1), "the queued change wins over the database");
    }

    @Test
    public void eachSavedChangeIsAnnouncedOnceEvenAcrossARestartDuringAnOutage() {
        Assumptions.assumeTrue(announces(), "the plugin announces no saved changes");
        List<Integer> announced = new CopyOnWriteArrayList<>();

        DataService first = newService(outage.storage(), new RecordingLog(), journal());
        onSaved(first, announced::add);
        started.add(first);
        first.start();
        round();
        change(first, 1);
        round();
        assertEquals(List.of(1), announced, "announced when saved");

        outage.down = true;
        change(first, 2);
        round();
        stop(first);
        assertEquals(List.of(1), announced, "nothing is known of change 2 yet");

        outage.down = false;
        DataService second = newService(outage.storage(), new RecordingLog(), journal());
        onSaved(second, announced::add);
        started.add(second);
        second.start();
        round();
        stop(second);

        DataService third = newService(outage.storage(), new RecordingLog(), journal());
        onSaved(third, announced::add);
        started.add(third);
        third.start();
        round();

        assertEquals(List.of(1, 2), announced, "each change once");
    }
}
