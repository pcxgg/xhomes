package sh.pcx.xhomes.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The rules of homes that need no server: names, limits per rank, and what a move keeps. */
class HomeRulesTest {

    private static final HomeLimits LIMITS = new HomeLimits(2, Map.of("vip", 5, "mvp", 10, "guest", 1));

    @Test
    void aPlayerWithoutARankGetsTheDefaultLimit() {
        assertEquals(2, LIMITS.limitFor(permission -> false));
    }

    @Test
    void theHighestRankAPlayerHoldsCounts() {
        assertEquals(5, LIMITS.limitFor(Set.of("xhomes.limit.vip")::contains));
        assertEquals(10, LIMITS.limitFor(Set.of("xhomes.limit.vip", "xhomes.limit.mvp")::contains));
    }

    @Test
    void aRankBelowTheDefaultNeverLowersTheLimit() {
        assertEquals(2, LIMITS.limitFor(Set.of("xhomes.limit.guest")::contains));
    }

    @Test
    void anotherHomeIsAllowedBelowTheLimitAndAlwaysWithoutOne() {
        assertTrue(HomeLimits.allowsAnother(3, 2));
        assertFalse(HomeLimits.allowsAnother(3, 3));
        assertFalse(HomeLimits.allowsAnother(3, 7), "a player over a lowered limit");
        assertFalse(HomeLimits.allowsAnother(0, 0));
        assertTrue(HomeLimits.allowsAnother(HomeLimits.UNLIMITED, 5000));
    }

    @Test
    void namesAreLettersDigitsDashAndUnderscoreAndStoredInLowerCase() {
        assertEquals(Optional.of("my-base_2"), HomeNames.normalise("My-Base_2"));
        assertEquals(Optional.empty(), HomeNames.normalise(""));
        assertEquals(Optional.empty(), HomeNames.normalise("my base"));
        assertEquals(Optional.empty(), HomeNames.normalise("<red>base"));
        assertEquals(Optional.empty(), HomeNames.normalise("a".repeat(HomeNames.MAX_LENGTH + 1)));
        assertEquals(Optional.empty(), HomeNames.normalise(null));
    }

    @Test
    void aMovedHomeKeepsWhenItWasCreated() {
        UUID owner = UUID.randomUUID();
        Home first = Home.create(owner, "base", "world", 1, 2, 3, 0, 0, 1000);
        Home moved = first.movedTo(Home.create(owner, "base", "nether", 4, 5, 6, 90, 10, 5000));

        assertEquals(new Home(owner, "base", "nether", 4, 5, 6, 90, 10, 1000, 5000), moved);
        assertTrue(first.isCreatedBy(1000));
        assertFalse(moved.isCreatedBy(5000));
    }
}
