package sh.pcx.xhomes.bukkit.listener;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.config.Messages;

/**
 * Tells admins about a newer release when they join, so the console line from startup is not
 * the only notice. Only players with {@value #PERMISSION} are told, and only while
 * {@code update-checker.enabled} is on. Runs on the joining player's thread and only reads the
 * last check's result; it never goes to the network.
 */
public final class UpdateNoticeListener implements Listener {

    public static final String PERMISSION = "xhomes.notify";

    private final XHomesPlugin plugin;

    public UpdateNoticeListener(XHomesPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!plugin.settings().updateChecker() || !player.hasPermission(PERMISSION)) {
            return;
        }
        plugin.updates().update().ifPresent(update -> plugin.text().send(player,
                plugin.messages().get("update-available"), Messages.placeholders(
                        "latest", update.latest(),
                        "version", update.running(),
                        "url", update.url() == null ? XHomesPlugin.RELEASES_URL : update.url())));
    }
}
