package sh.pcx.xhomes.bukkit.placeholder;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.Player;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;

/**
 * The values of {@code %xhomes_<name>%}, independent of PlaceholderAPI so they can be tested and
 * reused (a PlaceholderAPI expansion only forwards to {@link #resolve}). Reads the data cache
 * and, for the limit, the online player's permissions; it never blocks.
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
        List<Home> homes = plugin.data().homes(player);
        return switch (key) {
            case "homes" -> Optional.of(String.valueOf(homes.size()));
            case "names" -> Optional.of(String.join(", ", homes.stream().map(Home::name).toList()));
            case "limit" -> {
                // A limit depends on permissions, which only an online player has.
                Player online = plugin.getServer().getPlayer(player);
                if (online == null) {
                    yield Optional.of("");
                }
                int limit = plugin.homeLimit(online);
                yield Optional.of(limit == HomeLimits.UNLIMITED
                        ? plugin.text().plain(plugin.messages().get("home-limit-unlimited"), java.util.Map.of())
                        : String.valueOf(limit));
            }
            default -> Optional.empty();
        };
    }
}
