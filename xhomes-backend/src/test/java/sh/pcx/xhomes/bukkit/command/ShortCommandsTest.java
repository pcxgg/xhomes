package sh.pcx.xhomes.bukkit.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.PluginTestSupport;

/** The short player commands of {@code short-commands} in config.yml: /home, /sethome, /delhome and /homes. */
class ShortCommandsTest extends PluginTestSupport {

    /** Another plugin's command, to take a name with. */
    private static final class Taken extends Command implements PluginIdentifiableCommand {
        private final Plugin owner;

        Taken(String name, Plugin owner) {
            super(name);
            this.owner = owner;
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            sender.sendMessage("the other plugin's " + label);
            return true;
        }

        @Override
        public Plugin getPlugin() {
            return owner;
        }
    }

    private Command command(String label) {
        return server.getCommandMap().getCommand(label);
    }

    private List<String> reloadWith(UnaryOperator<String> edit) throws IOException {
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, edit.apply(Files.readString(config)));
        consoleLines();
        console("xh reload");
        return consoleLines();
    }

    /** Runs a command as the player and returns what they were sent once something arrived. */
    private List<String> run(PlayerMock player, String line) {
        lines(player);
        player.performCommand(line);
        List<String> received = new ArrayList<>();
        await("an answer to /" + line, () -> received.addAll(lines(player)) && !received.isEmpty());
        return received;
    }

    private Location place(double x, double y, double z) {
        return new Location(server.getWorld("world"), x, y, z, 0f, 0f);
    }

    @Test
    void theShortCommandsAreRegisteredOnceTheServerRuns() {
        assertEquals(List.of("home", "sethome", "delhome", "homes"), plugin.shortCommands().labels());
        for (String label : List.of("home", "sethome", "delhome", "homes")) {
            assertTrue(command(label) instanceof ShortCommand, label + ": " + command(label));
            assertTrue(command("XHomes".toLowerCase(Locale.ROOT) + ":" + label) instanceof ShortCommand,
                    label + " with the plugin's prefix too");
        }
    }

    @Test
    void sethomeHomeHomesAndDelhomeRunTheirSubcommands() {
        PlayerMock alice = server.addPlayer("Alice");
        alice.teleport(place(10.5, 70, -3.5));

        assertEquals(List.of("Home base set. (1/3)"), run(alice, "sethome Base"));
        assertEquals(List.of("Home home set. (2/3)"), run(alice, "sethome"));
        awaitSaved();
        alice.teleport(place(500, 64, 500));

        assertEquals(List.of("Welcome to base."), run(alice, "home base"));
        assertEquals(place(10.5, 70, -3.5), alice.getLocation());
        assertEquals(List.of("Your homes (2/3): base, home"), run(alice, "homes"));
        assertEquals(List.of("Home base deleted."), run(alice, "delhome base"));
        assertEquals(List.of("Your homes (1/3): home"), run(alice, "homes"));
    }

    @Test
    void theirUsageAndConsoleAnswerNameTheShortCommand() {
        console("delhome");
        assertEquals(List.of("Only a player can use this command."), consoleLines());

        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(List.of("Usage: /delhome <name>"), run(alice, "delhome"));
        assertEquals(List.of("Usage: /sethome [name]"), run(alice, "sethome a b"));
        assertEquals(List.of("Usage: /home [name]"), run(alice, "home a b"));
    }

    @Test
    void withoutHomesTheyPointToSethome() throws IOException {
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(List.of("You have no homes yet. Set one with /sethome <name>."), run(alice, "home"));
        assertEquals(List.of("You have no homes yet. Set one with /sethome <name>."), run(alice, "homes"));
        assertEquals(List.of("You have no homes yet. Set one with /xh set <name>."), run(alice, "xh list"));

        reloadWith(text -> text.replace("    name: \"sethome\"", "    name: \"seth\""));
        assertEquals(List.of("You have no homes yet. Set one with /seth <name>."), run(alice, "homes"));

        reloadWith(text -> text.replace("  set:\n    enabled: true", "  set:\n    enabled: false"));
        assertEquals(List.of("You have no homes yet. Set one with /xh set <name>."), run(alice, "homes"));
    }

    @Test
    void theyHaveTheSubcommandsPermissions() {
        PlayerMock alice = server.addPlayer("Alice");
        alice.addAttachment(plugin, "xhomes.set", false);

        assertEquals(List.of("You don't have permission to do that."), run(alice, "sethome a"));
        assertEquals("xhomes.home", command("home").getPermission());
        assertEquals("xhomes.set", command("sethome").getPermission());
        assertEquals("xhomes.delete", command("delhome").getPermission());
        assertEquals("xhomes.list", command("homes").getPermission());
    }

    @Test
    void homeAndDelhomeCompleteThePlayersHomes() {
        PlayerMock alice = server.addPlayer("Alice");
        run(alice, "sethome base");
        run(alice, "sethome barn");
        run(alice, "sethome mine");

        assertEquals(List.of("barn", "base"), command("home").tabComplete(alice, "home", new String[] {"ba"}));
        assertEquals(List.of("barn", "base"), command("delhome").tabComplete(alice, "delhome", new String[] {"ba"}));
        assertEquals(List.of(), command("sethome").tabComplete(alice, "sethome", new String[] {"ba"}));
        assertEquals(List.of(), command("homes").tabComplete(alice, "homes", new String[] {""}));
    }

    @Test
    void aReloadRenamesOneAndGivesItAliases() throws IOException {
        List<String> lines = reloadWith(text -> text.replace("    name: \"home\"\n    aliases: []",
                "    name: \"h\"\n    aliases: [\"gohome\"]"));

        assertEquals(List.of("xHomes reloaded."), lines);
        assertNull(command("home"), "the old name is gone");
        assertTrue(command("h") instanceof ShortCommand);
        assertTrue(command("gohome") instanceof ShortCommand);
        assertEquals(List.of("h", "gohome", "sethome", "delhome", "homes"), plugin.shortCommands().labels());

        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(List.of("Usage: /gohome [name]"), run(alice, "gohome a b"));
    }

    @Test
    void aReloadCanSwitchOneOff() throws IOException {
        reloadWith(text -> text.replace("  delete:\n    enabled: true", "  delete:\n    enabled: false"));

        assertNull(command("delhome"));
        assertEquals(List.of("home", "sethome", "homes"), plugin.shortCommands().labels());
    }

    @Test
    void aNameAnotherPluginHasIsLeftToItAndReported() throws IOException {
        Plugin other = MockBukkit.createMockPlugin("Other");
        Taken taken = new Taken("warp", other);
        server.getCommandMap().register("other", taken);

        List<String> lines = reloadWith(text -> text.replace("    name: \"home\"", "    name: \"warp\""));

        assertEquals(List.of("xHomes reloaded.", "config.yml: short-commands.home: /warp is already a "
                + "command of Other, so it is not registered; give it another name in config.yml"), lines);
        assertSame(taken, command("warp"));
        assertEquals(List.of("sethome", "delhome", "homes"), plugin.shortCommands().labels());
    }

    @Test
    void anAliasAnotherCommandHasIsSkippedAndTheRestRegistered() throws IOException {
        List<String> lines = reloadWith(text -> text.replace("    name: \"homes\"\n    aliases: []",
                "    name: \"homes\"\n    aliases: [\"xh\", \"hl\"]"));

        assertTrue(lines.contains("config.yml: short-commands.list.aliases: /xh is already a command of "
                + "XHomes itself, so that alias is not registered"), lines.toString());
        assertEquals(List.of("home", "sethome", "delhome", "homes", "hl"), plugin.shortCommands().labels());
        assertTrue(command("xh") instanceof org.bukkit.command.PluginCommand, "the root alias is untouched");
    }

    @Test
    void disablingThePluginRemovesThem() {
        server.getPluginManager().disablePlugin(plugin);

        for (String label : List.of("home", "sethome", "delhome", "homes")) {
            assertNull(command(label), label);
            assertNull(command("XHomes".toLowerCase(Locale.ROOT) + ":" + label), label);
        }
    }
}
