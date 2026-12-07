package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

    /** A permission in a string literal; a literal ending in a dot is a prefix for runtime names, not one. */
    private static final Pattern PERMISSION = Pattern.compile("\"(xhomes\\.[a-z0-9_.-]*[a-z0-9_-])\"");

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
        assertEquals(List.of(), permissionProblems(yaml, used));
    }

    @Test
    void aPrefixForPermissionsRegisteredAtRuntimeIsNotTakenForAPermission() {
        assertTrue(PERMISSION.matcher("String P = \"xhomes.reload\";").find());
        assertTrue(PERMISSION.matcher("String P = \"xhomes.limit.vip\";").find());
        assertTrue(!PERMISSION.matcher("String PREFIX = \"xhomes.limit.\";").find());
    }

    @Test
    void everyDeclaredPermissionHasAnExplicitDefaultAndABypassIsGivenToNobody() {
        assertEquals(List.of(), permissionProblems(yaml, Set.of()));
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
        assertEquals(List.of(), permissionProblems(good, Set.of("xhomes.reload", "xhomes.bypass", "xhomes.limit.bypass")));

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
                permissionProblems(operators, Set.of("xhomes.bypass")));

        YamlConfiguration undeclared = permissions("""
                  xhomes.admin:
                    default: op
                  xhomes.info:
                    description: no default here
                """);
        assertEquals(List.of("xhomes.info has no explicit default",
                        "xhomes.reload is not declared in plugin.yml"),
                permissionProblems(undeclared, Set.of("xhomes.reload")));
    }

    /**
     * What is wrong with the permissions in {@code descriptor}, given the permissions the code checks. Every
     * permission has an explicit default; every checked permission is declared and a child of {@code xhomes.admin},
     * except a bypass, which operators must not get silently: it defaults to false and stays out of admin.
     */
    private static List<String> permissionProblems(YamlConfiguration descriptor, Set<String> used) {
        List<String> problems = new ArrayList<>();
        ConfigurationSection permissions = descriptor.getConfigurationSection("permissions");
        if (permissions == null) {
            return List.of("plugin.yml has no permissions section");
        }
        ConfigurationSection admin = permissions.getConfigurationSection("xhomes.admin/children");
        for (String permission : permissions.getKeys(false)) {
            ConfigurationSection declared = permissions.getConfigurationSection(permission);
            if (declared == null || !declared.contains("default")) {
                problems.add(permission + " has no explicit default");
            } else if (isBypass(permission) && !"false".equals(String.valueOf(declared.get("default")))) {
                problems.add(permission + " must default to false (operators would get it silently)");
            }
            if (isBypass(permission) && admin != null && admin.getBoolean(permission)) {
                problems.add(permission + " is a bypass and must not be a child of xhomes.admin");
            }
        }
        for (String permission : used.stream().sorted().toList()) {
            if (!permissions.isConfigurationSection(permission)) {
                problems.add(permission + " is not declared in plugin.yml");
            } else if (!isBypass(permission) && (admin == null || !admin.getBoolean(permission))) {
                problems.add(permission + " is not a child of xhomes.admin");
            }
        }
        return problems;
    }

    @Test
    void theHomesBypassIsGivenToNobodyNotEvenThroughAdmin() {
        // An operator must not be exempt from the limit without anyone having decided so.
        assertTrue(yaml.isBoolean("permissions/xhomes.bypass/default"));
        assertFalse(yaml.getBoolean("permissions/xhomes.bypass/default"));
        assertFalse(yaml.contains("permissions/xhomes.admin/children/xhomes.bypass"));
    }

    /** {@code xhomes.bypass}, or a narrower one such as {@code xhomes.limit.bypass}. */
    private static boolean isBypass(String permission) {
        return permission.equals("xhomes.bypass") || permission.endsWith(".bypass");
    }

    private static YamlConfiguration permissions(String body) throws Exception {
        YamlConfiguration descriptor = new YamlConfiguration();
        descriptor.options().pathSeparator('/');
        descriptor.loadFromString("permissions:\n" + body);
        return descriptor;
    }
}
