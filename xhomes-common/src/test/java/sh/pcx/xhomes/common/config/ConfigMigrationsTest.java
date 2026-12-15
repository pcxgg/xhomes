package sh.pcx.xhomes.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The numbered config.yml migrations, with a made-up three-version history. */
class ConfigMigrationsTest {

    /** The bundled config.yml of "version 3". */
    private static final String TEMPLATE = """
            # The layout of this file. Do not change it.
            config-version: 3

            # Greeting shown on join.
            greeting:
              # The text.
              text: "Hello"
              enabled: true

            # Worlds.
            worlds:
              - "world"

            storage:
              mysql:
                # Extra JDBC properties.
                properties: {}
            """;

    /** Version 1 had a top-level "welcome"; 2 renamed it to greeting.text; 3 renamed "on" to greeting.enabled. */
    private static final List<ConfigMigration> STEPS = List.of(
            ConfigMigration.of(2, (tree, notes) -> {
                if (tree.move("greeting-on", "greeting.enabled")) {
                    notes.add("greeting-on is now greeting.enabled");
                }
            }),
            ConfigMigration.of(1, (tree, notes) -> {
                if (tree.move("welcome", "greeting.text")) {
                    notes.add("welcome is now greeting.text");
                }
            }));

    @TempDir
    Path folder;

    private Path write(String text) throws IOException {
        Path file = folder.resolve("config.yml");
        Files.writeString(file, text);
        return file;
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            out.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return out;
    }

    @Test
    void stepsRunInOrderFromTheFilesVersionAndKeepTheTemplatesComments() throws IOException {
        String old = "config-version: 1\nwelcome: \"Hi there\"\ngreeting-on: false\nworlds: [\"a\", \"b\"]\n";
        Path file = write(old);
        Map<String, Object> parsed = map("config-version", 1, "welcome", "Hi there", "greeting-on", false,
                "worlds", List.of("a", "b"));

        ConfigMigrations.Result result = ConfigMigrations.migrate(file, parsed, TEMPLATE, STEPS, 3);

        assertTrue(result.changed());
        assertEquals(1, result.fromVersion());
        assertEquals(3, result.toVersion());
        assertEquals(List.of("welcome is now greeting.text", "greeting-on is now greeting.enabled"), result.notes());
        assertEquals(List.of(), result.unplaced());
        String migrated = Files.readString(file);
        assertTrue(migrated.contains("config-version: 3"), migrated);
        assertTrue(migrated.contains("  text: \"Hi there\""), migrated);
        assertTrue(migrated.contains("  enabled: false"), migrated);
        assertTrue(migrated.contains("worlds: [\"a\", \"b\"]"), migrated);
        assertFalse(migrated.contains("- \"world\""), "the old list items are replaced");
        assertTrue(migrated.contains("# Greeting shown on join."), "comments of the current layout are kept");
    }

    @Test
    void theOldFileIsBackedUpUnderItsVersionAndNeverOverwritten() throws IOException {
        String old = "config-version: 2\ngreeting-on: true\n";
        Path file = write(old);
        Files.writeString(folder.resolve("config.v2-backup.yml"), "an earlier backup");

        ConfigMigrations.Result result = ConfigMigrations.migrate(file, map("config-version", 2, "greeting-on", true),
                TEMPLATE, STEPS, 3);

        assertEquals("config.v2-backup-1.yml", result.backup().getFileName().toString());
        assertEquals(old, Files.readString(result.backup()));
        assertEquals("an earlier backup", Files.readString(folder.resolve("config.v2-backup.yml")));
        assertFalse(Files.exists(folder.resolve("config.yml.tmp")), "the temporary file was moved into place");
    }

    @Test
    void aCurrentFileIsLeftAlone() throws IOException {
        Path file = write("config-version: 3\n");
        ConfigMigrations.Result result = ConfigMigrations.migrate(file, map("config-version", 3), TEMPLATE, STEPS, 3);
        assertFalse(result.changed());
        assertNull(result.backup());
        assertEquals("config-version: 3\n", Files.readString(file));
    }

