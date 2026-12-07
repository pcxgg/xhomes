package sh.pcx.xhomes.common.storage;

import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import sh.pcx.xhomes.common.model.Home;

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

    /** Every stored home of every player. */
    List<Home> loadHomes() throws StorageException;

    /** The homes of {@code owner}, sorted by name. */
    List<Home> loadHomes(UUID owner) throws StorageException;

    /**
     * Sets a home: moves the owner's home of that name to the new place, or creates it when the
     * owner has fewer than {@code limit} homes ({@code HomeLimits.UNLIMITED} for no limit). The
     * limit is checked here, against the rows, because only the database knows how many homes
     * a player has when another server sharing it has just added one. The count and the insert
     * are one atomic step even when two servers set a home for the same player at once.
     *
     * <p>A home that was set later than {@code home.updatedAt()} is left as it is, so a write
     * replayed after an outage never undoes a newer one; that also makes a retry harmless.
     *
     * @return the owner's homes as the database holds them after the write, sorted by name. The
     *         write was refused for the limit when the home is not among them; it created the
     *         home when the stored one {@link Home#isCreatedBy} {@code home.updatedAt()}.
     */
    List<Home> setHome(Home home, int limit) throws StorageException;

    /**
     * Deletes the owner's home of that name, unless it was set after {@code at} (storage clock).
     * Deleting a home that is not there changes nothing.
     *
     * @return the owner's homes as the database holds them after the write, sorted by name
     */
    List<Home> deleteHome(UUID owner, String name, long at) throws StorageException;

    /** Releases the connection pool; never throws. */
    @Override
    void close();
}
