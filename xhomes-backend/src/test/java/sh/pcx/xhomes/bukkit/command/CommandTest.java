package sh.pcx.xhomes.bukkit.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.PluginTestSupport;

/** {@code /xhomes}: help, permissions, reload and info. */
class CommandTest extends PluginTestSupport {

    @Test
    void theHelpListsOnlyWhatTheSenderMayUse() {
        PlayerMock player = server.addPlayer("Alice");
        player.performCommand("xh");
        List<String> lines = lines(player);

        assertTrue(lines.get(0).contains("xHomes"), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("/xh home [name]")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("/xh delete <name>")), lines.toString());
        assertFalse(lines.stream().anyMatch(line -> line.contains("reload")), lines.toString());
    }

    @Test
    void theConsoleSeesEverySubcommand() {
        console("xhomes help");
        List<String> lines = consoleLines();
        assertTrue(lines.stream().anyMatch(line -> line.contains("/xhomes reload")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("/xhomes info")), lines.toString());
    }

    @Test
    void aSubcommandWithoutThePermissionIsRefused() {
        PlayerMock player = server.addPlayer("Alice");
        player.performCommand("xh reload");
        assertEquals(List.of("You don't have permission to do that."), lines(player));
    }

    @Test
    void anUnknownSubcommandPointsToTheHelp() {
        console("xh frobnicate");
        assertEquals(List.of("Unknown subcommand. Use /xh help."), consoleLines());
    }

    @Test
    void reloadAppliesTheNewConfigAndReportsBadValues() throws Exception {
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("debug: false", "debug: perhaps"));

        console("xh reload");

        List<String> lines = consoleLines();
        assertEquals("xHomes reloaded.", lines.get(0));
        assertTrue(lines.get(1).startsWith("config.yml: debug: 'perhaps'"), lines.toString());
    }

    @Test
    void aReloadThatCannotReadTheConfigKeepsThePreviousSettings() throws Exception {
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, "debug: [unclosed\n");

        console("xh reload");

        assertTrue(consoleLines().get(0).startsWith("Reload failed, the previous settings stay active"));
        assertEquals(3, plugin.settings().homes().limits().defaultLimit());
    }

    @Test
    void aChangedStorageSectionIsSaidToNeedARestart() throws Exception {
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("type: \"sqlite\"", "type: \"mysql\""));

        console("xh reload");

        assertTrue(consoleLines().stream().anyMatch(line -> line.contains("after a server restart")));
    }

    @Test
    void theConsoleIsToldThatHomesNeedAPlayer() {
        console("xh set base");
        console("xh list");
        assertEquals(List.of("Only a player can use this command.", "Only a player can use this command."), consoleLines());
    }

    @Test
    void infoShowsTheVersionPlatformAndDatabase() {
        console("xh info");
        List<String> lines = consoleLines();
        assertTrue(lines.get(0).contains("on Paper"), lines.toString());
        assertTrue(lines.get(1).contains("SQLite (data.db)") && lines.get(1).contains("connected"), lines.toString());
        assertEquals("Homes: 0, unsaved changes: 0", lines.get(2));
        // Metrics are on only with a bStats id (--bstats-id), whatever metrics.enabled says.
        assertTrue(lines.contains("PCX service: on, metrics: " + (plugin.metricsOn() ? "on" : "off")
                + ", webhooks: off"), lines.toString());
    }

    @Test
    void subcommandsAreCompletedForWhatTheSenderMayUse() {
        PlayerMock player = server.addPlayer("Alice");
        XHomesCommand command = new XHomesCommand(plugin);
        assertEquals(List.of("help", "home", "set", "delete", "list"), command.complete(player, new String[] {""}));
        assertEquals(List.of("help", "home", "set", "delete", "list", "reload", "info", "changelog", "language",
                "report"), command.complete(server.getConsoleSender(), new String[] {""}));
        assertEquals(List.of("download"), command.complete(server.getConsoleSender(), new String[] {"language", ""}));
        assertEquals(List.of("confirm"), command.complete(server.getConsoleSender(), new String[] {"report", "c"}));
        assertEquals(List.of("delete", "del"), command.complete(player, new String[] {"de"}));
        assertEquals(List.of("version"), command.complete(server.getConsoleSender(), new String[] {"v"}));
    }
}
