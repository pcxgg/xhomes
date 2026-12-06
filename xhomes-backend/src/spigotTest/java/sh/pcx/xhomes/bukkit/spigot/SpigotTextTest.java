package sh.pcx.xhomes.bukkit.spigot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.bukkit.platform.BossBarHandle;

/**
 * {@link SpigotText} on the classpath it has on a Spigot server: spigot-api 1.21.1 and the
 * Adventure 4 it shades (unrelocated here; the build relocates the same classes). Spigot's
 * Player and ItemMeta are interfaces, stood in for by dynamic proxies that record the calls;
 * the audiences BukkitAudiences would hand out are fakes, because BukkitAudiences needs a running
 * CraftBukkit server.
 */
class SpigotTextTest {

    /** An audience that keeps what it was sent. */
    static final class RecordingAudience implements Audience {
        final List<Component> messages = new ArrayList<>();
        final List<Component> actionBars = new ArrayList<>();
        final List<BossBar> shown = new ArrayList<>();
        final List<BossBar> hidden = new ArrayList<>();

        @Override
        public void sendMessage(Component message) {
            messages.add(message);
        }

        @Override
        public void sendActionBar(Component message) {
            actionBars.add(message);
        }

        @Override
        public void showBossBar(BossBar bar) {
            shown.add(bar);
        }

        @Override
        public void hideBossBar(BossBar bar) {
            hidden.add(bar);
        }
    }

    private final Map<Object, RecordingAudience> audiences = new HashMap<>();
    private boolean closed;
    private final SpigotText text = new SpigotText(new SpigotText.Audiences() {
        @Override
        public Audience sender(CommandSender sender) {
            return audiences.computeIfAbsent(sender, s -> new RecordingAudience());
        }

        @Override
        public Audience player(Player player) {
            return audiences.computeIfAbsent(player, p -> new RecordingAudience());
        }

        @Override
        public void close() {
            closed = true;
        }
    });

    /** Calls made on a proxied Bukkit object: method name and arguments. */
    private final List<List<Object>> calls = new ArrayList<>();

    private <T> T fake(Class<T> type, String name) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (self, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    case "toString" -> type.getSimpleName() + " " + name;
                    default -> {
                        List<Object> call = new ArrayList<>();
                        call.add(method.getName());
                        if (args != null) {
                            call.addAll(Arrays.asList(args));
                        }
                        calls.add(call);
                        yield method.getReturnType() == boolean.class ? false : null;
                    }
                }));
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void theActionBarIsRenderedWithUnparsedPlaceholders() {
        Player alice = fake(Player.class, "Alice");
        text.actionBar(alice, "<red>❤ <points>/<max> points", Map.of("points", "<bold>2", "max", "3"));

        RecordingAudience audience = audiences.get(alice);
        assertEquals(1, audience.actionBars.size());
        Component bar = audience.actionBars.get(0);
        assertEquals("❤ <bold>2/3 points", plain(bar), "a value cannot inject formatting");
        assertEquals(NamedTextColor.RED, bar.color());
    }

    @Test
    void chatGoesThroughTheSendersAudience() {
        CommandSender console = fake(CommandSender.class, "CONSOLE");
        text.send(console, "<green>Welcome <player>.", Map.of("player", "Alice"));
        assertEquals("Welcome Alice.", plain(audiences.get(console).messages.get(0)));
    }

    @Test
    void theBossBarIsShownOnceUpdatedAndHidden() {
        Player alice = fake(Player.class, "Alice");
        BossBarHandle handle = text.bossBar(alice);
        handle.hide(); // not shown: nothing happens
        RecordingAudience audience = audiences.computeIfAbsent(alice,
                p -> new RecordingAudience());
        assertTrue(audience.hidden.isEmpty());

        handle.show("<yellow>Countdown: <time>", Map.of("time", "5m"), 0.5f, "RED", "SEGMENTED_10");
        assertEquals(1, audience.shown.size());
        BossBar bar = audience.shown.get(0);
        assertEquals("Countdown: 5m", plain(bar.name()));
        assertEquals(0.5f, bar.progress());
        assertEquals(BossBar.Color.RED, bar.color());
        assertEquals(BossBar.Overlay.NOTCHED_10, bar.overlay());

        // An update changes the shown bar in place; out-of-range values are clamped and an
        // unknown colour or style falls back to white and a plain bar.
        handle.show("<yellow>Countdown: <time>", Map.of("time", "4m"), 1.5f, "ORANGE", "WAVY");
        assertEquals(1, audience.shown.size());
        assertEquals("Countdown: 4m", plain(bar.name()));
        assertEquals(1f, bar.progress());
        assertEquals(BossBar.Color.WHITE, bar.color());
        assertEquals(BossBar.Overlay.PROGRESS, bar.overlay());
        handle.show("x", Map.of(), -1f, "BLUE", "SEGMENTED_20");
        assertEquals(0f, bar.progress());
        assertEquals(BossBar.Overlay.NOTCHED_20, bar.overlay());

        handle.hide();
        assertEquals(List.of(bar), audience.hidden);
        handle.hide();
        assertEquals(1, audience.hidden.size());

        handle.show("again", Map.of(), 0.1f, "GREEN", "SOLID");
        assertEquals(2, audience.shown.size());
        assertNotNull(audience.shown.get(1));
    }

    @Test
    void thePlayerListNameIsALegacyStringWithHexColours() {
        Player alice = fake(Player.class, "Alice");
        text.playerListName(alice, "<#ff8800>[<rank>] <white><player>", Map.of("rank", "2", "player", "Alice"));
        text.playerListName(alice, null, Map.of());

        assertEquals(List.of(
                List.of("setPlayerListName", "§x§f§f§8§8§0§0[2] §fAlice"),
                Arrays.asList("setPlayerListName", null)), calls);
    }

    @Test
    void itemsGetALegacyNameAndLore() {
        ItemMeta meta = fake(ItemMeta.class, "meta");
        text.decorate(meta, "<gold>Magic Token", List.of("<gray>Belongs to <player>", "<gray>Hold it"),
                Map.of("player", "a player"));
        text.decorate(meta, "<gold>Plain", List.of(), Map.of());

        assertEquals(List.of(
                List.of("setDisplayName", "§6Magic Token"),
                List.of("setLore", List.of("§7Belongs to a player", "§7Hold it")),
                List.of("setDisplayName", "§6Plain"),
                Arrays.asList("setLore", null)), calls);
    }

    @Test
    void kicksAndLoginRefusalsTakeLegacyStrings() {
        Player alice = fake(Player.class, "Alice");
        text.kick(alice, "<red>Back in <time>", Map.of("time", "1d"));
        assertEquals(List.of(List.of("kickPlayer", "§cBack in 1d")), calls);
        assertEquals("§cBack in 1d", text.legacy("<red>Back in <time>", Map.of("time", "1d")));
        assertEquals("Back in 1d", text.plain("<red>Back in <time>", Map.of("time", "1d")));
    }

    @Test
    void closeClosesTheAudiences() {
        text.close();
        assertTrue(closed);
    }

    @Test
    void theAdventureOnThisClasspathIsVersion4() {
        // The Adventure 5 that Paper 26.3 ships must not be what this test runs on.
        assertSame(TextColor.class.getClassLoader(), BossBar.class.getClassLoader());
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.papermc.paper.text.PaperComponents"));
        String location = Component.class.getProtectionDomain().getCodeSource().getLocation().toString();
        assertTrue(location.contains("adventure-api-4."), location);
    }
}
