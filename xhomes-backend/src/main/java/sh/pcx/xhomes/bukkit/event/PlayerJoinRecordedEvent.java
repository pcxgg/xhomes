package sh.pcx.xhomes.bukkit.event;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

// TEMPLATE-SAMPLE: the sample feature's event. Replace it with your own events; keep the
// pattern (fired after the fact, on the global thread, with the record's values).

/**
 * xHomes recorded a player's join in its database. Lets other plugins react to the
 * sample feature without depending on its storage. Fired after the fact, on the global (main)
 * thread, with the values the database holds, exactly once per join: when the database has the
 * join. A join made while the database was down is announced when it is saved, which can be
 * minutes later or after a restart ({@link #isLate()}); the player may have left by then.
 */
public final class PlayerJoinRecordedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID playerId;
    private final String playerName;
    private final int joins;
    private final boolean firstJoin;
    private final boolean late;

    /**
     * @param joins     how often the player has joined, this join included
     * @param firstJoin the database had never seen the player before this join
     * @param late      the join was saved after a database outage, not while the player joined
     */
    public PlayerJoinRecordedEvent(UUID playerId, String playerName, int joins, boolean firstJoin, boolean late) {
        super(!Bukkit.isPrimaryThread());
        this.playerId = playerId;
        this.playerName = playerName;
        this.joins = joins;
        this.firstJoin = firstJoin;
        this.late = late;
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public String getPlayerName() {
        return playerName;
    }

    /** How often the player has joined, this join included. */
    public int getJoins() {
        return joins;
    }

    /** Whether the database had never seen the player before this join. */
    public boolean isFirstJoin() {
        return firstJoin;
    }

    /**
     * Whether the database could not take the join at the time and saved it later (after an
     * outage, possibly after a restart); the player may no longer be online.
     */
    public boolean isLate() {
        return late;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
