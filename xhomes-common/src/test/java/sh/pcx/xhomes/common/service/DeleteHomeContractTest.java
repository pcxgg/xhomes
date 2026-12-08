package sh.pcx.xhomes.common.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.UUID;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.service.DataService.SavedChange;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;
import sh.pcx.xhomes.common.testkit.DataServiceContract;
import sh.pcx.xhomes.common.testkit.RecordingLog;

/**
 * The test kit's {@link DataServiceContract} for deleting a home: change n deletes player n's
 * home "base", which the database holds before the test starts. The database holds change n
 * when the home is gone from it; the cache has it when the home is gone from the cache.
 */
class DeleteHomeContractTest extends DataServiceContract {

    private static final int PLAYERS = 3;

    private static UUID player(int n) {
        return SetHomeContractTest.player(n);
    }

    @BeforeEach
    void eachPlayerHasAHome() throws StorageException {
        DataStorage seed = newStorage();
        seed.init();
        try {
            for (int n = 1; n <= PLAYERS; n++) {
                seed.setHome(Home.create(player(n), "base", "world", n, 64, n, 0, 0, 1), HomeLimits.UNLIMITED);
            }
        } finally {
            seed.close();
        }
    }

    @Override
    protected void change(DataService service, int n) {
        assertTrue(service.deleteHome(player(n), "base", service.now()), "the cache knows the home of player " + n);
    }

    @Override
    protected boolean cached(DataService service, int n) {
        return service.home(player(n), "base").isEmpty();
    }

    @Override
    protected int stored(DataStorage storage, int n) throws StorageException {
        return storage.loadHomes(player(n)).stream().anyMatch(home -> home.name().equals("base")) ? 0 : 1;
    }

    @Override
    protected boolean announces() {
        return true;
    }

    @Override
    protected void onSaved(DataService service, IntConsumer saved) {
        service.onChangeSaved(change -> {
            if (change instanceof SavedChange.HomeDeleted home) {
                saved.accept((int) home.owner().getLeastSignificantBits());
            }
        });
    }

    /**
     * Allowed difference: the kit's version starts the server while the database is already down,
     * so the cache never holds the player's homes and there is nothing a player could delete
     * ({@link DataService#deleteHome} refuses a home the cache does not know, on purpose: it
     * cannot tell what the database holds). A delete therefore needs one start with the database
     * up; from there this is the kit's test unchanged: the deletes made during the outage survive
     * a restart in the journal and are written once.
     */
    @Override
    public void aRestartDuringAnOutageKeepsTheChangesAndWritesEachOnceTheDatabaseIsBack() {
    }

    @Test
    void aRestartDuringAnOutageKeepsTheDeletesAndWritesEachOnceTheDatabaseIsBack() throws Exception {
        RecordingLog firstRun = new RecordingLog();
        DataService before = start(firstRun);
        outage.down = true;
        change(before, 1);
        change(before, 2);
        stop(before);
        assertTrue(firstRun.has("WARN 2 change(s)"), firstRun.toString());
        assertTrue(Files.exists(journal().file()), "kept for the next start");

        RecordingLog secondRun = new RecordingLog();
        DataService after = start(secondRun);
        assertTrue(secondRun.lines.stream().anyMatch(line -> line.contains("read back from")), secondRun.toString());
        assertEquals(2, after.status().pendingWrites());

        outage.down = false;
        advance(10_000);
        after.maintenance();
        assertEquals(0, after.status().pendingWrites());
        assertTrue(cached(after, 1) && cached(after, 2), "the refresh does not bring the homes back");
        assertFalse(cached(after, 3), "the home nobody deleted is still there");
        assertEquals(1, storedNow(1));
        assertEquals(1, storedNow(2));
        assertEquals(0, storedNow(3));
        assertFalse(Files.exists(journal().file()), "deleted once the queue is empty");

        stop(after);
        DataService third = start(new RecordingLog());
        assertEquals(0, third.status().pendingWrites(), "not replayed a second time");
    }
}
