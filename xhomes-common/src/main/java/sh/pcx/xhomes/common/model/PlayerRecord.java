package sh.pcx.xhomes.common.model;

import java.util.UUID;

// TEMPLATE-SAMPLE: the data of the sample "seen" feature. Replace it with your own records.

/**
 * What the plugin knows about one player: how often they joined and when they were first and
 * last seen. Immutable; any thread.
 *
 * @param name      the name they last joined with
 * @param joins     joins recorded so far
 * @param firstSeen epoch milliseconds of the first recorded join
 * @param lastSeen  epoch milliseconds of the latest recorded join
 */
public record PlayerRecord(UUID uuid, String name, int joins, long firstSeen, long lastSeen) {

    /** The record of a player's very first join. */
    public static PlayerRecord firstJoin(UUID uuid, String name, long at) {
        return new PlayerRecord(uuid, name, 1, at, at);
    }

    /**
     * Whether the join at {@code at} created this record, so it was the player's first. Decided by
     * the first-seen time the database stored rather than by the join count, which a join that
     * was not counted (a server whose clock was behind stamped it) leaves at 1 for a known player.
     */
    public boolean isFirstJoin(long at) {
        return firstSeen == at;
    }

    /** This record after one more join at {@code at}, under {@code name}. */
    public PlayerRecord withJoin(String name, long at) {
        return new PlayerRecord(uuid, name, joins + 1, firstSeen, Math.max(lastSeen, at));
    }
}
