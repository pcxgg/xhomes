package sh.pcx.xhomes.bukkit.platform;

import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/**
 * Where code runs. On Spigot every method maps onto the Bukkit scheduler (one main thread);
 * on Paper and Folia onto the global-region, region, entity and async schedulers.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>Touch a player or entity (game mode, kick, inventory, teleport) only from
 *       {@link #runForEntity}, or from an event handler of that entity.</li>
 *   <li>Touch blocks or a location only from {@link #runAtLocation}.</li>
 *   <li>Fire Bukkit events, read {@code Bukkit.getPlayer}/{@code getOnlinePlayers} and change
 *       server-wide state from {@link #runGlobal}.</li>
 *   <li>Never do JDBC or other blocking I/O on any of these: the DataService storage thread
 *       does all database work.</li>
 *   <li>Every method may be called from any thread. Delays are in ticks; a delay below 1
 *       runs on the next tick.</li>
 *   <li>Calls after the plugin was disabled are ignored and return {@link TaskHandle#NONE}.</li>
 * </ul>
 */
public interface Scheduler {

    /** Runs on the main thread (Spigot/Paper) or the global region (Folia), next tick. */
    TaskHandle runGlobal(Runnable task);

    TaskHandle runGlobalLater(Runnable task, long delayTicks);

    TaskHandle runGlobalTimer(Runnable task, long delayTicks, long periodTicks);

    /** Runs off every game thread. */
    TaskHandle runAsync(Runnable task);

    /** Runs on the thread owning the region of {@code location}. */
    TaskHandle runAtLocation(Location location, Runnable task);

    /**
     * Runs on the thread owning {@code entity}, next tick.
     *
     * @param retired runs instead (possibly on another thread) when the entity was removed or
     *                the player left before the task could run; may be null
     */
    TaskHandle runForEntity(Entity entity, Runnable task, Runnable retired);

    TaskHandle runForEntityLater(Entity entity, Runnable task, Runnable retired, long delayTicks);

    /**
     * Runs where a reply to {@code sender} may touch the sender: the player's entity thread,
     * otherwise the global thread.
     */
    default TaskHandle runFor(CommandSender sender, Runnable task) {
        if (sender instanceof Player player) {
            return runForEntity(player, task, null);
        }
        return runGlobal(task);
    }

    /** Cancels every task this plugin scheduled. Called on disable. */
    void cancelAll();
}
