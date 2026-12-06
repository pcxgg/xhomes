package sh.pcx.xhomes.bukkit.platform;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * {@link Scheduler} on the Bukkit scheduler: everything but async work runs on the one main
 * thread. Used on Spigot; Paper and Folia use the region-aware scheduler instead.
 */
public final class SpigotScheduler implements Scheduler {

    private final Plugin plugin;

    public SpigotScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public TaskHandle runGlobal(Runnable task) {
        return runGlobalLater(task, 1);
    }

    @Override
    public TaskHandle runGlobalLater(Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) {
            return TaskHandle.NONE;
        }
        try {
            return wrap(Bukkit.getScheduler().runTaskLater(plugin, task, Math.max(1, delayTicks)));
        } catch (IllegalPluginAccessException e) {
            return TaskHandle.NONE;
        }
    }

    @Override
    public TaskHandle runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
        if (!plugin.isEnabled()) {
            return TaskHandle.NONE;
        }
        try {
            return wrap(Bukkit.getScheduler().runTaskTimer(plugin, task, Math.max(1, delayTicks),
                    Math.max(1, periodTicks)));
        } catch (IllegalPluginAccessException e) {
            return TaskHandle.NONE;
        }
    }

    @Override
    public TaskHandle runAsync(Runnable task) {
        if (!plugin.isEnabled()) {
            return TaskHandle.NONE;
        }
        try {
            return wrap(Bukkit.getScheduler().runTaskAsynchronously(plugin, task));
        } catch (IllegalPluginAccessException e) {
            return TaskHandle.NONE;
        }
    }

    @Override
    public TaskHandle runAtLocation(Location location, Runnable task) {
        return runGlobal(task);
    }

    @Override
    public TaskHandle runForEntity(Entity entity, Runnable task, Runnable retired) {
        return runForEntityLater(entity, task, retired, 1);
    }

    @Override
    public TaskHandle runForEntityLater(Entity entity, Runnable task, Runnable retired, long delayTicks) {
        TaskHandle handle = runGlobalLater(() -> {
            if (isPresent(entity)) {
                task.run();
            } else if (retired != null) {
                retired.run();
            }
        }, delayTicks);
        if (handle == TaskHandle.NONE && retired != null) {
            retired.run();
        }
        return handle;
    }

    /** A player counts while online, also while dead; other entities while valid. */
    static boolean isPresent(Entity entity) {
        return entity instanceof Player player ? player.isOnline() : entity.isValid();
    }

    @Override
    public void cancelAll() {
        Bukkit.getScheduler().cancelTasks(plugin);
    }

    private static TaskHandle wrap(BukkitTask task) {
        return new TaskHandle() {
            @Override
            public void cancel() {
                task.cancel();
            }

            @Override
            public boolean isCancelled() {
                return task.isCancelled();
            }
        };
    }
}
