package sh.pcx.xhomes.bukkit.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.bukkit.platform.Scheduler;
import sh.pcx.xhomes.bukkit.platform.SchedulerContractTest;

/** The shared scheduler rules against the Paper/Folia implementation. */
class PaperSchedulerContractTest extends SchedulerContractTest {

    @Override
    protected Scheduler create(Plugin plugin) {
        return new PaperScheduler(plugin);
    }

    @Test
    void anEntityTaskWithoutARetiredCallbackIsForgottenWhenTheEntityIsRetired() {
        PaperScheduler paper = (PaperScheduler) scheduler;
        World world = server.addSimpleWorld("world");
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        paper.runForEntityLater(zombie, () -> { }, null, 2);
        assertEquals(1, paper.outstanding());

        // The server retires the entity: only the retired callback runs, never the task.
        zombie.remove();
        server.getScheduler().performTicks(3);

        assertEquals(0, paper.outstanding(), "a retired task must not hold on to the entity");
    }
}
