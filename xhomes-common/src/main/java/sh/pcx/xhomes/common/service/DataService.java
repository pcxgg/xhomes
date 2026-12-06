package sh.pcx.xhomes.common.service;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
import sh.pcx.xhomes.common.model.PlayerRecord;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.SchemaNotReadyException;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * The plugin's data in memory, in front of a {@link DataStorage}. Game code reads and writes
 * the cache and never waits for the database; this class keeps the database in step.
 *
 * <h2>Threading</h2>
 * Reads ({@link #player}, {@link #namesStartingWith}) and writes ({@link #recordJoin}) only
 * touch memory and may be called from any thread, including the main and region threads. All
 * database work happens on the single storage thread behind {@code executor}:
 * {@link #maintenance()} (scheduled about once a second) and the lookups that return futures.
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
 * On MySQL every server and the proxy share it, so a join stamped by one server is never "in
 * the future" for another whose own clock is behind. Until the first measurement, and on
 * SQLite (which has no clock of its own), it is this machine's clock. Offsets under a second are ignored so that network
 * latency does not make it wobble.
 *
 * <p>TEMPLATE-SAMPLE: the cache holds the sample feature's {@link PlayerRecord}s. Keep the
 * queue, retry and refresh machinery; replace the record type and the read/write methods.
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
     * @param cached        players in the cache
     * @param lastError     the last failure, null when healthy
     */
    public record Status(boolean connected, boolean loaded, boolean healthy, int pendingWrites, int cached,
                         String lastError) {
    }

    /**
     * A join, as the cache saw it at once and as the database saw it once written.
     *
     * <p>Decide anything that depends on the player's history (a first join, a welcome back)
     * from {@code stored}, not from {@code cached}: the cache may not hold a known player yet
     * (it was not loaded, or they joined another server sharing the database within the
     * refresh interval) and then counts this as their first join.
     *
     * @param cached the cached record right after the join; shown at once, possibly too low
     * @param stored completes on the storage thread with the row as the database holds it after
     *               this join; or empty when the database could not take the join at the time
     *               (it is failing, or the plugin shut down first). Empty means "unknown":
     *               claim nothing about the player's history then. The join itself stays
     *               queued and is saved later, and {@link #onJoinSaved} hears of it then.
     */
    public record Join(PlayerRecord cached, CompletableFuture<Optional<PlayerRecord>> stored) {
    }

    /**
     * A join the database has taken. Every recorded join is reported exactly once through
     * {@link #onJoinSaved}, whether it was saved at once, after an outage, or after a restart
     * from the journal; announce the join (an event, a webhook) from here, not from
     * {@link Join#stored()}, which only answers while the player is still joining.
     *
     * @param row       the row as the database holds it after this join
     * @param firstJoin this join created the row (see {@link PlayerRecord#isFirstJoin(long)})
     * @param late      the join could not be saved at the time (an outage, or a restart in
     *                  between): its {@link Join#stored()} already answered empty, and the player
     *                  may have left
     */
    public record SavedJoin(PlayerRecord row, boolean firstJoin, boolean late) {
    }

    private final DataStorage storage;
    private final Executor executor;
    private final LongSupplier clock;
    private final PluginLog log;
    private final Options options;
    private final PendingJournal journal;

    private final Map<UUID, PlayerRecord> players = new ConcurrentHashMap<>();
    private final Map<String, UUID> names = new ConcurrentHashMap<>();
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
    private volatile Consumer<SavedJoin> joinSaved = saved -> { };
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
     * Who hears of every join once the database has it; see {@link SavedJoin}. Called on the
     * storage thread, after the journal no longer holds the join, so a join is reported once and
     * never again after a restart. Set it before {@link #start()}. An exception it throws is
     * logged.
     */
    public void onJoinSaved(Consumer<SavedJoin> listener) {
        this.joinSaved = listener;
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
     * Puts a journalled write back into the cache, as {@link #recordJoin} did when it was made.
     * Under the lock.
     */
    private void restore(PendingWrite write) {
        switch (write) {
            // TEMPLATE-SAMPLE: one case per write record.
            case PendingWrite.RecordJoin join -> {
                // Nobody waits for a join from the last run; it is announced as late when saved.
                join.stored().complete(Optional.empty());
                players.compute(join.player(), (key, old) -> old == null
                        ? PlayerRecord.firstJoin(join.player(), join.name(), join.at())
                        : old.withJoin(join.name(), join.at()));
                index(join.player(), join.name());
            }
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

    /** The cached record of {@code uuid}. Never blocks. */
    public Optional<PlayerRecord> player(UUID uuid) {
        return Optional.ofNullable(players.get(uuid));
    }

    /** The cached record of the player who last used {@code name} (any case). Never blocks. */
    public Optional<PlayerRecord> player(String name) {
        UUID uuid = names.get(name.toLowerCase(Locale.ROOT));
        return uuid == null ? Optional.empty() : player(uuid);
    }

    /**
     * The record of {@code name}: from the cache when it is there, otherwise from the database
     * on the storage thread. The future completes on the storage thread; hand the result back
     * to a game thread before touching the world.
     */
    public CompletableFuture<Optional<PlayerRecord>> findPlayer(String name) {
        Optional<PlayerRecord> cached = player(name);
        if (cached.isPresent()) {
            return CompletableFuture.completedFuture(cached);
        }
        return query(() -> storage.findPlayer(name));
    }

    /**
     * Cached names starting with {@code prefix} (any case), sorted, at most {@code limit}; for
     * tab completion. Never blocks.
     */
    public List<String> namesStartingWith(String prefix, int limit) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (PlayerRecord record : players.values()) {
            if (record.name() != null && record.name().toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(record.name());
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out.size() > limit ? List.copyOf(out.subList(0, Math.max(0, limit))) : out;
    }

    // ------------------------------------------------------------------ writes (any thread)

    /**
     * Records that {@code uuid} joined as {@code name} at {@code at}. The cache changes at once;
     * the database follows, and {@link Join#stored()} says what it holds then. Any thread.
     */
    public Join recordJoin(UUID uuid, String name, long at) {
        requireWritable();
        PlayerRecord updated;
        CompletableFuture<Optional<PlayerRecord>> stored = new CompletableFuture<>();
        synchronized (lock) {
            updated = players.compute(uuid, (key, old) -> old == null
                    ? PlayerRecord.firstJoin(uuid, name, at) : old.withJoin(name, at));
            index(uuid, name);
            enqueue(new PendingWrite.RecordJoin(uuid, name, at, stored));
        }
        if (lastError != null) {
            // The database is failing: do not keep the caller waiting until it is back.
            stored.complete(Optional.empty());
        }
        wake();
        return new Join(updated, stored);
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
                    // The journal first: a join announced while still journalled would be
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

    /** A write the database took, with the row it returned; announced after the journal is synced. */
    private record Saved(PendingWrite write, Optional<PlayerRecord> row) {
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
            Optional<PlayerRecord> row;
            try {
                row = write.apply(storage);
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
                row.ifPresent(this::cacheUnlessQueued);
                if (journalOnDisk) {
                    journalDirty = true;
                }
            }
            succeeded();
            saved.add(new Saved(write, row));
        }
    }

    /** Tells whoever waits that these writes are in the database. Storage thread, not under the lock. */
    private void announce(List<Saved> saved) {
        for (Saved done : saved) {
            switch (done.write()) {
                // TEMPLATE-SAMPLE: one case per write record that someone listens for.
                case PendingWrite.RecordJoin join -> done.row().ifPresent(row -> {
                    // A join whose caller already heard "unknown" is late.
                    SavedJoin event = new SavedJoin(row, row.isFirstJoin(join.at()), join.stored().isDone());
                    try {
                        joinSaved.accept(event);
                    } catch (RuntimeException e) {
                        log.error("Could not announce the saved " + join.describe() + "; the join itself is "
                                + "stored", e);
                    }
                });
            }
            done.write().saved(done.row());
        }
    }

    /** Puts a row the database returned into the cache, unless newer writes for it are queued. Under the lock. */
    private void cacheUnlessQueued(PlayerRecord row) {
        for (PendingWrite later : pending) {
            if (later.player().equals(row.uuid())) {
                return;
            }
        }
        players.put(row.uuid(), row);
        index(row.uuid(), row.name());
    }

    /** Replaces the cache with the database, except for players with writes still queued. */
    private void refresh() {
        List<PlayerRecord> rows;
        try {
            measureClock();
            rows = storage.loadPlayers();
        } catch (StorageException e) {
            failed("Could not read the database: " + e.getMessage(), e);
            return;
        }
        synchronized (lock) {
            Set<UUID> queued = new HashSet<>();
            for (PendingWrite write : pending) {
                queued.add(write.player());
            }
            for (PlayerRecord row : rows) {
                if (!queued.contains(row.uuid())) {
                    players.put(row.uuid(), row);
                    index(row.uuid(), row.name());
                }
            }
        }
        if (!loaded) {
            loaded = true;
            log.debug("Loaded " + rows.size() + " player(s) from the database");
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
        return new Status(connected, loaded, healthy, queued, players.size(), lastError);
    }

    // ------------------------------------------------------------------ helpers

    private interface Query<T> {
        T run() throws StorageException;
    }

    private <T> CompletableFuture<T> query(Query<T> query) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    if (!connected) {
                        throw new StorageException("the database is not connected"
                                + (lastError == null ? "" : " (" + lastError + ")"));
                    }
                    future.complete(query.run());
                } catch (StorageException | RuntimeException e) {
                    future.completeExceptionally(e);
                }
            });
        } catch (RejectedExecutionException e) {
            future.completeExceptionally(new StorageException("the plugin is shutting down"));
        }
        return future;
    }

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

    private void index(UUID uuid, String name) {
        if (name != null && !name.isEmpty()) {
            names.put(name.toLowerCase(Locale.ROOT), uuid);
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
