package sh.pcx.xhomes.bukkit.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import sh.pcx.xhomes.common.time.DurationFormatter;

/**
 * The MiniMessage templates of the configured language: the admin's messages file, then the
 * bundled translation, then the bundled English file, so every key always has a text. Keys are
 * flat and kebab-case; placeholders are {@code <tag>}s. Immutable; any thread.
 */
public final class Messages {

    private final Map<String, String> templates;
    private final DurationFormatter.Units units;

    public Messages(Map<String, String> templates) {
        this.templates = Map.copyOf(templates);
        DurationFormatter.Units english = DurationFormatter.Units.ENGLISH;
        this.units = new DurationFormatter.Units(
                this.templates.getOrDefault("unit-day", english.day()),
                this.templates.getOrDefault("unit-hour", english.hour()),
                this.templates.getOrDefault("unit-minute", english.minute()),
                this.templates.getOrDefault("unit-second", english.second()),
                this.templates.getOrDefault("duration-permanent", english.permanent()));
    }

    /**
     * @param file     the admin's copy
     * @param defaults the bundled files, weakest first (English, then the configured language),
     *                 used for keys {@code file} does not have
     */
    public static Messages load(ConfigurationSection file, ConfigurationSection... defaults) {
        Map<String, String> out = new HashMap<>();
        List<ConfigurationSection> layers = new ArrayList<>(List.of(defaults));
        layers.add(file);
        for (ConfigurationSection section : layers) {
            for (String key : section.getKeys(false)) {
                if (section.get(key) instanceof String text) {
                    out.put(key, text);
                }
            }
        }
        return new Messages(out);
    }

    /** The duration units of this language (the unit-* messages, plain text). */
    public DurationFormatter.Units units() {
        return units;
    }

    /** A span of time for players, in this language's units: "1d 2h". */
    public String duration(long millis) {
        return DurationFormatter.format(millis, units);
    }

    /** The template for {@code key}; a visible marker when even the bundled file lacks it. */
    public String get(String key) {
        String template = templates.get(key);
        return template != null ? template : "<red>[xHomes] missing message '" + key + "'";
    }

    public boolean has(String key) {
        return templates.containsKey(key);
    }

    /** Builds a placeholder map from alternating names and values; a null value becomes "". */
    public static Map<String, String> placeholders(String... namesAndValues) {
        if (namesAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("placeholders come in name/value pairs");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            out.put(namesAndValues[i], namesAndValues[i + 1] == null ? "" : namesAndValues[i + 1]);
        }
        return out;
    }
}
