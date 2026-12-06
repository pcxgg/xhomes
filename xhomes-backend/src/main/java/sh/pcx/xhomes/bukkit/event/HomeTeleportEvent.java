package sh.pcx.xhomes.bukkit.event;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A player is about to teleport to one of their homes. Cancel it to keep them where they are (a
 * combat plugin, a region that may not be left); xHomes then tells the player nothing, so the
 * plugin that cancels should say why. Fired on the global (main) thread before the teleport.
 *
 * <p>On Folia the global thread does not own the player: read what the event carries, and use
 * the player's scheduler for anything that touches the player.
 */
public final class HomeTeleportEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String homeName;
    private final Location destination;
    private boolean cancelled;

    public HomeTeleportEvent(Player player, String homeName, Location destination) {
        super(!Bukkit.isPrimaryThread());
        this.player = player;
        this.homeName = homeName;
        this.destination = destination.clone();
    }

    public Player getPlayer() {
        return player;
    }

    /** The home's name, in lower case. */
    public String getHomeName() {
        return homeName;
    }

    /** Where the player will be put; a copy, changing it changes nothing. */
    public Location getDestination() {
        return destination.clone();
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
