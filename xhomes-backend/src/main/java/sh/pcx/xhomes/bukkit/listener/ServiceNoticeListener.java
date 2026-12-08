package sh.pcx.xhomes.bukkit.listener;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.service.ServiceNotices;

/**
 * Tells admins on join what the PCX service said at the last check: a newer release, the
 * announcements, and the compatibility and unsafe-version warnings (see {@link ServiceNotices}).
 * Only players with {@value #PERMISSION} are told, and each part only while its switch under
 * {@code service:} is on. Runs on the joining player's thread and only reads the last answer; it
 * never goes to the network.
 */
public final class ServiceNoticeListener implements Listener {

    public static final String PERMISSION = "xhomes.notify";

    private final XHomesPlugin plugin;

    public ServiceNoticeListener(XHomesPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!player.hasPermission(PERMISSION)) {
            return;
        }
        for (ServiceNotices.Notice notice : plugin.serviceNotices().forJoin(player.getUniqueId())) {
            plugin.text().send(player, plugin.messages().get(notice.key()), notice.placeholders());
        }
    }
}
