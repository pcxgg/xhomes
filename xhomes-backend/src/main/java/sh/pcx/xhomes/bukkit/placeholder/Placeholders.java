package sh.pcx.xhomes.bukkit.placeholder;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.common.model.PlayerRecord;

/**
 * The values of {@code %xhomes_<name>%}, independent of PlaceholderAPI so they can be tested and
 * reused (a PlaceholderAPI expansion only forwards to {@link #resolve}). Reads the data cache
 * only, so it is safe on any thread and never blocks.
 */
public final class Placeholders {

    private final XHomesPlugin plugin;

    public Placeholders(XHomesPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * @param player the player the placeholder is shown for, null when there is none
     * @param name   the part after {@code xhomes_}, any case
     * @return the value, or empty when the placeholder is unknown or needs a player
     */
    public Optional<String> resolve(UUID player, String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (key.equals("version")) {
            return Optional.of(plugin.getDescription().getVersion());
        }
        if (player == null) {
            return Optional.empty();
        }
        // TEMPLATE-SAMPLE begin: the sample feature's placeholders.
        Optional<PlayerRecord> record = plugin.data().player(player);
        return switch (key) {
            // A player not recorded yet has joined 0 times.
            case "joins" -> Optional.of(String.valueOf(record.map(PlayerRecord::joins).orElse(0)));
            case "first_seen" -> Optional.of(record.map(r -> plugin.messages().duration(plugin.data().now()
                    - r.firstSeen())).orElse(""));
            default -> Optional.empty();
        };
        // TEMPLATE-SAMPLE end
    }
}
