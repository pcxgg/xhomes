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
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.bukkit.command.XHomesCommand;
import sh.pcx.xhomes.bukkit.testkit.DescriptorContract;

/**
 * The bundled plugin.yml: the test kit's {@link DescriptorContract} (main class, Folia, API
 * version, commands, permissions) and what is particular to xHomes.
 */
class PluginYmlTest extends DescriptorContract {

    @Test
    void theNameIsThePluginName() {
        assertEquals("xHomes", descriptor.getString("name"));
        assertEquals("xhomes", id);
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
        assertEquals(List.of("Supatuck"), descriptor.getStringList("authors"));
        assertEquals("https://github.com/pcxgg/xhomes", descriptor.getString("website"));
        assertTrue(descriptor.getStringList("softdepend").contains("PlaceholderAPI"));
    }

    @Test
    void theCommandAndItsAliasMatchWhatTheCodeCompletes() {
        ConfigurationSection command = descriptor.getConfigurationSection("commands/xhomes");
        assertNotNull(command);
        Set<String> labels = new HashSet<>(command.getStringList("aliases"));
        labels.add("xhomes");
        assertEquals(XHomesCommand.LABELS, labels);
    }

    @Test
    void aBypassMayStayOutsideAdminButMustDefaultToFalse() throws Exception {
        YamlConfiguration good = permissions("""
                  xhomes.admin:
                    default: op
                    children:
                      xhomes.reload: true
                  xhomes.reload:
                    default: op
                  xhomes.bypass:
                    default: false
                  xhomes.limit.bypass:
                    default: false
                """);
        assertEquals(List.of(), permissionProblems(good, "xhomes",
                Set.of("xhomes.reload", "xhomes.bypass", "xhomes.limit.bypass")));

        YamlConfiguration operators = permissions("""
                  xhomes.admin:
                    default: op
                    children:
                      xhomes.bypass: true
                  xhomes.bypass:
                    default: op
                """);
        assertEquals(List.of("xhomes.bypass must default to false (operators would get it silently)",
                        "xhomes.bypass is a bypass and must not be a child of xhomes.admin"),
                permissionProblems(operators, "xhomes", Set.of("xhomes.bypass")));

        YamlConfiguration undeclared = permissions("""
                  xhomes.admin:
                    default: op
                  xhomes.info:
                    description: no default here
                """);
        assertEquals(List.of("xhomes.info has no explicit default",
                        "xhomes.reload is not declared in plugin.yml"),
                permissionProblems(undeclared, "xhomes", Set.of("xhomes.reload")));
    }

    @Test
    void theHomesBypassIsGivenToNobodyNotEvenThroughAdmin() {
        // An operator must not be exempt from the limit without anyone having decided so.
        assertTrue(descriptor.isBoolean("permissions/xhomes.bypass/default"));
        assertFalse(descriptor.getBoolean("permissions/xhomes.bypass/default"));
        assertFalse(descriptor.contains("permissions/xhomes.admin/children/xhomes.bypass"));
    }

    private static YamlConfiguration permissions(String body) throws Exception {
        YamlConfiguration descriptor = new YamlConfiguration();
        descriptor.options().pathSeparator('/');
        descriptor.loadFromString("permissions:\n" + body);
        return descriptor;
    }
}
