package sh.pcx.xhomes.common.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Brings an admin's config.yml to the current layout by applying the numbered
 * {@link ConfigMigration} steps in order (version N to N+1, then N+1 to N+2, ...). Exists so a
 * plugin can rename or move settings over many releases without one-off rewrite code.
 *
 * <p>Before anything is written, the old file is copied to {@code config.v<N>-backup.yml}
 * (named after the version it had; never overwritten). The new file is the bundled template
 * filled with the migrated values, written to a temporary sibling and moved into place, so a
 * crash leaves either the old file or the complete new one.
 *
 * <p>Called on the thread that loads the config (the main thread at startup or reload).
 */
public final class ConfigMigrations {

    /** The key every config.yml carries its layout version in. */
    public static final String VERSION_KEY = "config-version";

    private ConfigMigrations() {
    }

    /**
     * What {@link #migrate} did.
     *
     * @param fromVersion the file's version before
     * @param toVersion   the file's version after (the current one, unless the file was newer)
     * @param backup      the copy of the old file, null when nothing was rewritten
     * @param notes       what the steps changed, for the admin
     * @param warnings    what the admin must act on (a risk the step kept so nothing breaks), to be
     *                    logged as warnings; only ever produced by the start that migrates
     * @param unplaced    migrated paths the template has no key for (dropped; reported)
     */
    public record Result(int fromVersion, int toVersion, Path backup, List<String> notes, List<String> warnings,
                         List<String> unplaced) {

        public boolean changed() {
            return backup != null;
        }
    }

    /**
     * The layout version of a parsed file: its {@value #VERSION_KEY}, or 1 when it has none
     * (the first layout did not need one) or the value is not a number.
     */
    public static int versionOf(Map<?, ?> parsed) {
        Object value = parsed.get(VERSION_KEY);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException e) {
                return 1;
            }
        }
        return 1;
    }

    /**
     * Migrates {@code file} if its version is below {@code currentVersion}; otherwise leaves it
     * alone. A file from a newer plugin version is left alone too (its unknown settings are
     * ignored by the reader).
     *
     * @param parsed   the file as nested maps
     * @param template the bundled config.yml of the current version
     * @throws IOException              when the backup or the new file cannot be written; the
     *                                  old file is then still in place
     * @throws IllegalStateException    when {@code steps} has no step for a version on the way
     *                                  (a bug in the plugin, caught by its unit tests)
     */
    public static Result migrate(Path file, Map<?, ?> parsed, String template, List<ConfigMigration> steps,
                                 int currentVersion) throws IOException {
        int from = versionOf(parsed);
        if (from >= currentVersion) {
            return new Result(from, from, null, List.of(), List.of(), List.of());
        }
        List<String> notes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        ConfigTree tree = applySteps(parsed, steps, currentVersion, notes, warnings);

        List<String> unplaced = new ArrayList<>();
        String text = ConfigTemplate.fill(template, ConfigTemplate.leaves(tree.asMap(), template), unplaced);
        Path backup = backup(file, "v" + from);
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, text, StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return new Result(from, currentVersion, backup, List.copyOf(notes), List.copyOf(warnings),
                List.copyOf(unplaced));
    }

    /**
     * The values of {@code parsed} as the current version reads them, without writing anything:
     * the steps applied to a copy. For a file that is read but not rewritten, such as the
     * last-good copy a broken config.yml falls back on, which may still be in an older layout.
     * A file at or above {@code currentVersion} comes back unchanged.
     *
     * @param warnings receives what the steps warn about, as {@link Result#warnings()}
     */
    public static Map<String, Object> upgraded(Map<?, ?> parsed, List<ConfigMigration> steps, int currentVersion,
                                               List<String> warnings) {
        if (versionOf(parsed) >= currentVersion) {
            return new ConfigTree(parsed).asMap();
        }
        return applySteps(parsed, steps, currentVersion, new ArrayList<>(), warnings).asMap();
    }

    private static ConfigTree applySteps(Map<?, ?> parsed, List<ConfigMigration> steps, int currentVersion,
                                         List<String> notes, List<String> warnings) {
        List<ConfigMigration> ordered = new ArrayList<>(steps);
        ordered.sort(Comparator.comparingInt(ConfigMigration::fromVersion));
        ConfigTree tree = new ConfigTree(parsed);
        for (int version = versionOf(parsed); version < currentVersion; version++) {
            tree.set(VERSION_KEY, version);
            stepFrom(ordered, version).apply(tree, notes, warnings);
        }
        tree.set(VERSION_KEY, currentVersion);
        return tree;
    }

    /**
     * Checks that {@code steps} lead from version 1 to {@code currentVersion} with exactly one
     * step per version. For unit tests of the plugin's own step list.
     *
     * @throws IllegalStateException naming the first gap or duplicate
     */
    public static void verifyChain(List<ConfigMigration> steps, int currentVersion) {
        for (int version = 1; version < currentVersion; version++) {
            int finalVersion = version;
            long count = steps.stream().filter(step -> step.fromVersion() == finalVersion).count();
            if (count != 1) {
                throw new IllegalStateException(count + " config migration steps from version " + version
                        + "; expected exactly one");
            }
        }
        for (ConfigMigration step : steps) {
            if (step.fromVersion() < 1 || step.fromVersion() >= currentVersion) {
                throw new IllegalStateException("config migration step from version " + step.fromVersion()
                        + " is outside 1.." + (currentVersion - 1));
            }
        }
    }

    private static ConfigMigration stepFrom(List<ConfigMigration> steps, int version) {
        for (ConfigMigration step : steps) {
            if (step.fromVersion() == version) {
                return step;
            }
        }
        throw new IllegalStateException("no config migration step from version " + version);
    }

    /** Copies {@code file} next to itself under a name that does not exist yet. */
    static Path backup(Path file, String tag) throws IOException {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        Path target = file.resolveSibling(base + "." + tag + "-backup" + extension);
        for (int i = 1; Files.exists(target); i++) {
            target = file.resolveSibling(base + "." + tag + "-backup-" + i + extension);
        }
        Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES);
        return target;
    }
}
