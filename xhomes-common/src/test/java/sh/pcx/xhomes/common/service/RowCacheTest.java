package sh.pcx.xhomes.common.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The per-player row lists behind {@link DataService}, with rows like named homes. */
class RowCacheTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    /** A row of a feature with several rows per player. */
    private record Home(UUID owner, String name) {
    }

    private final RowCache<Home> cache = new RowCache<>(Home::owner);

    @Test
    void aPlayerCanHaveSeveralRows() {
        cache.put(ALICE, List.of(new Home(ALICE, "a"), new Home(ALICE, "b")));
        cache.put(BOB, List.of(new Home(BOB, "a")));

        assertEquals(2, cache.get(ALICE).size());
        assertEquals(Optional.of(new Home(BOB, "a")), cache.first(BOB));
        assertEquals(3, cache.size());
        assertEquals(3, cache.all().size());
    }

    @Test
    void anAnswerWithoutRowsRemovesThePlayer() {
        cache.put(ALICE, List.of(new Home(ALICE, "a")));

        cache.put(ALICE, List.of());

        assertEquals(List.of(), cache.get(ALICE));
        assertEquals(Optional.empty(), cache.first(ALICE));
        assertEquals(0, cache.size());
    }

    @Test
    void anUpdateWorksOnTheCachedRowsAndReturnsTheResult() {
        cache.put(ALICE, List.of(new Home(ALICE, "a")));

        List<Home> after = cache.update(ALICE, rows -> rows.stream().filter(home -> !home.name().equals("a")).toList());

        assertEquals(List.of(), after);
        assertTrue(cache.get(ALICE).isEmpty(), "deleting the last row removes the player");
    }

    @Test
    void aRefreshDropsRowsAndPlayersTheDatabaseNoLongerHas() {
        cache.put(ALICE, List.of(new Home(ALICE, "a"), new Home(ALICE, "b")));
        cache.put(BOB, List.of(new Home(BOB, "a")));

        // Another server deleted Alice's home b and all of Bob's.
        cache.refresh(List.of(new Home(ALICE, "a")), Set.of());

        assertEquals(List.of(new Home(ALICE, "a")), cache.get(ALICE));
        assertEquals(List.of(), cache.get(BOB));
    }

    @Test
    void aRefreshLeavesPlayersWithQueuedWritesAlone() {
        cache.put(ALICE, List.of(new Home(ALICE, "new")));

        cache.refresh(List.of(), Set.of(ALICE));

        assertEquals(List.of(new Home(ALICE, "new")), cache.get(ALICE), "the queued change is newer");
    }

    @Test
    void theListsHandedOutCannotBeChanged() {
        cache.put(ALICE, new java.util.ArrayList<>(List.of(new Home(ALICE, "a"))));

        assertThrows(UnsupportedOperationException.class, () -> cache.get(ALICE).add(new Home(ALICE, "x")));
    }
}
