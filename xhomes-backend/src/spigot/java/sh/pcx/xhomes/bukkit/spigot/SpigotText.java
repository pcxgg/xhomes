package sh.pcx.xhomes.bukkit.spigot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.platform.BossBarHandle;
import sh.pcx.xhomes.bukkit.platform.Text;

/**
 * {@link Text} on Spigot, which ships no Adventure. Uses MiniMessage and
 * adventure-platform-bukkit from the plugin jar, relocated to {@code sh.pcx.xhomes.lib.kyori}
 * at build time. Chat goes through the audience; kick and login screens take legacy strings
 * on Spigot, so those are serialized with hex colour support.
 */
final class SpigotText implements Text {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR)
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    /**
     * Where the Adventure output goes: adventure-platform-bukkit's audiences on a server, a fake
     * in tests (BukkitAudiences needs a running CraftBukkit server).
     */
    interface Audiences {
        Audience sender(CommandSender sender);

        Audience player(Player player);

        void close();

        static Audiences of(BukkitAudiences audiences) {
            return new Audiences() {
                @Override
                public Audience sender(CommandSender sender) {
                    return audiences.sender(sender);
                }

                @Override
                public Audience player(Player player) {
                    return audiences.player(player);
                }

                @Override
                public void close() {
                    audiences.close();
                }
            };
        }
    }

    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final Audiences audiences;

    SpigotText(Plugin plugin) {
        this(Audiences.of(BukkitAudiences.create(plugin)));
    }

    SpigotText(Audiences audiences) {
        this.audiences = audiences;
    }

    private Component render(String template, Map<String, String> placeholders) {
        List<TagResolver> resolvers = new ArrayList<>(placeholders.size());
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            resolvers.add(Placeholder.unparsed(entry.getKey(), entry.getValue() == null ? "" : entry.getValue()));
        }
        return miniMessage.deserialize(template, TagResolver.resolver(resolvers));
    }

    @Override
    public void send(CommandSender to, String template, Map<String, String> placeholders) {
        audiences.sender(to).sendMessage(render(template, placeholders));
    }

    @Override
    public void kick(Player player, String template, Map<String, String> placeholders) {
        player.kickPlayer(LEGACY.serialize(render(template, placeholders)));
    }

    @Override
    public void disallow(AsyncPlayerPreLoginEvent event, AsyncPlayerPreLoginEvent.Result result, String template,
                         Map<String, String> placeholders) {
        event.disallow(result, LEGACY.serialize(render(template, placeholders)));
    }

    @Override
    public void actionBar(Player player, String template, Map<String, String> placeholders) {
        audiences.player(player).sendActionBar(render(template, placeholders));
    }

    @Override
    public BossBarHandle bossBar(Player player) {
        return new BossBarHandle() {
            private BossBar bar;
            private Audience shownTo;

            @Override
            public void show(String template, Map<String, String> placeholders, float progress, String color,
                             String style) {
                Component name = render(template, placeholders);
                float value = Math.max(0f, Math.min(1f, progress));
                BossBar.Color barColor;
                try {
                    barColor = BossBar.Color.valueOf(color);
                } catch (IllegalArgumentException e) {
                    barColor = BossBar.Color.WHITE;
                }
                BossBar.Overlay overlay = switch (style) {
                    case "SEGMENTED_6" -> BossBar.Overlay.NOTCHED_6;
                    case "SEGMENTED_10" -> BossBar.Overlay.NOTCHED_10;
                    case "SEGMENTED_12" -> BossBar.Overlay.NOTCHED_12;
                    case "SEGMENTED_20" -> BossBar.Overlay.NOTCHED_20;
                    default -> BossBar.Overlay.PROGRESS;
                };
                if (bar == null) {
                    bar = BossBar.bossBar(name, value, barColor, overlay);
                    shownTo = audiences.player(player);
                    shownTo.showBossBar(bar);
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
                    shownTo.hideBossBar(bar);
                    bar = null;
                    shownTo = null;
                }
            }
        };
    }

    @Override
    public void playerListName(Player player, String template, Map<String, String> placeholders) {
        player.setPlayerListName(template == null ? null : LEGACY.serialize(render(template, placeholders)));
    }

    @Override
    public void decorate(ItemMeta meta, String nameTemplate, List<String> loreTemplates,
                         Map<String, String> placeholders) {
        // Spigot turns legacy text that starts with a colour into a non-italic name.
        meta.setDisplayName(LEGACY.serialize(render(nameTemplate, placeholders)));
        List<String> lore = new ArrayList<>(loreTemplates.size());
        for (String line : loreTemplates) {
            lore.add(LEGACY.serialize(render(line, placeholders)));
        }
        meta.setLore(lore.isEmpty() ? null : lore);
    }

    @Override
    public String legacy(String template, Map<String, String> placeholders) {
        return LEGACY.serialize(render(template, placeholders));
    }

    @Override
    public String plain(String template, Map<String, String> placeholders) {
        // What the plain-text serializer does, without shipping that extra library.
        StringBuilder out = new StringBuilder();
        ComponentFlattener.basic().flatten(render(template, placeholders), out::append);
        return out.toString();
    }

    @Override
    public void close() {
        audiences.close();
    }
}
