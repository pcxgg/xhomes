package sh.pcx.xhomes.bukkit.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.platform.Scheduler;
import sh.pcx.xhomes.bukkit.platform.TaskHandle;

/**
 * Test kit: the rules of {@link Scheduler}, checked against every implementation (the Paper/Folia
 * one and the Spigot one). Subclasses supply the implementation.
 */
public abstract class SchedulerContract {

    protected ServerMock server;
    protected Plugin plugin;
    protected Scheduler scheduler;
    private final List<String> ran = new ArrayList<>();

    protected abstract Scheduler create(Plugin plugin);

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        scheduler = create(plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void globalTasksRunOnALaterTick() {
        scheduler.runGlobal(() -> ran.add("now"));
        scheduler.runGlobalLater(() -> ran.add("later"), 5);
        assertEquals(List.of(), ran, "never inline");

        server.getScheduler().performOneTick();
        assertEquals(List.of("now"), ran);
        server.getScheduler().performTicks(4);
        assertEquals(List.of("now", "later"), ran);
    }

    @Test
    public void aDelayBelowOneRunsNextTick() {
        scheduler.runGlobalLater(() -> ran.add("zero"), 0);
        server.getScheduler().performOneTick();
        assertEquals(List.of("zero"), ran);
    }

    @Test
    public void timersRepeatUntilCancelled() {
        TaskHandle timer = scheduler.runGlobalTimer(() -> ran.add("tick"), 1, 2);
        server.getScheduler().performTicks(5);
        assertEquals(3, ran.size());
        timer.cancel();
        assertTrue(timer.isCancelled());
        server.getScheduler().performTicks(5);
        assertEquals(3, ran.size());
    }

    @Test
    public void entityTasksRunForAnOnlinePlayer() {
        PlayerMock player = server.addPlayer();
        scheduler.runForEntityLater(player, () -> ran.add("task"), () -> ran.add("retired"), 3);
        server.getScheduler().performTicks(3);
        assertEquals(List.of("task"), ran);
    }

    @Test
    public void entityTasksRetireWhenThePlayerLeft() {
        PlayerMock player = server.addPlayer();
        scheduler.runForEntity(player, () -> ran.add("task"), () -> ran.add("retired"));
        player.disconnect();
        server.getScheduler().performTicks(2);
        assertEquals(List.of("retired"), ran);
    }

    @Test
    public void cancelledTasksDoNotRun() {
        TaskHandle handle = scheduler.runGlobalLater(() -> ran.add("x"), 2);
        handle.cancel();
        server.getScheduler().performTicks(3);
        assertEquals(List.of(), ran);
    }

    @Test
    public void cancelAllStopsEverything() {
        PlayerMock player = server.addPlayer();
        scheduler.runGlobalLater(() -> ran.add("global"), 2);
        scheduler.runGlobalTimer(() -> ran.add("timer"), 2, 2);
        scheduler.runForEntityLater(player, () -> ran.add("entity"), () -> ran.add("retired"), 2);
        scheduler.runAtLocation(player.getLocation(), () -> ran.add("region"));
        scheduler.cancelAll();
        server.getScheduler().performTicks(5);
        player.disconnect();
        server.getScheduler().performTicks(5);
        assertEquals(List.of(), ran);
    }

    @Test
    public void asyncTasksRunOffTheMainThread() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        Thread main = Thread.currentThread();
        boolean[] offMain = new boolean[1];
        scheduler.runAsync(() -> {
            offMain[0] = Thread.currentThread() != main;
            done.countDown();
        });
        for (int i = 0; i < 100 && done.getCount() > 0; i++) {
            server.getScheduler().performOneTick();
            done.await(10, TimeUnit.MILLISECONDS);
        }
        assertTrue(done.await(1, TimeUnit.SECONDS));
        assertTrue(offMain[0]);
    }

    @Test
    public void nothingIsScheduledOnceThePluginIsDisabled() {
        server.getPluginManager().disablePlugin(plugin);
        PlayerMock player = server.addPlayer();
        assertSame(TaskHandle.NONE, scheduler.runGlobal(() -> ran.add("global")));
        assertSame(TaskHandle.NONE, scheduler.runForEntity(player, () -> ran.add("task"), () -> ran.add("retired")));
        server.getScheduler().performTicks(2);
        assertEquals(List.of("retired"), ran, "the retired callback still tells the caller");
    }
}
