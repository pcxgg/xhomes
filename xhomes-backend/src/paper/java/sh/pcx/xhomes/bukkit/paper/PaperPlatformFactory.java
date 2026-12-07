package sh.pcx.xhomes.bukkit.paper;

import java.util.Set;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.platform.AsyncCompleter;
import sh.pcx.xhomes.bukkit.platform.CommandRegistry;
import sh.pcx.xhomes.bukkit.platform.Platform;
import sh.pcx.xhomes.bukkit.platform.PlatformFactory;
import sh.pcx.xhomes.bukkit.platform.PlatformType;
import sh.pcx.xhomes.bukkit.platform.Scheduler;
import sh.pcx.xhomes.bukkit.platform.Text;

/** Paper and Folia. Loaded by name from {@link Platform#create}. */
public final class PaperPlatformFactory implements PlatformFactory {

    @Override
    public Platform create(Plugin plugin, PlatformType type) {
        PaperScheduler scheduler = new PaperScheduler(plugin);
        PaperText text = new PaperText();
        PaperCommandRegistry commands = new PaperCommandRegistry(plugin, scheduler);
        return new Platform() {
            @Override
            public PlatformType type() {
                return type;
            }

            @Override
            public Scheduler scheduler() {
                return scheduler;
            }

            @Override
            public Text text() {
                return text;
            }

            @Override
            public CommandRegistry commands() {
                return commands;
            }

            @Override
            public boolean isStopping() {
                try {
                    return plugin.getServer().isStopping();
                } catch (RuntimeException e) {
                    // Server implementations without the method (test servers).
                    return false;
                }
            }

            @Override
            public void teleport(Player player, Location to, Runnable then) {
                java.util.concurrent.CompletableFuture<Boolean> moving;
                try {
                    moving = player.teleportAsync(to);
                } catch (RuntimeException e) {
                    // Server implementations without asynchronous teleports (test servers);
                    // every real Paper and Folia server has them.
                    player.teleport(to);
                    then.run();
                    return;
                }
                moving.whenComplete((moved, error) -> scheduler.runForEntity(player, then, null));
            }

            @Override
            public void enableAsyncCompletion(Plugin owner, AsyncCompleter completer, Set<String> labels) {
                owner.getServer().getPluginManager().registerEvents(new AsyncCompletion(completer, labels,
                        owner.getName().toLowerCase(java.util.Locale.ROOT)), owner);
            }
        };
    }
}
