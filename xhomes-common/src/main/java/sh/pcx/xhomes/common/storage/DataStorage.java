package sh.pcx.xhomes.common.storage;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import sh.pcx.xhomes.common.model.PlayerRecord;

/**
 * The plugin's database, as the {@code DataService} sees it. Every method blocks and must
 * only be called on the storage thread. Writes are idempotent, so a retry after an ambiguous
 * failure (the commit went through, the acknowledgement did not) changes nothing.
 */
public interface DataStorage extends AutoCloseable {

    /** Connects and brings the schema up to date. May be called again after a failure. */
    void init() throws StorageException;

    /**
     * The database server's clock in epoch milliseconds (MySQL/MariaDB), or empty when the
     * database has no clock of its own (SQLite, a file on this machine, which this machine's clock
     * serves). Times that several servers and the proxy compare are stamped and compared on this
     * clock, so their own clocks do not have to agree.
     */
    OptionalLong currentTimeMillis() throws StorageException;

    // TEMPLATE-SAMPLE: the operations of the sample "seen" feature. Replace them with your own.

    /** Every stored player. */
    List<PlayerRecord> loadPlayers() throws StorageException;

    /** The player with this UUID, if stored. */
    Optional<PlayerRecord> findPlayer(UUID uuid) throws StorageException;

    /** The player who last joined with this name (case-insensitive), if stored. */
    Optional<PlayerRecord> findPlayer(String name) throws StorageException;

    /**
     * Records a join at {@code at} (storage clock): creates the row, or counts one more join and
     * moves the last seen time. A join at or before the stored last-seen time is ignored, which
     * is what makes a retried write harmless.
     *
     * @return the row as the database holds it after the write. Only the database can say
     *         whether this was a player's first join ({@link PlayerRecord#isFirstJoin(long)}): a
     *         cache that does not hold the player yet (not loaded, or the player joined another
     *         server sharing the database) cannot.
     */
    PlayerRecord recordJoin(UUID uuid, String name, long at) throws StorageException;

    /** Releases the connection pool; never throws. */
    @Override
    void close();
}
