package sh.pcx.xhomes.bukkit.event;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * xHomes deleted a player's home from its database. Fired after the fact, on the global (main)
 * thread, exactly once per deletion: when the database has it, which after an outage can be
 * minutes later or after a restart ({@link #isLate()}).
 */
public final class HomeDeletedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID playerId;
    private final String homeName;
    private final boolean late;

    /** @param late the deletion was saved after a database outage, not when the player asked */
    public HomeDeletedEvent(UUID playerId, String homeName, boolean late) {
        super(!Bukkit.isPrimaryThread());
        this.playerId = playerId;
        this.homeName = homeName;
        this.late = late;
    }

    /** The player the home belonged to. */
    public UUID getPlayerId() {
        return playerId;
    }

    /** The home's name, in lower case. */
    public String getHomeName() {
        return homeName;
    }

    /** Whether the database could not take the deletion at the time and saved it later. */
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
