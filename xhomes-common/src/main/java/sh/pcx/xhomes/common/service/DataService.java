package sh.pcx.xhomes.common.service;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.SchemaNotReadyException;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * The plugin's data in memory, in front of a {@link DataStorage}. Game code reads and writes
 * the cache and never waits for the database; this class keeps the database in step.
 *
 * <h2>Threading</h2>
 * Reads ({@link #homes}, {@link #home}) and writes ({@link #setHome}, {@link #deleteHome}) only
 * touch memory and may be called from any thread, including the main and region threads. All
 * database work happens on the single storage thread behind {@code executor}, in
 * {@link #maintenance()} (scheduled about once a second).
 *
 * <h2>Never losing a write</h2>
 * A write changes the cache at once and is queued as a {@link PendingWrite}. The queue is
 * written in order; a write that fails stays queued and is retried every
 * {@code retryIntervalMs} while the cache keeps serving the new value. What is still queued at
 * shutdown is written one last time by {@link #close()}.
 *
 * <p>While the database is failing, the queue is also kept in a {@link PendingJournal} on disk
 * (rewritten after each maintenance round that changed it), and whatever {@link #close()} cannot
 * write goes there too. {@link #start()} replays the journal into the queue and the cache, so a
 * restart during an outage loses nothing; the file is deleted once the queue is empty again.
 *
 * <h2>One clock for every server</h2>
 * {@link #now()} is the storage clock: this machine's clock plus the offset to the database's
 * clock, measured on every connect and refresh (see {@link DataStorage#currentTimeMillis()}).
 * On MySQL every server shares it, so a home stamped by one server is never "in the future"
 * for another whose own clock is behind. Until the first measurement, and on
 * SQLite (which has no clock of its own), it is this machine's clock. Offsets under a second are ignored so that network
 * latency does not make it wobble.
 *
 * <h2>The limit is the database's to decide</h2>
 * How many homes a player has is history, and only the database knows it for certain: the
 * cache may not hold a home yet that another server sharing the database has just added.
 * {@link #setHome} therefore refuses at once only what the cache already knows is over the
 * limit, and lets the database check the rest ({@link HomeSet#stored()}).
 */
public final class DataService {

    /**
     * @param readOnly          never write (a proxy)
     * @param refreshIntervalMs how often the cache is re-read from the database
     * @param retryIntervalMs   pause between attempts while the database is failing
     */
    public record Options(boolean readOnly, long refreshIntervalMs, long retryIntervalMs) {
    }

    /**
     * A snapshot for {@code /<command> info}.
     *
     * @param connected     the database was reached since the last failure
     * @param loaded        the cache was filled from the database at least once
     * @param healthy       the last database operation succeeded
     * @param pendingWrites writes not yet in the database
     * @param cached        homes in the cache
     * @param lastError     the last failure, null when healthy
     */
    public record Status(boolean connected, boolean loaded, boolean healthy, int pendingWrites, int cached,
                         String lastError) {
    }

    /** What became of a home that was set. */
    public enum SetOutcome {
        /** The player did not have a home of that name; they have one more now. */
        CREATED,
        /** The player's home of that name is at the new place. */
        MOVED,
        /** Refused: the player has as many homes as their limit allows. Nothing changed. */
        LIMIT_REACHED
    }

    /**
     * A home that was set, as the cache saw it at once and as the database saw it once written.
     *
     * @param cached what the cache made of it. {@link SetOutcome#LIMIT_REACHED} is final: nothing
     *               was changed or queued. Otherwise the home is in the cache and shown at once.
     * @param stored completes on the storage thread with what the database made of it, which
     *               counts: it may refuse a home the cache allowed, because another server gave
     *               the player homes this cache has not read yet (the cache is corrected then).
     *               Empty when the database could not take the write at the time (it is failing,
     *               or the plugin shut down first); the write stays queued and is saved later,
     *               and {@link #onChangeSaved} hears of it then.
     */
    public record HomeSet(SetOutcome cached, CompletableFuture<Optional<SetOutcome>> stored) {
    }

    /**
     * A change the database has taken. Every change is reported exactly once through
     * {@link #onChangeSaved}, whether it was saved at once, after an outage, or after a restart
     * from the journal; announce changes (an event, a webhook) from here, not from
     * {@link HomeSet#stored()}, which only answers the player while they wait.
     */
    public sealed interface SavedChange {

        /**
         * A home was set.
         *
         * @param home    the home as the database holds it
         * @param created the write created it (see {@link Home#isCreatedBy}); false for a move
         * @param late    the write could not be saved at the time (an outage, or a restart in
         *                between); the player may have left
         */
        record HomeSaved(Home home, boolean created, boolean late) implements SavedChange {
        }

        /**
         * A home was deleted.
         *
         * @param late as for {@link HomeSaved}
         */
        record HomeDeleted(UUID owner, String name, boolean late) implements SavedChange {
        }
    }

    private final DataStorage storage;
    private final Executor executor;
    private final LongSupplier clock;
    private final PluginLog log;
    private final Options options;
    private final PendingJournal journal;

    /** Each player's homes, sorted by name; the lists are immutable. A player without homes has no entry. */
    private final Map<UUID, List<Home>> homes = new ConcurrentHashMap<>();
    /** Guards {@link #pending} and every cache change that must stay consistent with it. */
    private final Object lock = new Object();
    private final Deque<PendingWrite> pending = new ArrayDeque<>();
    /** The queue changed since the journal was last written and the journal should follow. Under the lock. */
    private boolean journalDirty;
    /** The journal file holds writes. Under the lock. */
    private boolean journalOnDisk;

    private volatile boolean connected;
    private volatile boolean loaded;
    private volatile boolean healthy;
    private volatile boolean closed;
    private volatile String lastError;
    /** Database clock minus this machine's clock, in milliseconds; 0 when under a second. */
    private volatile long clockOffset;
    private volatile Consumer<SavedChange> changeSaved = saved -> { };
    // Storage-thread state.
    private long lastConnectAttemptAt = Long.MIN_VALUE / 2;
    private long lastFlushFailureAt = Long.MIN_VALUE / 2;
    private long lastRefreshAttemptAt = Long.MIN_VALUE / 2;
    private String lastLoggedError;

    /**
     * @param executor serial executor of the storage thread
     * @param clock    epoch milliseconds
     * @param journal  where stuck writes survive a restart; {@link PendingJournal#NONE} for none
     *                 (always none when {@code options.readOnly()})
     */
    public DataService(DataStorage storage, Executor executor, LongSupplier clock, PluginLog log, Options options,
                       PendingJournal journal) {
        this.storage = storage;
        this.executor = executor;
        this.clock = clock;
        this.log = log;
        this.options = options;
        this.journal = options.readOnly() ? PendingJournal.NONE : journal;
    }

    /**
     * Who hears of every change once the database has it; see {@link SavedChange}. Called on the
     * storage thread, after the journal no longer holds the change, so a change is reported once
     * and never again after a restart. Set it before {@link #start()}. An exception it throws is
     * logged.
     */
    public void onChangeSaved(Consumer<SavedChange> listener) {
        this.changeSaved = listener;
    }

    /**
     * Replays the journal of the last run into the queue and the cache, then starts the first
     * connection attempt. Call once, before the first write. Any thread.
     */
    public void start() {
        PendingJournal.Loaded loaded = journal.load();
        if (loaded.problem() != null) {
            log.error(loaded.problem(), null);
        }
        if (!loaded.writes().isEmpty()) {
            synchronized (lock) {
                for (PendingWrite write : loaded.writes()) {
                    pending.add(write);
                    restore(write);
                }
                journalOnDisk = true;
            }
            log.warn(loaded.writes().size() + " change(s) from the last run had not reached the database; they "
                    + "were read back from " + PendingJournal.FILE_NAME + " and are written once it is reachable.");
        }
        wake();
    }

    /**
     * Puts a journalled write back into the cache, as {@link #setHome} or {@link #deleteHome} did
     * when it was made. Under the lock.
     */
    private void restore(PendingWrite write) {
        // Nobody waits for a write from the last run; it is announced as late when saved.
        write.stored().complete(Optional.empty());
        switch (write) {
            case PendingWrite.SetHome set -> homes.put(set.player(), with(homes(set.player()), set.home()));
            case PendingWrite.DeleteHome delete -> put(delete.player(), without(homes(delete.player()), delete.name()));
        }
    }

    /**
     * Epoch milliseconds on the storage clock, the clock every record is stamped and compared with
     * (see the class comment). Any thread.
     */
    public long now() {
        return clock.getAsLong() + clockOffset;
    }

    // ------------------------------------------------------------------ reads (any thread)

    /** The cached homes of {@code owner}, sorted by name; empty when they have none. Never blocks. */
    public List<Home> homes(UUID owner) {
        List<Home> cached = homes.get(owner);
        return cached == null ? List.of() : cached;
    }

    /** The cached home of {@code owner} called {@code name} (lower case). Never blocks. */
    public Optional<Home> home(UUID owner, String name) {
        for (Home home : homes(owner)) {
            if (home.name().equals(name)) {
                return Optional.of(home);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ writes (any thread)

    /**
     * Sets {@code home} for its owner, who may have {@code limit} homes
     * ({@link HomeLimits#UNLIMITED} for no limit): moves their home of that name, or creates it.
     * The cache changes at once; the database follows and has the last word on the limit, see
     * {@link HomeSet}. Any thread.
     */
    public HomeSet setHome(Home home, int limit) {
        requireWritable();
        SetOutcome cached;
        CompletableFuture<Optional<List<Home>>> stored = new CompletableFuture<>();
        synchronized (lock) {
            List<Home> before = homes(home.owner());
            boolean present = before.stream().anyMatch(other -> other.name().equals(home.name()));
            if (!present && !HomeLimits.allowsAnother(limit, before.size())) {
                return new HomeSet(SetOutcome.LIMIT_REACHED,
                        CompletableFuture.completedFuture(Optional.of(SetOutcome.LIMIT_REACHED)));
            }
            cached = present ? SetOutcome.MOVED : SetOutcome.CREATED;
            homes.put(home.owner(), with(before, home));
            enqueue(new PendingWrite.SetHome(home, limit, stored));
        }
        if (lastError != null) {
            // The database is failing: do not keep the caller waiting until it is back.
            stored.complete(Optional.empty());
        }
        wake();
        return new HomeSet(cached, stored.thenApply(rows -> rows.map(homes -> outcome(home, homes))));
    }

    /**
     * Deletes the home of {@code owner} called {@code name} (lower case), at {@code at} on the
     * storage clock. The cache changes at once; the database follows. Any thread.
     *
     * @return false when the cache holds no such home; nothing is changed or queued then
     */
    public boolean deleteHome(UUID owner, String name, long at) {
        requireWritable();
        CompletableFuture<Optional<List<Home>>> stored = new CompletableFuture<>();
        synchronized (lock) {
            List<Home> before = homes(owner);
            List<Home> after = without(before, name);
            if (after.size() == before.size()) {
                return false;
            }
            put(owner, after);
            enqueue(new PendingWrite.DeleteHome(owner, name, at, stored));
        }
        if (lastError != null) {
            stored.complete(Optional.empty());
        }
        wake();
        return true;
    }

    /** What the database made of setting {@code home}, from the owner's homes after the write. */
    private static SetOutcome outcome(Home home, List<Home> stored) {
        for (Home row : stored) {
            if (row.name().equals(home.name())) {
                return row.isCreatedBy(home.updatedAt()) ? SetOutcome.CREATED : SetOutcome.MOVED;
            }
        }
        return SetOutcome.LIMIT_REACHED;
    }

    /** {@code list} with {@code home} in place of the home of the same name, sorted by name. */
    private static List<Home> with(List<Home> list, Home home) {
        List<Home> out = new ArrayList<>(list.size() + 1);
        Home placed = home;
        for (Home other : list) {
            if (other.name().equals(home.name())) {
                placed = other.movedTo(home);
            } else {
                out.add(other);
            }
        }
        out.add(placed);
        out.sort((a, b) -> a.name().compareTo(b.name()));
        return List.copyOf(out);
    }

    /** {@code list} without the home called {@code name}. */
    private static List<Home> without(List<Home> list, String name) {
        return list.stream().filter(home -> !home.name().equals(name)).toList();
    }

    /** Caches the homes of {@code owner}; a player without homes has no entry. */
    private void put(UUID owner, List<Home> list) {
        if (list.isEmpty()) {
            homes.remove(owner);
        } else {
            homes.put(owner, List.copyOf(list));
        }
    }

    // ------------------------------------------------------------------ storage thread

    /**
     * One round of housekeeping: (re)connect, write queued changes, refresh the cache. Cheap
     * when there is nothing to do. Storage thread only.
     */
    public void maintenance() {
        if (closed) {
            return;
        }
        try {
            long now = clock.getAsLong();
            if (!connected && now - lastConnectAttemptAt >= options.retryIntervalMs()) {
                lastConnectAttemptAt = now;
                connect();
            }
            if (connected) {
                if (hasPending() && now - lastFlushFailureAt >= options.retryIntervalMs()) {
                    List<Saved> saved = flush();
                    // The journal first: a change announced while still journalled would be
                    // announced again after a crash.
                    syncJournal();
                    announce(saved);
                }
                long interval = loaded ? options.refreshIntervalMs() : options.retryIntervalMs();
                if (now - lastRefreshAttemptAt >= interval) {
                    lastRefreshAttemptAt = now;
                    refresh();
                }
            }
            syncJournal();
        } catch (RuntimeException e) {
            log.error("Unexpected error in the database maintenance; it runs again in a second", e);
        }
    }

    private void connect() {
        try {
            storage.init();
            measureClock();
            connected = true;
            succeeded();
        } catch (SchemaNotReadyException e) {
            failed("The database is not ready: " + e.getMessage(), e);
        } catch (StorageException e) {
            failed(e.getMessage(), e);
        }
    }

    /**
     * A write the database took, with the homes it returned; announced after the journal is synced.
     *
     * @param late the write's maker had already been told "unknown" when it was saved
     */
    private record Saved(PendingWrite write, List<Home> rows, boolean late) {
    }

    /**
     * Writes the queue in order until it is empty or a write fails.
     *
     * @return the writes that were saved, to {@link #announce} once the journal no longer holds
     *         them: announcing first would announce them again after a crash in between
     */
    private List<Saved> flush() {
        List<Saved> saved = new ArrayList<>();
        while (true) {
            PendingWrite write;
            synchronized (lock) {
                write = pending.peek();
            }
            if (write == null) {
                lastFlushFailureAt = Long.MIN_VALUE / 2;
                return saved;
            }
            List<Home> rows;
            try {
                rows = write.apply(storage);
            } catch (StorageException e) {
                lastFlushFailureAt = clock.getAsLong();
                int size;
                synchronized (lock) {
                    size = pending.size();
                }
                failed("Could not save the " + write.describe() + " (" + size + " change(s) queued, kept in "
                        + "memory and retried every " + options.retryIntervalMs() / 1000 + "s): " + e.getMessage(), e);
                return saved;
            }
            synchronized (lock) {
                pending.poll();
                cacheUnlessQueued(write.player(), rows);
                if (journalOnDisk) {
                    journalDirty = true;
                }
            }
            succeeded();
            saved.add(new Saved(write, rows, write.stored().isDone()));
        }
    }

    /** Tells whoever waits that these writes are in the database. Storage thread, not under the lock. */
    private void announce(List<Saved> saved) {
        for (Saved done : saved) {
            SavedChange change = switch (done.write()) {
                case PendingWrite.SetHome set -> {
                    Home row = null;
                    for (Home candidate : done.rows()) {
                        if (candidate.name().equals(set.home().name())) {
                            row = candidate;
                        }
                    }
                    if (row == null && done.late()) {
                        // Refused for the limit, and the player was already told it was set.
                        log.warn("The " + set.describe() + ", set while the database was unreachable, was not "
                                + "saved: the database holds " + done.rows().size() + " home(s) for that player, "
                                + "which is their limit of " + set.limit() + ".");
                    }
                    // A home that was set again later (by another server) is that write's to announce.
                    yield row == null || row.updatedAt() != set.home().updatedAt() ? null
                            : new SavedChange.HomeSaved(row, row.isCreatedBy(set.home().updatedAt()), done.late());
                }
                case PendingWrite.DeleteHome delete ->
                        new SavedChange.HomeDeleted(delete.player(), delete.name(), done.late());
            };
            if (change != null) {
                try {
                    changeSaved.accept(change);
                } catch (RuntimeException e) {
                    log.error("Could not announce the saved " + done.write().describe() + "; the change itself "
                            + "is stored", e);
                }
            }
            done.write().saved(done.rows());
        }
    }

    /** Puts the homes the database returned into the cache, unless newer writes for the player are queued. Under the lock. */
    private void cacheUnlessQueued(UUID owner, List<Home> rows) {
        for (PendingWrite later : pending) {
            if (later.player().equals(owner)) {
                return;
            }
        }
        put(owner, rows);
    }

    /** Replaces the cache with the database, except for players with writes still queued. */
    private void refresh() {
        List<Home> rows;
        try {
            measureClock();
            rows = storage.loadHomes();
        } catch (StorageException e) {
            failed("Could not read the database: " + e.getMessage(), e);
            return;
        }
        Map<UUID, List<Home>> stored = new HashMap<>();
        for (Home row : rows) {
            stored.computeIfAbsent(row.owner(), owner -> new ArrayList<>()).add(row);
        }
        for (List<Home> list : stored.values()) {
            list.sort((a, b) -> a.name().compareTo(b.name()));
        }
        synchronized (lock) {
            Set<UUID> queued = new HashSet<>();
            for (PendingWrite write : pending) {
                queued.add(write.player());
            }
            // Homes deleted on another server go too: a player the database no longer lists has none.
            homes.keySet().removeIf(owner -> !queued.contains(owner) && !stored.containsKey(owner));
            for (Map.Entry<UUID, List<Home>> entry : stored.entrySet()) {
                if (!queued.contains(entry.getKey())) {
                    put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (!loaded) {
            loaded = true;
            log.debug("Loaded " + rows.size() + " home(s) from the database");
        }
        succeeded();
    }

    /** Reads the database clock and keeps the offset to this machine's. Storage thread. */
    private void measureClock() throws StorageException {
        long before = clock.getAsLong();
        OptionalLong database = storage.currentTimeMillis();
        long after = clock.getAsLong();
        if (database.isEmpty()) {
            // A local file: this machine's clock is the storage clock.
            clockOffset = 0;
            return;
        }
        // Compare with the middle of the round trip; ignore sub-second jitter.
        long offset = database.getAsLong() - (before + (after - before) / 2);
        long kept = Math.abs(offset) < 1000 ? 0 : offset;
        if (Math.abs(kept - clockOffset) >= 1000) {
            log.info(kept == 0 ? "This server's clock agrees with the database's again."
                    : "This server's clock is " + Math.abs(kept) / 1000 + "s " + (kept > 0 ? "behind" : "ahead of")
                    + " the database's; times are taken from the database so that every server agrees.");
        }
        clockOffset = kept;
    }

    /**
     * Writes the queue to the journal when it changed and the journal should follow it: while the
     * database is failing, and until the journal is empty again. Storage thread, or
     * {@link #close()}.
     *
     * @return false when the journal could not be written
     */
    private boolean syncJournal() {
        List<PendingWrite> copy;
        synchronized (lock) {
            if (!journalDirty) {
                return true;
            }
            journalDirty = false;
            copy = List.copyOf(pending);
        }
        try {
            journal.save(copy);
            synchronized (lock) {
                journalOnDisk = !copy.isEmpty() && journal.enabled();
            }
            return true;
        } catch (IOException e) {
            synchronized (lock) {
                journalDirty = true;
            }
            log.error("Could not write " + PendingJournal.FILE_NAME + " (" + e + "); the " + copy.size()
                    + " queued change(s) are only in memory and are lost if the server stops before the database "
                    + "is back. Check that the plugin folder is writable and the disk is not full.", e);
            return false;
        }
    }

    /**
     * The final write on shutdown; call after the storage thread has stopped. Whatever cannot be
     * written goes to the journal for the next start, or is reported as lost when that fails too.
     */
    public void close() {
        closed = true;
        if (!options.readOnly()) {
            List<Saved> saved = List.of();
            if (hasPending()) {
                if (!connected) {
                    connect();
                }
                if (connected) {
                    saved = flush();
                }
            }
            int left;
            synchronized (lock) {
                left = pending.size();
                journalDirty = !pending.isEmpty() || journalOnDisk;
            }
            boolean kept = syncJournal() && journal.enabled();
            announce(saved);
            if (left > 0) {
                if (kept) {
                    log.warn(left + " change(s) could not be written to the database before shutdown (" + lastError
                            + "); they were saved to " + PendingJournal.FILE_NAME + " and are written on the next "
                            + "start. Check the storage section of config.yml.");
                } else {
                    log.warn(left + " change(s) could not be written to the database before shutdown and are lost ("
                            + lastError + "). Check the storage section of config.yml.");
                }
            }
        }
        delayAll();
        storage.close();
    }

    /** A snapshot of the connection and the queue. Any thread. */
    public Status status() {
        int queued;
        synchronized (lock) {
            queued = pending.size();
        }
        int cached = 0;
        for (List<Home> list : homes.values()) {
            cached += list.size();
        }
        return new Status(connected, loaded, healthy, queued, cached, lastError);
    }

    // ------------------------------------------------------------------ helpers

    /** Asks the storage thread for a maintenance round soon; a no-op once it has stopped. */
    private void wake() {
        try {
            executor.execute(this::maintenance);
        } catch (RejectedExecutionException e) {
            // Shutting down: close() writes whatever is queued.
        }
    }

    /** Queues a write; the journal follows while it is in use. Under the lock. */
    private void enqueue(PendingWrite write) {
        pending.add(write);
        if (journalOnDisk || lastError != null) {
            journalDirty = true;
        }
    }

    private boolean hasPending() {
        synchronized (lock) {
            return !pending.isEmpty();
        }
    }

    private void requireWritable() {
        if (options.readOnly()) {
            throw new IllegalStateException("this data service is read-only");
        }
    }

    private void succeeded() {
        healthy = true;
        lastError = null;
        if (lastLoggedError != null) {
            lastLoggedError = null;
            log.info("The database is reachable again; queued changes are being written.");
        }
    }

    /** Tells every queued write that it will not be saved soon. Not under the lock. */
    private void delayAll() {
        List<PendingWrite> queued;
        synchronized (lock) {
            queued = List.copyOf(pending);
        }
        for (PendingWrite write : queued) {
            write.delayed();
        }
    }

    /**
     * Logs a failure once; repeats of the same message only go to debug. Whoever waits for a
     * queued write's outcome hears that it is delayed.
     */
    private void failed(String message, Throwable error) {
        healthy = false;
        lastError = message;
        synchronized (lock) {
            if (!pending.isEmpty()) {
                journalDirty = true;
            }
        }
        delayAll();
        if (!message.equals(lastLoggedError)) {
            lastLoggedError = message;
            log.warn(message + " Data is kept in memory meanwhile; check the storage section of config.yml.");
            log.debug(String.valueOf(error));
        } else {
            log.debug(message);
        }
    }
}
