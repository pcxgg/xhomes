package sh.pcx.xhomes.common.config;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.model.HomeNames;

/**
 * The {@code homes:} section: how many homes players may have and what a home is called when
 * the player gives no name. Immutable; any thread.
 *
 * @param defaultName the home {@code set} and {@code home} mean without a name, lower case
 * @param limits      homes per player and per rank
 */
public record HomesSettings(String defaultName, HomeLimits limits) {

    /** The defaults, for code that runs before the config was read. */
    public static final HomesSettings DEFAULTS = new HomesSettings("home", HomeLimits.DEFAULTS);

    static HomesSettings read(ConfigReader reader) {
        String typed = reader.string("homes.default-name", DEFAULTS.defaultName());
        String defaultName = HomeNames.normalise(typed).orElse(null);
        if (defaultName == null) {
            reader.problem("homes.default-name: '" + typed + "' is not a home name (up to " + HomeNames.MAX_LENGTH
                    + " letters, digits, - or _), using '" + DEFAULTS.defaultName() + "'");
            defaultName = DEFAULTS.defaultName();
        }
        int defaultLimit = reader.integer("homes.default-limit", DEFAULTS.limits().defaultLimit(), 0,
                HomeLimits.MAX_LIMIT);
        Map<String, Integer> ranks = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : reader.stringMap("homes.limits").entrySet()) {
            String path = "homes.limits." + entry.getKey();
            String rank = entry.getKey().toLowerCase(Locale.ROOT);
            if (!rank.matches("[a-z0-9_-]+")) {
                // The name becomes part of a permission.
                reader.problem(path + ": a rank name may only contain letters, digits, - and _; ignoring the rank");
                continue;
            }
            int limit;
            try {
                limit = Integer.parseInt(entry.getValue().trim());
            } catch (NumberFormatException e) {
                limit = -1;
            }
            if (limit < 0 || limit > HomeLimits.MAX_LIMIT) {
                reader.problem(path + ": '" + entry.getValue() + "' is not a number of homes from 0 to "
                        + HomeLimits.MAX_LIMIT + "; ignoring the rank");
                continue;
            }
            ranks.put(rank, limit);
        }
        return new HomesSettings(defaultName, new HomeLimits(defaultLimit, ranks));
    }
}
