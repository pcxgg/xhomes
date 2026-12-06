package sh.pcx.xhomes.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.command.XHomesCommand;
import sh.pcx.xhomes.bukkit.event.HomeDeletedEvent;
import sh.pcx.xhomes.bukkit.event.HomeSetEvent;
import sh.pcx.xhomes.bukkit.event.HomeTeleportEvent;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.storage.SqlDataStorage;

/** Homes through the whole plugin: set, teleport, list, delete, the limit per rank, the events. */
class HomesFeatureTest extends PluginTestSupport {

    /** Runs a command as the player and returns what they were sent once something arrived. */
    private List<String> run(PlayerMock player, String command) {
        lines(player);
        player.performCommand(command);
        List<String> received = new ArrayList<>();
        await("an answer to /" + command, () -> received.addAll(lines(player)) && !received.isEmpty());
        return received;
    }

    private Location place(double x, double y, double z) {
        return new Location(server.getWorld("world"), x, y, z, 90f, 15f);
    }

    /** Writes homes straight into the database, as another server sharing it would. */
    private void storeElsewhere(Home... homes) throws Exception {
        SqlDataStorage other = new SqlDataStorage(plugin.settings().storage(), plugin.getDataFolder().toPath(), false,
                line -> { }, "other-server");
        other.init();
        for (Home home : homes) {
            other.setHome(home, HomeLimits.UNLIMITED);
        }
        other.close();
    }

