package sh.pcx.xhomes.bukkit.listener;

import java.util.Map;
import org.bukkit.entity.Player;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.event.HomeDeletedEvent;
import sh.pcx.xhomes.bukkit.event.HomeSetEvent;
import sh.pcx.xhomes.common.config.WebhookSettings;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.service.DataService;
import sh.pcx.xhomes.common.service.DataService.SavedChange;

/**
 * Tells the rest of the server what the database has taken: {@link HomeSetEvent} and
 * {@link HomeDeletedEvent} for other plugins and, for a new home, the Discord webhook.
 *
 * <p>Announcing from here rather than from the command is what makes each change announced
 * exactly once, with the values the database holds: at once when the database is up, later when
 * a change was made during an outage, and after a restart when it came back from the journal.
 * The player who made the change is answered by the command, at the time.
 */
public final class SavedChangeListener {

    private final XHomesPlugin plugin;

    public SavedChangeListener(XHomesPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Storage thread: the database has a change, possibly long after it was made. Called once
     * per change by {@link DataService#onChangeSaved}, which logs what this throws.
     */
    public void changeSaved(SavedChange change) {
        plugin.log().debug("Saved: " + change);
        if (plugin.stopping()) {
            // A disabled plugin cannot schedule; the change is stored, only the announcement is skipped.
            plugin.log().debug("The change was saved during shutdown; no event is fired for it");
            return;
        }
        // Events are fired, and the online players read, on the global thread.
        plugin.scheduler().runGlobal(() -> announce(change));
    }

    /** The global thread. */
    private void announce(SavedChange change) {
        switch (change) {
            case SavedChange.HomeSaved saved -> {
                Home home = saved.home();
                if (saved.created()) {
                    Player owner = plugin.getServer().getPlayer(home.owner());
                    // The owner of a home saved late may have left; their name is not stored.
                    plugin.webhook().send(plugin.settings().webhooks(), WebhookSettings.Event.HOME_SET, Map.of(
                            "player", owner == null ? home.owner().toString() : owner.getName(),
                            "uuid", home.owner().toString(), "home", home.name(), "world", home.world()));
                }
                plugin.getServer().getPluginManager().callEvent(new HomeSetEvent(home.owner(), home.name(),
                        home.world(), home.x(), home.y(), home.z(), saved.created(), saved.late()));
            }
            case SavedChange.HomeDeleted deleted -> plugin.getServer().getPluginManager().callEvent(
                    new HomeDeletedEvent(deleted.owner(), deleted.name(), deleted.late()));
        }
    }
}
