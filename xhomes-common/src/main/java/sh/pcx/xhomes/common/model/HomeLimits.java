package sh.pcx.xhomes.common.model;

import java.util.Map;
import java.util.function.Predicate;

/**
 * How many homes a player may have. Every player gets {@code defaultLimit}; a rank raises it for
 * the players who hold the permission {@link #permission(String)}, and the highest limit a
 * player qualifies for counts. Ranks are permissions rather than groups of one permissions
 * plugin, so any permissions plugin (or none) can hand them out. Immutable; any thread.
 *
 * <p>A limit only stops new homes. A player with more homes than their limit (the limit was
 * lowered, or they lost a rank) keeps and can use all of them, and can move or delete them.
 *
 * @param defaultLimit homes for a player without any rank
 * @param ranks        rank name (lower case) to the homes it allows
 */
public record HomeLimits(int defaultLimit, Map<String, Integer> ranks) {

    /** The limit of a player who is exempt from limits. */
    public static final int UNLIMITED = -1;
    /** The highest limit config.yml accepts; a database row per home is cheap, a typo is not. */
    public static final int MAX_LIMIT = 1000;

    /** The defaults, for code that runs before the config was read. */
    public static final HomeLimits DEFAULTS = new HomeLimits(3, Map.of());

    private static final String PERMISSION_PREFIX = "xhomes.limit.";

    public HomeLimits {
        ranks = Map.copyOf(ranks);
    }

    /** The permission that gives a player the limit of {@code rank}. */
    public static String permission(String rank) {
        return PERMISSION_PREFIX + rank;
    }

    /**
     * The limit of a player.
     *
     * @param hasPermission whether the player holds a permission
     */
    public int limitFor(Predicate<String> hasPermission) {
        int limit = defaultLimit;
        for (Map.Entry<String, Integer> rank : ranks.entrySet()) {
            if (rank.getValue() > limit && hasPermission.test(permission(rank.getKey()))) {
                limit = rank.getValue();
            }
        }
        return limit;
    }

    /** Whether a player with {@code count} homes and this {@code limit} may set one more. */
    public static boolean allowsAnother(int limit, int count) {
        return limit == UNLIMITED || count < limit;
    }
}