    @Test
    void aFileFromANewerPluginIsLeftAlone() throws IOException {
        Path file = write("config-version: 9\n");
        ConfigMigrations.Result result = ConfigMigrations.migrate(file, map("config-version", 9), TEMPLATE, STEPS, 3);
        assertFalse(result.changed());
        assertEquals(9, result.toVersion());
    }

    @Test
    void aFileWithoutAVersionIsTheFirstLayout() {
        assertEquals(1, ConfigMigrations.versionOf(map("welcome", "x")));
        assertEquals(2, ConfigMigrations.versionOf(map("config-version", "2")));
    }

    @Test
    void valuesTheTemplateNoLongerHasAreReportedNotWritten() throws IOException {
        Path file = write("removed: 1\n");
        ConfigMigrations.Result result = ConfigMigrations.migrate(file, map("removed", 1), TEMPLATE, STEPS, 3);
        assertEquals(List.of("removed"), result.unplaced());
        assertFalse(Files.readString(file).contains("removed"));
    }

    @Test
    void aSectionTheTemplateKeepsWholeIsWrittenAsOneMap() throws IOException {
        Path file = write("x");
        Map<String, Object> parsed = map("config-version", 2,
                "storage", map("mysql", map("properties", map("serverTimezone", "UTC"))));
        ConfigMigrations.migrate(file, parsed, TEMPLATE, STEPS, 3);
        assertTrue(Files.readString(file).contains("    properties: {\"serverTimezone\": \"UTC\"}"));
    }

    @Test
    void aGapInTheStepsIsABug() {
        List<ConfigMigration> gap = List.of(ConfigMigration.of(1, (tree, notes) -> { }));
        assertThrows(IllegalStateException.class, () -> ConfigMigrations.verifyChain(gap, 3));
        ConfigMigrations.verifyChain(STEPS, 3);
    }

    @Test
    void theTreeMovesAndRemovesNestedValues() {
        ConfigTree tree = new ConfigTree(map("a", map("b", 1)));
        assertTrue(tree.move("a.b", "c.d.e"));
        assertNull(tree.get("a.b"));
        assertEquals(1, tree.get("c.d.e"));
        assertFalse(tree.move("missing", "x"));
        tree.set("c.d.e", null);
        assertFalse(tree.has("c.d.e"));
    }

    @Test
    void theTemplateListsItsKeyPaths() {
        List<String> paths = new ArrayList<>(ConfigTemplate.paths(TEMPLATE));
        assertEquals(List.of("config-version", "greeting", "greeting.text", "greeting.enabled", "worlds", "storage",
                "storage.mysql", "storage.mysql.properties"), paths);
    }

    @Test
    void aStepBodyIsOneMethodAndAStepMadeFromItCallsIt() {
        assertEquals(1, ConfigMigration.Body.class.getDeclaredMethods().length,
                "Body is a plain lambda target; the three-argument apply belongs to ConfigMigration");
        List<String> notes = new ArrayList<>();
        ConfigMigration step = ConfigMigration.of(1, (tree, n) -> n.add("ran"));
        step.apply(new ConfigTree(Map.of()), notes, new ArrayList<>());
        assertEquals(List.of("ran"), notes);
    }

    @Test
    void upgradedAppliesTheStepsToACopyAndLeavesACurrentFileAlone() {
        List<ConfigMigration> steps = List.of(
                ConfigMigration.of(1, (tree, notes) -> tree.move("a", "b")),
                ConfigMigration.warning(2, (tree, notes, warnings) -> warnings.add("careful")));
        Map<String, Object> old = Map.of("a", 5);
        List<String> warnings = new ArrayList<>();

        Map<String, Object> upgraded = ConfigMigrations.upgraded(old, steps, 3, warnings);

        assertEquals(Map.of("b", 5, ConfigMigrations.VERSION_KEY, 3), upgraded);
        assertEquals(List.of("careful"), warnings);
        assertEquals(Map.of("a", 5), old, "the original is not changed");

        List<String> none = new ArrayList<>();
        Map<String, Object> current = Map.of(ConfigMigrations.VERSION_KEY, 3, "a", 5);
        assertEquals(current, ConfigMigrations.upgraded(current, steps, 3, none));
        assertEquals(List.of(), none);
    }
}
