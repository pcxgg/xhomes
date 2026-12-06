package sh.pcx.xhomes.bukkit.sample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.PluginTestSupport;
import sh.pcx.xhomes.bukkit.event.PlayerJoinRecordedEvent;
import sh.pcx.xhomes.bukkit.listener.PlayerListener;
import sh.pcx.xhomes.common.service.PluginLog;
import sh.pcx.xhomes.common.storage.SqlDataStorage;

// TEMPLATE-SAMPLE: the sample feature's end-to-end unit test. Replace it with your feature's.

/** The sample feature: joins are recorded, shown by /xh seen, a placeholder and an event. */
class SeenFeatureTest extends PluginTestSupport {

    private List<PlayerJoinRecordedEvent> recordEvents() {
        List<PlayerJoinRecordedEvent> fired = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(PlayerJoinRecordedEvent event) {
                fired.add(event);
            }
        }, plugin);
        return fired;
    }

    @Test
    void aJoinIsRecordedSavedAndAnnouncedWithAnEvent() {
        List<PlayerJoinRecordedEvent> fired = recordEvents();

        PlayerMock alice = server.addPlayer("Alice");
        awaitSaved();
        await("the event", () -> !fired.isEmpty());

        assertEquals(1, plugin.data().player(alice.getUniqueId()).orElseThrow().joins());
        assertEquals(1, fired.size());
        assertEquals("Alice", fired.get(0).getPlayerName());
        assertTrue(fired.get(0).isFirstJoin());
        assertFalse(fired.get(0).isLate());
    }

    @Test
    void aReturningPlayerIsWelcomedBackWithTheirJoinCount() {
        PlayerMock alice = server.addPlayer("Alice");
        awaitSaved();
        lines(alice);
        alice.disconnect();
        alice.reconnect();

        List<String> received = new ArrayList<>();
        await("the welcome", () -> received.addAll(lines(alice)) && !received.isEmpty());
        assertEquals(List.of("Welcome back, Alice! This is join number 2."), received);
    }

    @Test
    void aKnownPlayerTheCacheDoesNotHoldYetIsWelcomedBackNotAnnouncedAsNew() throws Exception {
        // Bob is in the database (say, written by another server sharing it) but not in this
        // server's cache, which next refreshes in 30 seconds.
        UUID bobId = UUID.randomUUID();
        SqlDataStorage other = new SqlDataStorage(plugin.settings().storage(), plugin.getDataFolder().toPath(), false,
                line -> { }, "other-server");
        other.init();
        other.recordJoin(bobId, "Bob", 1000);
        other.recordJoin(bobId, "Bob", 2000);
        other.close();
        List<PlayerJoinRecordedEvent> fired = recordEvents();

        PlayerMock bob = new PlayerMock(server, "Bob", bobId);
        server.addPlayer(bob);
        await("the event", () -> !fired.isEmpty());

        assertEquals(3, fired.get(0).getJoins());
        assertFalse(fired.get(0).isFirstJoin());
        assertEquals(3, plugin.data().player(bobId).orElseThrow().joins(), "the cache is corrected");
        List<String> received = new ArrayList<>();
        await("the welcome", () -> received.addAll(lines(bob)) && !received.isEmpty());
        assertEquals(List.of("Welcome back, Bob! This is join number 3."), received);
    }

    @Test
    void aKnownPlayerWhoseLastJoinWasStampedAheadOfThisServersClockIsNotAnnouncedAsNew() throws Exception {
        // Another server sharing the database, its clock an hour ahead, recorded Dave's only join.
        UUID daveId = UUID.randomUUID();
        SqlDataStorage other = new SqlDataStorage(plugin.settings().storage(), plugin.getDataFolder().toPath(), false,
                line -> { }, "other-server");
        other.init();
        other.recordJoin(daveId, "Dave", System.currentTimeMillis() + 3_600_000);
        other.close();
        List<PlayerJoinRecordedEvent> fired = recordEvents();

        PlayerMock dave = new PlayerMock(server, "Dave", daveId);
        server.addPlayer(dave);
        await("the event", () -> !fired.isEmpty());

        assertFalse(fired.get(0).isFirstJoin(), "the row was there before this join");
        List<String> received = new ArrayList<>();
        await("the welcome", () -> received.addAll(lines(dave)) && !received.isEmpty());
        assertTrue(received.get(0).startsWith("Welcome back, Dave!"), String.valueOf(received));
    }

    /**
     * Restarts the plugin on a database it cannot open (a regular file where the SQLite file's
     * folder should be), retrying every second; {@link #repairDatabase()} undoes it.
     */
    private void breakDatabase() throws Exception {
        Files.writeString(plugin.getDataFolder().toPath().resolve("blocker"), "not a folder");
        server.getPluginManager().disablePlugin(plugin);
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("file: \"data.db\"", "file: \"blocker/data.db\"")
                .replace("retry-interval-seconds: 10", "retry-interval-seconds: 1"));
        server.getPluginManager().enablePlugin(plugin);
        await("the database failure", () -> plugin.data().status().lastError() != null);
    }

    private void repairDatabase() throws Exception {
        Path blocker = plugin.getDataFolder().toPath().resolve("blocker");
        Files.delete(blocker);
        Files.createDirectory(blocker);
    }

    private void tick(int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            server.getScheduler().performOneTick();
        }
    }

    @Test
    void whileTheDatabaseIsUnreachableAJoinIsNeitherAnnouncedNorTakenForAFirstOne() throws Exception {
        breakDatabase();
        List<PlayerJoinRecordedEvent> fired = recordEvents();

        PlayerMock carol = server.addPlayer("Carol");
        tick(20);

        assertTrue(fired.isEmpty(), "no event: nobody knows whether this was a first join");
        assertTrue(lines(carol).isEmpty(), "no welcome back either");
        assertEquals(1, plugin.data().status().pendingWrites(), "the join waits for the database");
    }

    @Test
    void whileTheDatabaseIsUnreachableAPlayerTheCacheKnowsIsStillWelcomedBack() throws Exception {
        breakDatabase();
        PlayerMock carol = server.addPlayer("Carol");
        tick(20);
        assertTrue(lines(carol).isEmpty(), "the cache did not know Carol before this join");
        carol.disconnect();

        carol.reconnect();

        List<String> received = new ArrayList<>();
        await("the welcome", () -> received.addAll(lines(carol)) && !received.isEmpty());
        assertEquals(List.of("Welcome back, Carol! This is join number 2."), received);
        assertEquals(2, plugin.data().status().pendingWrites(), "both joins wait for the database");
    }

    @Test
    void aJoinMadeWhileTheDatabaseWasUnreachableIsAnnouncedOnceWhenItIsSaved() throws Exception {
        breakDatabase();
        List<PlayerJoinRecordedEvent> fired = recordEvents();
        PlayerMock carol = server.addPlayer("Carol");
        tick(20);
        assertTrue(fired.isEmpty());

        repairDatabase();
        await("the event", () -> !fired.isEmpty());
        awaitSaved();
        tick(40);

        assertEquals(1, fired.size(), "announced once");
        assertEquals("Carol", fired.get(0).getPlayerName());
        assertTrue(fired.get(0).isFirstJoin(), "the database had never seen Carol");
        assertTrue(fired.get(0).isLate());
        assertTrue(lines(carol).isEmpty(), "no welcome back for a first join, late or not");
    }

    @Test
    void seenShowsAnOnlinePlayerAndAnOfflineOneFromTheDatabase() throws Exception {
        PlayerMock alice = server.addPlayer("Alice");
        awaitSaved();
        console("xh seen alice");
        assertTrue(consoleLines().get(0).startsWith("Alice is online now; joined 1 times"));

        alice.disconnect();
        // After a restart the record comes back from the database.
        restartWithConfig(text -> text);
        console("xh seen Alice");
        awaitConsole("was last seen");
        assertTrue(consoleLines().stream().anyMatch(line -> line.startsWith("Alice was last seen")
                && line.endsWith("ago; joined 1 times.")));
    }

    @Test
    void seenSaysSoWhenNobodyHadTheName() {
        console("xh seen Nobody");
        awaitConsole("No player called");
        assertTrue(consoleLines().contains("No player called Nobody has been seen here."));
    }

    @Test
    void theJoinsPlaceholderCountsTheRecordedJoins() {
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(Optional.of("1"), plugin.placeholders().resolve(alice.getUniqueId(), "joins"));
        assertEquals(Optional.of("0"), plugin.placeholders().resolve(java.util.UUID.randomUUID(), "JOINS"));
        assertEquals(Optional.empty(), plugin.placeholders().resolve(alice.getUniqueId(), "unknown"));
        assertEquals(Optional.empty(), plugin.placeholders().resolve(null, "joins"));
    }

    @Test
    void switchedOffTheFeatureRecordsNothingAndHidesItsSubcommand() throws Exception {
        restartWithConfig(text -> text.replace("seen:\n  # Record joins and answer /xh seen.\n  enabled: true",
                "seen:\n  enabled: false"));
        PlayerMock alice = server.addPlayer("Alice");

        assertTrue(plugin.data().player(alice.getUniqueId()).isEmpty());
        alice.performCommand("xh seen Alice");
        assertEquals(List.of("You don't have permission to do that."), lines(alice));
    }

    @Test
    void anExceptionInTheJoinFollowUpIsLoggedNotSwallowed() {
        List<String> logged = new ArrayList<>();
        PluginLog log = new PluginLog() {
            @Override
            public void info(String message) {
            }

            @Override
            public void warn(String message) {
            }

            @Override
            public void error(String message, Throwable error) {
                logged.add(message + ": " + error.getMessage());
            }

            @Override
            public void debug(String message) {
            }
        };
        CompletableFuture<Optional<String>> stored = new CompletableFuture<>();

        PlayerListener.logFailure(stored.thenAccept(row -> {
            throw new IllegalStateException("boom");
        }), log, "Could not answer the join of Alice");
        stored.complete(Optional.empty());

        assertEquals(List.of("Could not answer the join of Alice: boom"), logged);
    }
}
