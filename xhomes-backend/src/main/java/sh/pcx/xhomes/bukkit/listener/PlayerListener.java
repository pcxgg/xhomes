package sh.pcx.xhomes.bukkit.listener;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.config.Messages;
import sh.pcx.xhomes.bukkit.event.PlayerJoinRecordedEvent;
import sh.pcx.xhomes.common.config.WebhookSettings;
import sh.pcx.xhomes.common.model.PlayerRecord;
import sh.pcx.xhomes.common.service.DataService;
import sh.pcx.xhomes.common.service.PluginLog;

// TEMPLATE-SAMPLE: the sample feature's listener. Replace it with your own; keep the pattern
// (cache write on the event's thread, decisions about the player's history from the stored row,
// announcements once the database has the write, replies on the player's thread, Bukkit events
// fired from the global scheduler, failures in the follow-up logged).

/**
 * Records every join for the sample "seen" feature, greets returning players, posts a first
 * join to the Discord webhook and tells other plugins through {@link PlayerJoinRecordedEvent}.
 *
 * <p>Whether a join is the player's first is decided by the database, never by the cache: the
 * cache may not hold a known player yet (before the first load, or when the player joined
 * another server sharing the database within the refresh interval) and would call them new.
 *
 * <p>Two follow-ups, so that each thing happens once:
 * <ul>
 *   <li>{@link #afterSave} answers the joining player: a welcome back when the database (or,
 *       while it is down, the cache) knows them. It runs once per join, while they are joining.</li>
 *   <li>{@link #joinSaved} announces the join: the event and, for a first join, the webhook. It
 *       runs once per join when the database has it, which after an outage can be minutes later
 *       or, through the journal, after a restart.</li>
 * </ul>
 *
 * <p>The handler runs on the joining player's thread (the main thread, or the player's region
 * on Folia) and never waits for the database; the follow-ups run on the storage thread and hand
 * their work to the player's thread and the global thread.
 */
public final class PlayerListener implements Listener {

    private final XHomesPlugin plugin;

    public PlayerListener(XHomesPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!plugin.settings().seen().enabled()) {
            return;
        }
        Player player = event.getPlayer();
        // Stamped on the storage clock, which every server sharing the database agrees on.
        long at = plugin.data().now();
        DataService.Join join = plugin.data().recordJoin(player.getUniqueId(), player.getName(), at);
        logFailure(join.stored().thenAccept(stored -> afterSave(player, at, join.cached(), stored)), plugin.log(),
                "Could not answer the join of " + player.getName() + " (the join itself is recorded)");
    }

    /**
     * Logs what a follow-up throws, which a {@link CompletableFuture} would otherwise keep to
     * itself where nobody looks. Any thread.
     */
    public static void logFailure(CompletableFuture<?> followUp, PluginLog log, String message) {
        followUp.whenComplete((ignored, error) -> {
            if (error != null) {
                log.error(message, error instanceof CompletionException && error.getCause() != null
                        ? error.getCause() : error);
            }
        });
    }

    /** Storage thread: the database has the join, or could not take it at the time (empty). */
    private void afterSave(Player player, long at, PlayerRecord cached, Optional<PlayerRecord> stored) {
        if (plugin.stopping()) {
            return;
        }
        if (stored.isEmpty()) {
            plugin.log().debug("The join of " + player.getName() + " is queued until the database is back; it is "
                    + "announced once it is saved");
            if (cached.joins() > 1) {
                // The cache knew the player before this join, so they are certainly returning.
                plugin.scheduler().runForEntity(player, () -> welcomeBack(player, cached), null);
            }
            return;
        }
        PlayerRecord record = stored.get();
        if (!record.isFirstJoin(at)) {
            plugin.scheduler().runForEntity(player, () -> welcomeBack(player, record), null);
        }
    }

    /**
     * Storage thread: the database has a join, possibly long after it happened. Called once per
     * join by {@link DataService#onJoinSaved}, which logs what this throws.
     */
    public void joinSaved(DataService.SavedJoin saved) {
        PlayerRecord record = saved.row();
        plugin.log().debug("Recorded join " + record.joins() + " of " + record.name()
                + (saved.late() ? " (saved late)" : ""));
        if (saved.firstJoin()) {
            plugin.webhook().send(plugin.settings().webhooks(), WebhookSettings.Event.FIRST_JOIN,
                    Map.of("player", record.name(), "uuid", record.uuid().toString()));
        }
        if (plugin.stopping()) {
            // A disabled plugin cannot schedule; the join is stored, only the event is skipped.
            plugin.log().debug("The join of " + record.name() + " was saved during shutdown; "
                    + "PlayerJoinRecordedEvent is not fired for it");
            return;
        }
        plugin.scheduler().runGlobal(() -> plugin.getServer().getPluginManager().callEvent(
                new PlayerJoinRecordedEvent(record.uuid(), record.name(), record.joins(), saved.firstJoin(),
                        saved.late())));
    }

    /** The player's thread. */
    private void welcomeBack(Player player, PlayerRecord record) {
        if (player.isOnline() && plugin.settings().seen().welcomeBack()) {
            plugin.text().send(player, plugin.messages().get("welcome-back"),
                    Messages.placeholders("player", player.getName(), "joins", String.valueOf(record.joins())));
        }
    }
}
