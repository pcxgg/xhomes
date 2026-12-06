package sh.pcx.xhomes.bukkit.platform;

import java.util.List;
import java.util.Map;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * MiniMessage output without Adventure types in the shared code. Paper and Folia render with
 * the server's own Adventure; Spigot with a shaded, relocated copy. Keeping Adventure out of
 * this interface is what stops relocated types from reaching a native Paper call.
 *
 * <p>Templates are MiniMessage. Placeholders are inserted as tags ({@code <time>}) and their
 * values as unparsed text, so a player name or other player input can never inject formatting or click
 * events. Placeholder names must be lower case ({@code [a-z0-9_-]}).
 */
public interface Text {

    /** Safe from any thread. */
    void send(CommandSender to, String template, Map<String, String> placeholders);

    /** Disconnects the player. Call on the player's entity thread. */
    void kick(Player player, String template, Map<String, String> placeholders);

    /** Refuses a login with the rendered message. */
    void disallow(AsyncPlayerPreLoginEvent event, AsyncPlayerPreLoginEvent.Result result, String template,
                  Map<String, String> placeholders);

    /** Shows a message above the hotbar. Call on the player's entity thread. */
    void actionBar(Player player, String template, Map<String, String> placeholders);

    /** A hidden boss bar for {@code player}. */
    BossBarHandle bossBar(Player player);

    /**
     * Sets the name shown in the player list. Call on the player's entity thread.
     *
     * @param template null to show the player's own name again
     */
    void playerListName(Player player, String template, Map<String, String> placeholders);

    /** Sets an item's display name and lore lines (not italic unless the template says so). */
    void decorate(ItemMeta meta, String nameTemplate, List<String> loreTemplates, Map<String, String> placeholders);

    /**
     * The rendered message as a legacy string with section-sign colour codes (hex colours as
     * {@code §x§r§r§g§g§b§b}); for inventory titles and PlaceholderAPI, which take strings.
     */
    String legacy(String template, Map<String, String> placeholders);

    /** The rendered message without formatting; for logs. */
    String plain(String template, Map<String, String> placeholders);

    default void close() {
    }
}
