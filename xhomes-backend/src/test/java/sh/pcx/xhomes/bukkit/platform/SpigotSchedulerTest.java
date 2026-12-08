package sh.pcx.xhomes.bukkit.platform;

import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.testkit.SchedulerContract;

class SpigotSchedulerTest extends SchedulerContract {

    @Override
    protected Scheduler create(Plugin plugin) {
        return new SpigotScheduler(plugin);
    }
}
