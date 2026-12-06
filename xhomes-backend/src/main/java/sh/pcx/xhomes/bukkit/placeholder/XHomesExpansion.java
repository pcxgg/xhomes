package sh.pcx.xhomes.bukkit.placeholder;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import sh.pcx.xhomes.bukkit.XHomesPlugin;

/**
 * {@code %xhomes_<name>%} for PlaceholderAPI; the values come from {@link Placeholders}. This is
 * the only class that touches PlaceholderAPI, and it is only loaded once PlaceholderAPI is known
 * to be enabled, so the plugin runs without it. Registered by the plugin itself and kept across
 * PlaceholderAPI reloads ({@link #persist()}).
 */
public final class XHomesExpansion extends PlaceholderExpansion {

    private final XHomesPlugin plugin;
    private final Placeholders placeholders;

    public XHomesExpansion(XHomesPlugin plugin, Placeholders placeholders) {
        this.plugin = plugin;
        this.placeholders = placeholders;
    }

    /**
     * Registers the expansion. Only call when PlaceholderAPI is enabled: this is the first
     * reference that loads PlaceholderAPI's classes. Main thread.
     *
     * @return unregisters it again, null if PlaceholderAPI refused it
     */
    public static Runnable register(XHomesPlugin plugin, Placeholders placeholders) {
        XHomesExpansion expansion = new XHomesExpansion(plugin, placeholders);
        return expansion.register() ? expansion::unregister : null;
    }

    @Override
    public String getIdentifier() {
        return "xhomes";
    }

    @Override
    public String getAuthor() {
        return String.join(", ", plugin.getDescription().getAuthors());
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    /** Any thread: {@link Placeholders} only reads the cache. Null tells PlaceholderAPI "unknown". */
    @Override
    public String onRequest(OfflinePlayer player, String params) {
        return placeholders.resolve(player == null ? null : player.getUniqueId(), params).orElse(null);
    }
}
