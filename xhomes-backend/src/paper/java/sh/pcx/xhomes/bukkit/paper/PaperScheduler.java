package sh.pcx.xhomes.bukkit.paper;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.platform.Scheduler;
import sh.pcx.xhomes.bukkit.platform.TaskHandle;

/**
 * {@link Scheduler} on Paper's region-aware schedulers. They exist on every Paper since 1.20
 * and are required on Folia, so Paper and Folia share this one implementation.
 *
 * <p>The global and async schedulers can cancel all of a plugin's tasks, but the region and
 * entity schedulers cannot, so every task is tracked here until it has run, and
 * {@link #cancelAll()} cancels the ones still outstanding. Each task also checks its own
 * cancelled flag before running, so a cancelled task never runs even where the server's
 * cancel is late or unavailable.
 */
final class PaperScheduler implements Scheduler {

    private final Plugin plugin;
    private final Set<Tracked> outstanding = ConcurrentHashMap.newKeySet();

    PaperScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    /** One scheduled task: the server's handle and this plugin's own cancelled flag. */
    private final class Tracked implements TaskHandle {
        private final boolean repeating;
        private volatile ScheduledTask task;
        private volatile boolean cancelled;

        Tracked(boolean repeating) {
            this.repeating = repeating;
        }

        /** Runs {@code body} unless cancelled; a one-shot task is then done. */
        void run(Runnable body) {
            if (cancelled) {
                return;
            }
            if (!repeating) {
                outstanding.remove(this);
            }
            body.run();
        }

        @Override
        public void cancel() {
            cancelled = true;
            outstanding.remove(this);
            ScheduledTask scheduled = task;
            if (scheduled != null) {
                try {
                    scheduled.cancel();
                } catch (RuntimeException e) {
                    // Some implementations cannot cancel; the flag keeps the task from running.
                }
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }

    private interface Submit {
        ScheduledTask submit(Consumer<ScheduledTask> body);
    }

    /** Schedules through {@code submit} and tracks the task; NONE when that is not possible. */
    private TaskHandle schedule(boolean repeating, Runnable task, Submit submit) {
        if (!plugin.isEnabled()) {
            return TaskHandle.NONE;
        }
        Tracked tracked = new Tracked(repeating);
        outstanding.add(tracked);
        try {
            tracked.task = submit.submit(t -> tracked.run(task));
        } catch (IllegalPluginAccessException e) {
            outstanding.remove(tracked);
            return TaskHandle.NONE;
        }
        return tracked;
    }

    @Override
    public TaskHandle runGlobal(Runnable task) {
        return runGlobalLater(task, 1);
    }

    @Override
    public TaskHandle runGlobalLater(Runnable task, long delayTicks) {
        return schedule(false, task,
                body -> Bukkit.getGlobalRegionScheduler().runDelayed(plugin, body, Math.max(1, delayTicks)));
    }

    @Override
    public TaskHandle runGlobalTimer(Runnable task, long delayTicks, long periodTicks) {
        return schedule(true, task, body -> Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, body,
                Math.max(1, delayTicks), Math.max(1, periodTicks)));
    }

    @Override
    public TaskHandle runAsync(Runnable task) {
        return schedule(false, task, body -> Bukkit.getAsyncScheduler().runNow(plugin, body));
    }

    @Override
    public TaskHandle runAtLocation(Location location, Runnable task) {
        return schedule(false, task, body -> Bukkit.getRegionScheduler().runDelayed(plugin, location, body, 1));
    }

    @Override
    public TaskHandle runForEntity(Entity entity, Runnable task, Runnable retired) {
        return runForEntityLater(entity, task, retired, 1);
    }

    @Override
    public TaskHandle runForEntityLater(Entity entity, Runnable task, Runnable retired, long delayTicks) {
        Tracked tracked = null;
        if (plugin.isEnabled()) {
            Tracked created = new Tracked(false);
            outstanding.add(created);
            // Always given, so a task the server retires instead of running (the entity was
            // removed) leaves the outstanding set and does not keep the entity reachable.
            Runnable onRetired = () -> created.run(retired == null ? () -> { } : retired);
            try {
                // A player who left counts as retired even where the entity is not removed yet,
                // the same rule as on Spigot.
                created.task = entity.getScheduler().runDelayed(plugin, t -> created.run(() -> {
                    if (entity instanceof Player player && !player.isOnline()) {
                        if (retired != null) {
                            retired.run();
                        }
                    } else {
                        task.run();
                    }
                }), onRetired, Math.max(1, delayTicks));
            } catch (IllegalPluginAccessException e) {
                created.task = null;
            }
            if (created.task != null) {
                tracked = created;
            } else {
                outstanding.remove(created);
            }
        }
        if (tracked == null) {
            // The entity is already removed (or the plugin is disabled): Paper does not call
            // the retired callback in that case.
            if (retired != null) {
                retired.run();
            }
            return TaskHandle.NONE;
        }
        return tracked;
    }

    @Override
    public void cancelAll() {
        for (Tracked tracked : outstanding.toArray(new Tracked[0])) {
            tracked.cancel();
        }
        Bukkit.getGlobalRegionScheduler().cancelTasks(plugin);
        Bukkit.getAsyncScheduler().cancelTasks(plugin);
    }

    /** Tasks scheduled and not yet run or cancelled; for tests. */
    int outstanding() {
        return outstanding.size();
    }
}
