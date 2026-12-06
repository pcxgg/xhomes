package sh.pcx.xhomes.common.storage;

import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import sh.pcx.xhomes.common.model.Home;

/**
 * Stands in for the database when it is not known which one to use (config.yml could not be
 * read and there is no last-good copy). Opening a database with default credentials could
 * write to the wrong one, so every operation fails with {@code reason} instead; writes stay
 * queued in memory and the plugin reports the problem until the config is fixed.
 */
public final class UnavailableStorage implements DataStorage {

    private final String reason;

    public UnavailableStorage(String reason) {
        this.reason = reason;
    }

    private StorageException failure() {
        return new StorageException(reason);
    }

    @Override
    public void init() throws StorageException {
        throw failure();
    }

    @Override
    public OptionalLong currentTimeMillis() throws StorageException {
        throw failure();
    }

    @Override
    public List<Home> loadHomes() throws StorageException {
        throw failure();
    }

    @Override
    public List<Home> loadHomes(UUID owner) throws StorageException {
        throw failure();
    }

    @Override
    public List<Home> setHome(Home home, int limit) throws StorageException {
        throw failure();
    }

    @Override
    public List<Home> deleteHome(UUID owner, String name, long at) throws StorageException {
        throw failure();
    }

    @Override
    public void close() {
    }
}
