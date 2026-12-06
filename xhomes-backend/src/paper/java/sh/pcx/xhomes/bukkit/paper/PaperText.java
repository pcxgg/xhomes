package sh.pcx.xhomes.bukkit.paper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.inventory.meta.ItemMeta;
import sh.pcx.xhomes.bukkit.platform.BossBarHandle;
import sh.pcx.xhomes.bukkit.platform.Text;

/**
 * {@link Text} on the server's own Adventure and MiniMessage (Paper and Folia). Compiled
 * against Adventure 4 (Paper 1.21.1) so it links on Adventure 4 and 5 servers alike.
 */
final class PaperText implements Text {

    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    Component render(String template, Map<String, String> placeholders) {
        List<TagResolver> resolvers = new ArrayList<>(placeholders.size());
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            resolvers.add(Placeholder.unparsed(entry.getKey(), entry.getValue() == null ? "" : entry.getValue()));
        }
        return miniMessage.deserialize(template, TagResolver.resolver(resolvers));
    }

    @Override
    public void send(CommandSender to, String template, Map<String, String> placeholders) {
        to.sendMessage(render(template, placeholders));
    }

    @Override
    public void kick(Player player, String template, Map<String, String> placeholders) {
        player.kick(render(template, placeholders));
    }

    @Override
    public void disallow(AsyncPlayerPreLoginEvent event, AsyncPlayerPreLoginEvent.Result result, String template,
                         Map<String, String> placeholders) {
        event.disallow(result, render(template, placeholders));
    }

    @Override
    public void actionBar(Player player, String template, Map<String, String> placeholders) {
        player.sendActionBar(render(template, placeholders));
    }

    @Override
    public BossBarHandle bossBar(Player player) {
        return new BossBarHandle() {
            private BossBar bar;

            @Override
            public void show(String template, Map<String, String> placeholders, float progress, String color,
                             String style) {
                Component name = render(template, placeholders);
                float value = Math.max(0f, Math.min(1f, progress));
                BossBar.Color barColor = color(color);
                BossBar.Overlay overlay = overlay(style);
                if (bar == null) {
                    bar = BossBar.bossBar(name, value, barColor, overlay);
                    player.showBossBar(bar);
                    return;
                }
                bar.name(name);
                bar.progress(value);
                bar.color(barColor);
                bar.overlay(overlay);
            }

            @Override
            public void hide() {
                if (bar != null) {
                    player.hideBossBar(bar);
                    bar = null;
                }
            }
        };
    }

    static BossBar.Color color(String name) {
        try {
            return BossBar.Color.valueOf(name);
        } catch (IllegalArgumentException e) {
            return BossBar.Color.WHITE;
        }
    }

    static BossBar.Overlay overlay(String style) {
        return switch (style) {
            case "SEGMENTED_6" -> BossBar.Overlay.NOTCHED_6;
            case "SEGMENTED_10" -> BossBar.Overlay.NOTCHED_10;
            case "SEGMENTED_12" -> BossBar.Overlay.NOTCHED_12;
            case "SEGMENTED_20" -> BossBar.Overlay.NOTCHED_20;
            default -> BossBar.Overlay.PROGRESS;
        };
    }

    @Override
    public void playerListName(Player player, String template, Map<String, String> placeholders) {
        player.playerListName(template == null ? null : render(template, placeholders));
    }

    @Override
    public void decorate(ItemMeta meta, String nameTemplate, List<String> loreTemplates,
                         Map<String, String> placeholders) {
        meta.displayName(item(nameTemplate, placeholders));
        List<Component> lore = new ArrayList<>(loreTemplates.size());
        for (String line : loreTemplates) {
            lore.add(item(line, placeholders));
        }
        meta.lore(lore.isEmpty() ? null : lore);
    }

    private Component item(String template, Map<String, String> placeholders) {
        return render(template, placeholders).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Hex colours in the §x§r§r§g§g§b§b form Bukkit and PlaceholderAPI understand. */
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR)
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    @Override
    public String legacy(String template, Map<String, String> placeholders) {
        return LEGACY.serialize(render(template, placeholders));
    }

    @Override
    public String plain(String template, Map<String, String> placeholders) {
        return PlainTextComponentSerializer.plainText().serialize(render(template, placeholders));
    }
}