    private List<Event> record() {
        List<Event> fired = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(HomeSetEvent event) {
                fired.add(event);
            }

            @EventHandler
            public void on(HomeDeletedEvent event) {
                fired.add(event);
            }
        }, plugin);
        return fired;
    }

    @Test
    void aPlayerSetsANamedHomeAndTeleportsBackToIt() {
        PlayerMock alice = server.addPlayer("Alice");
        alice.teleport(place(10.5, 70, -3.5));

        assertEquals(List.of("Home base set. (1/3)"), run(alice, "xh set Base"));
        awaitSaved();
        alice.teleport(place(500, 64, 500));

        assertEquals(List.of("Welcome to base."), run(alice, "xh home BASE"));
        assertEquals(place(10.5, 70, -3.5), alice.getLocation());
    }

    @Test
    void withoutANameTheDefaultHomeIsMeant() {
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(List.of("You have no homes yet. Set one with /xh set <name>."), run(alice, "xh home"));

        assertEquals(List.of("Home home set. (1/3)"), run(alice, "xh set"));
        assertEquals(List.of("Welcome to home."), run(alice, "xh home"));
    }

    @Test
    void homesAreListedByNameWithTheCountAndTheLimit() {
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(List.of("You have no homes yet. Set one with /xh set <name>."), run(alice, "xh list"));

        run(alice, "xh set mine");
        run(alice, "xh set base");

        assertEquals(List.of("Your homes (2/3): base, mine"), run(alice, "xh list"));
    }

    @Test
    void aHomeOverTheLimitIsRefusedButAnExistingOneCanBeMoved() {
        PlayerMock alice = server.addPlayer("Alice");
        run(alice, "xh set a");
        run(alice, "xh set b");
        assertEquals(List.of("Home c set. (3/3)"), run(alice, "xh set c"));

        assertEquals(List.of("You have 3 of 3 homes. Delete one before setting another."), run(alice, "xh set d"));
        alice.teleport(place(42, 64, 42));
        assertEquals(List.of("Home a moved here."), run(alice, "xh set a"));
        assertEquals(42, plugin.data().home(alice.getUniqueId(), "a").orElseThrow().x());
        assertEquals(3, plugin.data().homes(alice.getUniqueId()).size());
    }

    @Test
    void aRankRaisesTheLimitForThePlayersWhoHoldItsPermission() throws Exception {
        restartWithConfig(text -> text.replace("default-limit: 3", "default-limit: 1")
                .replace("limits: {}", "limits:\n    vip: 2\n    mvp: 4"));
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        alice.addAttachment(plugin, "xhomes.limit.vip", true);

        assertEquals(List.of("Home a set. (1/1)"), run(bob, "xh set a"));
        assertEquals(List.of("You have 1 of 1 homes. Delete one before setting another."), run(bob, "xh set b"));
        assertEquals(List.of("Home a set. (1/2)"), run(alice, "xh set a"));
        assertEquals(List.of("Home b set. (2/2)"), run(alice, "xh set b"));
        assertEquals(List.of("You have 2 of 2 homes. Delete one before setting another."), run(alice, "xh set c"));

        alice.addAttachment(plugin, "xhomes.limit.mvp", true);
        assertEquals(List.of("Home c set. (3/4)"), run(alice, "xh set c"), "the highest rank counts");
    }

    @Test
    void operatorsDoNotGetARankOrTheBypassSilently() throws Exception {
        restartWithConfig(text -> text.replace("limits: {}", "limits:\n    vip: 50"));
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);

        Permission rank = server.getPluginManager().getPermission("xhomes.limit.vip");
        assertNotNull(rank, "registered, so permissions plugins can offer it");
        assertEquals(PermissionDefault.FALSE, rank.getDefault());
        assertEquals(3, plugin.homeLimit(admin));

        admin.addAttachment(plugin, "xhomes.bypass", true);
        assertEquals(HomeLimits.UNLIMITED, plugin.homeLimit(admin));
        assertEquals(List.of("Home a set. (1/unlimited)"), run(admin, "xh set a"));
    }

    @Test
    void aRankThatLeavesTheConfigStopsBeingAPermissionOnReload() throws Exception {
        restartWithConfig(text -> text.replace("limits: {}", "limits:\n    vip: 5"));
        assertNotNull(server.getPluginManager().getPermission("xhomes.limit.vip"));

        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("limits:\n    vip: 5", "limits:\n    elite: 9"));
        console("xh reload");

        assertNull(server.getPluginManager().getPermission("xhomes.limit.vip"));
        assertNotNull(server.getPluginManager().getPermission("xhomes.limit.elite"));
    }

    @Test
    void aLoweredLimitKeepsTheHomesAPlayerHasAndOnlyStopsNewOnes() throws Exception {
        PlayerMock alice = server.addPlayer("Alice");
        run(alice, "xh set a");
        run(alice, "xh set b");
        awaitSaved();
        UUID id = alice.getUniqueId();
        alice.disconnect();
        restartWithConfig(text -> text.replace("default-limit: 3", "default-limit: 1"));
        alice.reconnect();

        assertEquals(2, plugin.data().homes(id).size());
        assertEquals(List.of("Welcome to b."), run(alice, "xh home b"));
        assertEquals(List.of("You have 2 of 1 homes. Delete one before setting another."), run(alice, "xh set c"));
    }

    @Test
    void homesAnotherServerStoredCountTowardsTheLimitBeforeThisServersCacheHasThem() throws Exception {
        PlayerMock alice = server.addPlayer("Alice");
        UUID id = alice.getUniqueId();
        storeElsewhere(Home.create(id, "x", "world", 1, 2, 3, 0, 0, 1000), Home.create(id, "y", "world", 1, 2, 3, 0, 0, 1000),
                Home.create(id, "z", "world", 1, 2, 3, 0, 0, 1000));
        assertTrue(plugin.data().homes(id).isEmpty(), "the cache next refreshes in 30 seconds");

        assertEquals(List.of("You have 3 of 3 homes. Delete one before setting another."), run(alice, "xh set base"));
        assertEquals(List.of("x", "y", "z"), plugin.data().homes(id).stream().map(Home::name).toList(),
                "the cache is corrected");
    }

    @Test
    void aDeletedHomeIsGoneAndFreesAPlaceUnderTheLimit() {
        PlayerMock alice = server.addPlayer("Alice");
        run(alice, "xh set a");
        run(alice, "xh set b");
        run(alice, "xh set c");

        assertEquals(List.of("Home b deleted."), run(alice, "xh delete B"));
        assertEquals(List.of("You have no home called b."), run(alice, "xh home b"));
        assertEquals(List.of("You have no home called b."), run(alice, "xh del b"));
        assertEquals(List.of("Home d set. (3/3)"), run(alice, "xh set d"));
        assertEquals(List.of("Usage: /xh delete <name>"), run(alice, "xh delete"));
    }

    @Test
    void aNameThatIsNotUsableIsRefused() {
        PlayerMock alice = server.addPlayer("Alice");
        String refused = "A home name is up to 32 letters, digits, - or _.";

        assertEquals(List.of(refused), run(alice, "xh set <red>base"));
        assertEquals(List.of(refused), run(alice, "xh set " + "a".repeat(33)));
        assertEquals(List.of("Usage: /xh set [name]"), run(alice, "xh set my base"));
        assertTrue(plugin.data().homes(alice.getUniqueId()).isEmpty());
    }

    @Test
    void homesSurviveARestart() throws Exception {
        PlayerMock alice = server.addPlayer("Alice");
        alice.teleport(place(7.25, 80, 9.75));
        run(alice, "xh set base");
        awaitSaved();

        restartWithConfig(text -> text);

        Home home = plugin.data().home(alice.getUniqueId(), "base").orElseThrow();
        assertEquals("world", home.world());
        assertEquals(7.25, home.x());
        assertEquals(80, home.y());
        assertEquals(9.75, home.z());
        assertEquals(90f, home.yaw());
        assertEquals(15f, home.pitch());
    }

    @Test
    void aHomeInAWorldThatIsNotLoadedIsKeptAndThePlayerIsToldWhy() throws Exception {
        PlayerMock alice = server.addPlayer("Alice");
        storeElsewhere(Home.create(alice.getUniqueId(), "far", "gone_world", 1, 2, 3, 0, 0, 1000));
        restartWithConfig(text -> text);
        Location before = alice.getLocation();

        assertEquals(List.of("Your home far is in the world gone_world, which is not loaded on this server."),
                run(alice, "xh home far"));
        assertEquals(before, alice.getLocation());
        assertTrue(plugin.data().home(alice.getUniqueId(), "far").isPresent());
    }

    @Test
    void whileHomesHaveNotBeenReadFromTheDatabaseNothingIsClaimedAboutThem() throws Exception {
        // The database cannot be opened: a regular file where the SQLite file's folder should be.
        Files.writeString(plugin.getDataFolder().toPath().resolve("blocker"), "not a folder");
        server.getPluginManager().disablePlugin(plugin);
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("file: \"data.db\"", "file: \"blocker/data.db\""));
        server.getPluginManager().enablePlugin(plugin);
        await("the database failure", () -> plugin.data().status().lastError() != null);
        PlayerMock alice = server.addPlayer("Alice");

        String unavailable = "Homes are not available right now. Try again in a moment.";
        assertEquals(List.of(unavailable), run(alice, "xh list"), "not \"you have no homes\"");
        assertEquals(List.of(unavailable), run(alice, "xh set base"));
        assertEquals(List.of(unavailable), run(alice, "xh home base"));
        assertEquals(0, plugin.data().status().pendingWrites());
    }

    @Test
    void savedChangesAreAnnouncedWithEventsOnce() {
        List<Event> fired = record();
        PlayerMock alice = server.addPlayer("Alice");
        alice.teleport(place(1.5, 64, 2.5));

        run(alice, "xh set base");
        await("the set event", () -> fired.size() == 1);
        run(alice, "xh set base");
        await("the move event", () -> fired.size() == 2);
        run(alice, "xh delete base");
        await("the delete event", () -> fired.size() == 3);
        server.getScheduler().performTicks(40);

        HomeSetEvent set = (HomeSetEvent) fired.get(0);
        assertEquals(alice.getUniqueId(), set.getPlayerId());
        assertEquals("base", set.getHomeName());
        assertEquals("world", set.getWorldName());
        assertEquals(1.5, set.getX());
        assertTrue(set.isCreated());
        assertFalse(set.isLate());
        assertFalse(((HomeSetEvent) fired.get(1)).isCreated(), "a move");
        assertEquals("base", ((HomeDeletedEvent) fired.get(2)).getHomeName());
        assertEquals(3, fired.size(), "each change once");
    }

    @Test
    void anotherPluginCanCancelTheTeleport() {
        PlayerMock alice = server.addPlayer("Alice");
        alice.teleport(place(1, 64, 1));
        run(alice, "xh set base");
        alice.teleport(place(300, 64, 300));
        List<HomeTeleportEvent> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(HomeTeleportEvent event) {
                seen.add(event);
                event.setCancelled(true);
            }
        }, plugin);

        alice.performCommand("xh home base");
        await("the teleport event", () -> !seen.isEmpty());
        server.getScheduler().performTicks(5);

        assertEquals(place(300, 64, 300), alice.getLocation());
        assertEquals(place(1, 64, 1), seen.get(0).getDestination());
        assertEquals("base", seen.get(0).getHomeName());
        assertTrue(lines(alice).isEmpty(), "the plugin that cancels says why");
    }

    @Test
    void homeNamesAreCompletedForTheirOwner() {
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        run(alice, "xh set base");
        run(alice, "xh set barn");
        run(alice, "xh set mine");
        XHomesCommand command = new XHomesCommand(plugin);

        assertEquals(List.of("barn", "base"), command.complete(alice, new String[] {"home", "BA"}));
        assertEquals(List.of("barn", "base", "mine"), command.complete(alice, new String[] {"delete", ""}));
        assertEquals(List.of(), command.complete(alice, new String[] {"set", ""}));
        assertEquals(List.of(), command.complete(bob, new String[] {"home", ""}));
        assertEquals(List.of(), command.complete(server.getConsoleSender(), new String[] {"home", ""}));
    }

    @Test
    void thePlaceholdersShowAPlayersHomesAndLimit() {
        PlayerMock alice = server.addPlayer("Alice");
        run(alice, "xh set mine");
        run(alice, "xh set base");
        UUID id = alice.getUniqueId();

        assertEquals(Optional.of("2"), plugin.placeholders().resolve(id, "homes"));
        assertEquals(Optional.of("base, mine"), plugin.placeholders().resolve(id, "NAMES"));
        assertEquals(Optional.of("3"), plugin.placeholders().resolve(id, "limit"));
        assertEquals(Optional.of("0"), plugin.placeholders().resolve(UUID.randomUUID(), "homes"));
        assertEquals(Optional.of(""), plugin.placeholders().resolve(UUID.randomUUID(), "limit"), "offline");
        assertEquals(Optional.empty(), plugin.placeholders().resolve(id, "unknown"));
        assertEquals(Optional.empty(), plugin.placeholders().resolve(null, "homes"));
    }
}
