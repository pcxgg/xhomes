package sh.pcx.xhomes.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The {@code short-commands:} section: switched on by default, renamed, and checked. */
class ShortCommandSettingsTest {

    private final List<String> problems = new ArrayList<>();

    private ShortCommandSettings read(Map<String, Object> section) {
        ConfigReader reader = new ConfigReader(new MapConfigSource(Map.of("short-commands", section)));
        ShortCommandSettings settings = ShortCommandSettings.read(reader);
        problems.addAll(reader.problems());
        return settings;
    }

    private static ShortCommandSettings.ShortCommand entry(ShortCommandSettings settings, String subcommand) {
        return settings.commands().stream().filter(command -> command.subcommand().equals(subcommand))
                .findFirst().orElseThrow();
    }

    @Test
    void homeSethomeDelhomeAndHomesAreOnByDefault() {
        ShortCommandSettings settings = read(Map.of());

        assertEquals(ShortCommandSettings.DEFAULTS, settings);
        assertEquals(List.of(
                        new ShortCommandSettings.ShortCommand("home", true, "home", List.of()),
                        new ShortCommandSettings.ShortCommand("set", true, "sethome", List.of()),
                        new ShortCommandSettings.ShortCommand("delete", true, "delhome", List.of()),
                        new ShortCommandSettings.ShortCommand("list", true, "homes", List.of())),
                settings.commands());
        assertEquals(settings.commands(), settings.enabled());
        assertEquals(List.of(), problems);
    }

    @Test
    void aShortCommandCanBeSwitchedOffWithoutTheOthers() {
        ShortCommandSettings settings = read(Map.of("home", Map.of("enabled", false)));

        assertFalse(entry(settings, "home").enabled());
        assertEquals(List.of("set", "delete", "list"),
                settings.enabled().stream().map(ShortCommandSettings.ShortCommand::subcommand).toList());
    }

    @Test
    void aShortCommandCanBeRenamedAndGivenAliasesInAnyCase() {
        ShortCommandSettings settings = read(Map.of("set", Map.of("name", "/SetH",
                "aliases", List.of("SH", "/createhome"))));

        assertEquals("seth", entry(settings, "set").name());
        assertEquals(List.of("seth", "sh", "createhome"), entry(settings, "set").labels());
        assertEquals(List.of(), problems);
    }

    @Test
    void aNameThatIsNoCommandNameFallsBackAndIsReported() {
        ShortCommandSettings settings = read(Map.of("delete", Map.of("name", "del home",
                "aliases", List.of("ok", "not:ok"))));

        assertEquals("delhome", entry(settings, "delete").name());
        assertEquals(List.of("ok"), entry(settings, "delete").aliases());
        assertEquals(2, problems.size(), problems.toString());
        assertTrue(problems.get(0).startsWith("short-commands.delete.name: 'del home' is not a command name"),
                problems.toString());
    }

    @Test
    void aNameTwoShortCommandsShareIsKeptByTheFirstAndReported() {
        ShortCommandSettings settings = read(Map.of("list", Map.of("name", "home")));

        assertTrue(entry(settings, "home").enabled());
        assertFalse(entry(settings, "list").enabled());
        assertEquals(List.of("short-commands.list.name: /home is used twice under short-commands, so this one is "
                + "switched off; give it another name"), problems);
    }

    @Test
    void anAliasThatRepeatsANameIsDroppedAndReported() {
        ShortCommandSettings settings = read(Map.of("list", Map.of("aliases", List.of("sethome", "hl"))));

        assertEquals(List.of("hl"), entry(settings, "list").aliases());
        assertTrue(problems.get(0).contains("/sethome is used twice under short-commands"), problems.toString());
    }

    @Test
    void aKeyThatIsNoShortCommandIsReportedAndIgnored() {
        ShortCommandSettings settings = read(Map.of("sethome", Map.of("enabled", true)));

        assertEquals(ShortCommandSettings.DEFAULTS, settings);
        assertEquals(List.of("short-commands.sethome: there is no such short command (there are home, set, delete, "
                + "list), ignoring it"), problems);
    }

    @Test
    void aPluginMayOfferNoShortCommands() {
        ConfigReader reader = new ConfigReader(new MapConfigSource(Map.of("short-commands",
                Map.of("home", Map.of("enabled", true)))));

        ShortCommandSettings settings = ShortCommandSettings.read(reader, List.of());

        assertEquals(List.of(), settings.commands());
        assertEquals(List.of("short-commands.home: there is no such short command (this plugin has none), ignoring it"),
                reader.problems());
    }

    @Test
    void theSettingsCarryTheSection() {
        ConfigReader reader = new ConfigReader(new MapConfigSource(Map.of("short-commands",
                Map.of("home", Map.of("name", "h")))));

        assertEquals("h", entry(Settings.read(reader).shortCommands(), "home").name());
    }
}
