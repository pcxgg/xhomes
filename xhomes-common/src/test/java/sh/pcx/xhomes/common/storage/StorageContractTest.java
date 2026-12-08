package sh.pcx.xhomes.common.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.testkit.StorageContract;

/**
 * The behaviour of {@link SqlDataStorage}: the test kit's {@link StorageContract} (migrations,
 * schema, read-only clients, two servers preparing one database, the clock) plus the homes
 * table's own operations. Subclasses supply the database.
 */
abstract class StorageContractTest extends StorageContract {

    static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    static Home home(UUID owner, String name, double x, long at) {
        return Home.create(owner, name, "world", x, 64, -8.5, 90f, -12.5f, at);
    }

    static List<String> names(List<Home> homes) {
        return homes.stream().map(Home::name).toList();
    }

    @Test
    void aHomeIsStoredWithItsPlaceAndComesBackSortedByName() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "mine", 10.5, 1000), 3);
        List<Home> stored = storage.setHome(home(ALICE, "base", 20.25, 2000), 3);

        assertEquals(List.of(home(ALICE, "base", 20.25, 2000), home(ALICE, "mine", 10.5, 1000)), stored);
        assertEquals(stored, storage.loadHomes(ALICE));
        assertEquals(List.of(), storage.loadHomes(BOB));
    }

    @Test
    void settingAHomeAgainMovesItAndKeepsWhenItWasCreated() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 1000), 1);

        List<Home> stored = storage.setHome(home(ALICE, "base", 2, 5000), 1);

        assertEquals(1, stored.size());
        assertEquals(2, stored.get(0).x());
        assertEquals(1000, stored.get(0).createdAt());
        assertEquals(5000, stored.get(0).updatedAt());
        assertFalse(stored.get(0).isCreatedBy(5000), "a move, not a new home");
    }

    @Test
    void aNewHomeAtTheLimitIsRefusedButAnExistingOneCanStillBeMoved() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 2);
        storage.setHome(home(ALICE, "b", 1, 2000), 2);

        assertEquals(List.of("a", "b"), names(storage.setHome(home(ALICE, "c", 1, 3000), 2)), "refused");
        assertEquals(9, storage.setHome(home(ALICE, "a", 9, 4000), 2).get(0).x(), "moved at the limit");
        assertEquals(List.of("b"), names(storage.setHome(home(BOB, "b", 1, 3000), 2)), "limits are per player");
    }

    @Test
    void aLoweredLimitKeepsTheHomesThatAreThereAndNoLimitAllowsAnyNumber() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 5);
        storage.setHome(home(ALICE, "b", 1, 2000), 5);

        assertEquals(List.of("a", "b"), names(storage.setHome(home(ALICE, "c", 1, 3000), 1)));
        assertEquals(List.of("a", "b"), names(storage.setHome(home(ALICE, "c", 1, 3000), 0)));
        assertEquals(List.of("a", "b", "c"), names(storage.setHome(home(ALICE, "c", 1, 3000), HomeLimits.UNLIMITED)));
    }

    /**
     * Two servers on one database (two storage handles, each with its own pool) setting a new home
     * for the same player at the same moment: the limit holds, both writes answer, and each
     * answer is what the database then holds. Rounds alternate between a player without homes
     * (limit 1) and one with a home already (limit 2), because a database may lock the two cases
     * differently; the new names sort on either side of the existing one ("a" before "m", "z"
     * after), which on MySQL puts the two inserts in different index gaps.
     */
    @Test
    void twoServersSettingHomesAtOnceNeverTakeAPlayerPastTheLimit() throws Exception {
        int rounds = 40;
        SqlDataStorage setup = writer();
        for (int round = 1; round < rounds; round += 2) {
            setup.setHome(home(owner(round), "m", 0, 500), limit(round));
        }
        together(rounds,
                (storage, round) -> storage.setHome(home(owner(round), "a", 1, 1000 + round), limit(round)),
                (storage, round) -> storage.setHome(home(owner(round), "z", 2, 1000 + round), limit(round)),
                (round, answerA, answerB) -> {
                    int limit = limit(round);
                    List<String> stored = names(setup.loadHomes(owner(round)));
                    assertEquals(limit, stored.size(), "round " + round + ": " + stored);
                    assertTrue(stored.contains("a") != stored.contains("z"), "round " + round + ": " + stored);
                    assertTrue(answerA.size() <= limit && answerB.size() <= limit,
                            "round " + round + ": " + names(answerA) + " " + names(answerB));
                    assertEquals(stored.contains("a"), names(answerA).contains("a"), "round " + round);
                    assertEquals(stored.contains("z"), names(answerB).contains("z"), "round " + round);
                });
    }

    private static UUID owner(int round) {
        return new UUID(0x5eed, round);
    }

    private static int limit(int round) {
        return round % 2 == 0 ? 1 : 2;
    }

    @Test
    void aRetriedSetChangesNothingAndStillCountsAsTheWriteThatCreatedTheHome() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 1000), 1);

        List<Home> stored = storage.setHome(home(ALICE, "base", 1, 1000), 1);

        assertEquals(List.of(home(ALICE, "base", 1, 1000)), stored);
        assertTrue(stored.get(0).isCreatedBy(1000));
    }

    @Test
    void aSetReplayedAfterANewerOneDoesNotUndoIt() throws Exception {
        // Queued during an outage on one server while another server moved the home.
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 1000), 1);
        storage.setHome(home(ALICE, "base", 7, 9000), 1);

        List<Home> stored = storage.setHome(home(ALICE, "base", 3, 5000), 1);

        assertEquals(7, stored.get(0).x());
        assertEquals(9000, stored.get(0).updatedAt());
    }

    @Test
    void aDeletedHomeIsGoneAndDeletingItAgainChangesNothing() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 3);
        storage.setHome(home(ALICE, "b", 1, 2000), 3);

        assertEquals(List.of("b"), names(storage.deleteHome(ALICE, "a", 3000)));
        assertEquals(List.of("b"), names(storage.deleteHome(ALICE, "a", 3000)));
        assertEquals(List.of("b"), names(storage.deleteHome(ALICE, "never-there", 3000)));
        assertEquals(List.of(), storage.deleteHome(ALICE, "b", 3000));
    }

    @Test
    void aDeleteReplayedAfterTheHomeWasSetAgainKeepsTheNewerHome() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "base", 1, 9000), 1);

        assertEquals(List.of("base"), names(storage.deleteHome(ALICE, "base", 5000)));
    }

    @Test
    void everyPlayersHomesAreLoadedTogether() throws Exception {
        SqlDataStorage storage = writer();
        storage.setHome(home(ALICE, "a", 1, 1000), 3);
        storage.setHome(home(ALICE, "b", 1, 2000), 3);
        storage.setHome(home(BOB, "a", 1, 3000), 3);

        assertEquals(3, storage.loadHomes().size());
    }

    @Test
    void aReadOnlyClientReadsWhatAWriterWrote() throws Exception {
        writer().setHome(home(ALICE, "base", 1, 1000), 1);
        SqlDataStorage reader = open(true);
        reader.init();
        assertEquals(List.of("base"), names(reader.loadHomes(ALICE)));
    }
}
