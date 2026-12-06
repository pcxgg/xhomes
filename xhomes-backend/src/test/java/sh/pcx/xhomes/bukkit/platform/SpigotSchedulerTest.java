package sh.pcx.xhomes.bukkit.platform;

import org.bukkit.plugin.Plugin;

class SpigotSchedulerTest extends SchedulerContractTest {

    @Override
    protected Scheduler create(Plugin plugin) {
        return new SpigotScheduler(plugin);
    }
}
