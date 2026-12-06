package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.bukkit.command.XHomesCommand;

/** The bundled plugin.yml: what the server reads before any of the plugin's code runs. */
class PluginYmlTest {

    private static final Pattern PERMISSION = Pattern.compile("\"(xhomes\\.[a-z0-9_.-]+)\"");

    private static YamlConfiguration yaml;

    @BeforeAll
    static void read() throws Exception {
        try (InputStream in = Objects.requireNonNull(
                PluginYmlTest.class.getClassLoader().getResourceAsStream("plugin.yml"))) {
            yaml = new YamlConfiguration();
            // Permission names contain dots, so paths here are separated by '/'.
            yaml.options().pathSeparator('/');
            yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void theMainClassIsThePlugin() throws Exception {
        assertEquals("XHomes", yaml.getString("name"));
        Class<?> main = Class.forName(yaml.getString("main"));
        assertTrue(JavaPlugin.class.isAssignableFrom(main));
    }

    @Test
    void itRunsOnFoliaAndTheOldestSupportedApi() {
        assertTrue(yaml.getBoolean("folia-supported"));
        assertEquals("1.21", yaml.getString("api-version"));
    }

    @Test
    void theVersionIsFilledInByTheBuild() {
        assertTrue(!yaml.getString("version").contains("$"), yaml.getString("version"));
    }

    @Test
    void theBuildChangesOnlyTheVersionLine() throws Exception {
        List<String> source = Files.readAllLines(Path.of("src/main/resources/plugin.yml"), StandardCharsets.UTF_8);
        List<String> built;
        try (InputStream in = Objects.requireNonNull(
                PluginYmlTest.class.getClassLoader().getResourceAsStream("plugin.yml"))) {
            built = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertEquals(source.size(), built.size());
        assertTrue(source.stream().anyMatch(line -> !line.startsWith("version:") && line.contains("${version}")),
                "the comment above version: shows the placeholder elsewhere in the file");
        for (int i = 0; i < source.size(); i++) {
            if (!source.get(i).startsWith("version:")) {
                assertEquals(source.get(i), built.get(i), "line " + (i + 1));
            }
        }
    }

    @Test
    void theAuthorAndRepositoryAreTheHouseOnes() {
        assertEquals(List.of("Supatuck"), yaml.getStringList("authors"));
        assertEquals("https://github.com/pcxgg/xhomes", yaml.getString("website"));
        assertTrue(yaml.getStringList("softdepend").contains("PlaceholderAPI"));
    }

    @Test
    void theCommandAndItsAliasMatchWhatTheCodeCompletes() {
        ConfigurationSection command = yaml.getConfigurationSection("commands/xhomes");
        assertNotNull(command);
        Set<String> labels = new HashSet<>(command.getStringList("aliases"));
        labels.add("xhomes");
        assertEquals(XHomesCommand.LABELS, labels);
    }

    @Test
    void everyPermissionTheCodeChecksIsDeclaredAndPartOfAdmin() throws Exception {
        Set<String> used = new HashSet<>();
        try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
            for (Path source : sources.filter(p -> p.toString().endsWith(".java")).toList()) {
                for (String line : Files.readAllLines(source)) {
                    // System properties share the prefix but are not permissions.
                    if (line.contains("_PROPERTY")) {
                        continue;
                    }
                    Matcher matcher = PERMISSION.matcher(line);
                    while (matcher.find()) {
                        used.add(matcher.group(1));
                    }
                }
            }
        }
        assertTrue(!used.isEmpty());
        ConfigurationSection permissions = yaml.getConfigurationSection("permissions");
        ConfigurationSection admin = yaml.getConfigurationSection("permissions/xhomes.admin/children");
        assertNotNull(permissions);
        assertNotNull(admin);
        for (String permission : used) {
            assertTrue(permissions.isConfigurationSection(permission), permission + " is not declared in plugin.yml");
            if (permission.equals("xhomes.bypass")) {
                continue;
            }
            assertTrue(admin.getBoolean(permission), permission + " is not a child of xhomes.admin");
        }
    }

    @Test
    void theBypassIsGivenToNobodyNotEvenThroughAdmin() {
        // An operator must not be exempt from the limit without anyone having decided so.
        assertTrue(yaml.isBoolean("permissions/xhomes.bypass/default"));
        assertFalse(yaml.getBoolean("permissions/xhomes.bypass/default"));
        assertFalse(yaml.contains("permissions/xhomes.admin/children/xhomes.bypass"));
    }
}
