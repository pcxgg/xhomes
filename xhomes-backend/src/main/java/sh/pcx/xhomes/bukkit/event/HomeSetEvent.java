package sh.pcx.xhomes.bukkit.event;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * xHomes stored a home a player set: a new one, or one moved to a new place. Lets other plugins
 * react without depending on the plugin's storage. Fired after the fact, on the global (main)
 * thread, with the values the database holds, exactly once per change: when the database has
 * it. A home set while the database was down is announced when it is saved, which can be
 * minutes later or after a restart ({@link #isLate()}); the player may have left by then.
 */
public final class HomeSetEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID playerId;
    private final String homeName;
    private final String worldName;
    private final double x;
    private final double y;
    private final double z;
    private final boolean created;
    private final boolean late;

    /**
     * @param created the player did not have a home of this name before; false for a move
     * @param late    the home was saved after a database outage, not when the player set it
     */
    public HomeSetEvent(UUID playerId, String homeName, String worldName, double x, double y, double z,
                        boolean created, boolean late) {
        super(!Bukkit.isPrimaryThread());
        this.playerId = playerId;
        this.homeName = homeName;
        this.worldName = worldName;
        this.x = x;
        this.y = y;
        this.z = z;
        this.created = created;
        this.late = late;
    }

    /** The player the home belongs to. */
    public UUID getPlayerId() {
        return playerId;
    }

    /** The home's name, in lower case. */
    public String getHomeName() {
        return homeName;
    }

    /** The name of the world the home is in; the world may not be loaded. */
    public String getWorldName() {
        return worldName;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public double getZ() {
        return z;
    }

    /** Whether the player did not have a home of this name before; false when one was moved. */
    public boolean isCreated() {
        return created;
    }

    /**
     * Whether the database could not take the home at the time and saved it later (after an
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
