package sh.pcx.xhomes.bukkit.spigot;

import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.platform.CommandRegistry;
import sh.pcx.xhomes.bukkit.platform.Platform;
import sh.pcx.xhomes.bukkit.platform.PlatformFactory;
import sh.pcx.xhomes.bukkit.platform.PlatformType;
import sh.pcx.xhomes.bukkit.platform.Scheduler;
import sh.pcx.xhomes.bukkit.platform.SpigotScheduler;
import sh.pcx.xhomes.bukkit.platform.Text;

/** Spigot. Loaded by name from {@link Platform#create}. */
public final class SpigotPlatformFactory implements PlatformFactory {

    @Override
    public Platform create(Plugin plugin, PlatformType type) {
        SpigotScheduler scheduler = new SpigotScheduler(plugin);
        SpigotText text = new SpigotText(plugin);
        CommandRegistry commands = SpigotCommandRegistry.create(plugin.getServer(), plugin.getLogger()::warning);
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
        };
    }
}
