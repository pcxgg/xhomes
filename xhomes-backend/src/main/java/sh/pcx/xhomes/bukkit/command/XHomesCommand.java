package sh.pcx.xhomes.bukkit.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.config.Messages;
import sh.pcx.xhomes.bukkit.event.HomeTeleportEvent;
import sh.pcx.xhomes.bukkit.platform.AsyncCompleter;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.model.HomeNames;
import sh.pcx.xhomes.common.service.DataService;

/**
 * {@code /xhomes} (alias {@code /xh}): one command tree for every platform, as a list of
 * {@link Subcommand} records. Executed through Bukkit's CommandExecutor on all three platforms;
 * tab completion through the TabCompleter, or Paper's AsyncTabCompleteEvent where available
 * ({@link #complete} only reads the data cache, so it is safe on any thread).
 *
 * <p>Adding a subcommand: a {@link Subcommand} entry, a handler method, a {@code help-<name>}
 * message, a permission in plugin.yml (and under {@code xhomes.admin}), and completions in
 * {@link #complete}. The help only lists what the sender may use.
 *
 * <p>The home subcommands act on the sender's own homes, so they need a player. They read the
 * cache and never wait for the database; what the database makes of a new home (it has the last
 * word on the limit) comes back to the player's thread through {@link #whenDone}.
 */
public final class XHomesCommand implements CommandExecutor, TabCompleter, AsyncCompleter {

    /** Command name and alias, as declared in plugin.yml. */
    public static final Set<String> LABELS = Set.of("xhomes", "xh");

    private static final int MAX_COMPLETIONS = 50;

    @FunctionalInterface
    private interface Handler {
        /** @param args the arguments after the subcommand */
        void run(CommandSender sender, String label, String[] args);
    }

    /**
     * One subcommand. Its help text is the message {@code help-<name>}.
     *
     * @param syntax the arguments, for the help and usage lines
     */
    private record Subcommand(String name, List<String> aliases, String permission, String syntax,
                              Handler handler) {

        boolean matches(String word) {
            return name.equals(word) || aliases.contains(word);
        }

        String usage(String label) {
            return "/" + label + " " + name + (syntax.isEmpty() ? "" : " " + syntax);
        }
    }

    private final XHomesPlugin plugin;
    private final List<Subcommand> subcommands;

    public XHomesCommand(XHomesPlugin plugin) {
        this.plugin = plugin;
        this.subcommands = List.of(
                new Subcommand("home", List.of("tp"), "xhomes.home", "[name]", this::home),
                new Subcommand("set", List.of(), "xhomes.set", "[name]", this::set),
                new Subcommand("delete", List.of("del", "remove"), "xhomes.delete", "<name>", this::delete),
                new Subcommand("list", List.of("homes"), "xhomes.list", "", this::list),
                new Subcommand("reload", List.of(), "xhomes.reload", "", this::reload),
                new Subcommand("info", List.of("version"), "xhomes.info", "", this::info));
    }

    // ------------------------------------------------------------------ dispatch

    /** Runs on the sender's thread (the main thread, or the player's region on Folia). */
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            help(sender, label);
            return true;
        }
        Subcommand sub = find(args[0]);
        if (sub == null) {
            send(sender, "unknown-subcommand", "label", label);
            return true;
        }
        if (!allowed(sub, sender)) {
            send(sender, "no-permission");
            return true;
        }
        sub.handler().run(sender, label, Arrays.copyOfRange(args, 1, args.length));
        return true;
    }

    /** Whether the sender may use (and sees) the subcommand. */
    private boolean allowed(Subcommand sub, CommandSender sender) {
        return sender.hasPermission(sub.permission());
    }

    private Subcommand find(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        for (Subcommand sub : subcommands) {
            if (sub.matches(lower)) {
                return sub;
            }
        }
        return null;
    }

    private void help(CommandSender sender, String label) {
        send(sender, "help-header", "version", plugin.getDescription().getVersion());
        for (Subcommand sub : subcommands) {
            if (allowed(sub, sender)) {
                send(sender, "help-entry", "usage", sub.usage(label), "description",
                        plugin.text().plain(plugin.messages().get("help-" + sub.name()), Map.of()));
            }
        }
    }

    private void usage(CommandSender sender, String label, String subcommand) {
        send(sender, "usage", "usage", find(subcommand).usage(label));
    }

    // ------------------------------------------------------------------ subcommands

    private void reload(CommandSender sender, String label, String[] args) {
        XHomesPlugin.ReloadResult result = plugin.reload();
        if (result.error() != null) {
            send(sender, "reload-failed", "error", result.error());
            return;
        }
        send(sender, "reload-done");
        for (String problem : result.problems()) {
            send(sender, "reload-problem", "problem", problem);
        }
        if (result.storageChanged()) {
            send(sender, "reload-storage-changed");
        }
    }

    private void info(CommandSender sender, String label, String[] args) {
        DataService.Status status = plugin.data().status();
        send(sender, "info-header", "version", plugin.getDescription().getVersion(),
                "platform", plugin.platform().type().displayName());
        String state = plugin.text().plain(plugin.messages().get(!status.connected() ? "info-state-disconnected"
                : !status.loaded() ? "info-state-loading"
                : status.healthy() ? "info-state-connected" : "info-state-failing"), Map.of());
        send(sender, "info-storage", "storage", plugin.settings().storage().describe(), "state", state);
        send(sender, "info-data", "homes", String.valueOf(status.cached()),
                "pending", String.valueOf(status.pendingWrites()));
        if (status.lastError() != null) {
            send(sender, "info-error", "error", status.lastError());
        }
        send(sender, "info-features", "updates", state(plugin.settings().updateChecker()),
                "metrics", state(plugin.metricsOn()), "webhooks", state(plugin.settings().webhooks().enabled()));
    }

    /** The state-on or state-off word, as plain text for a placeholder. */
    private String state(boolean on) {
        return plugin.text().plain(plugin.messages().get(on ? "state-on" : "state-off"), Map.of());
    }

    // ------------------------------------------------------------------ homes

    /**
     * The player a home subcommand acts for, once their homes are known; otherwise the sender is
     * told why not and this returns null.
     */
    private Player homeOwner(CommandSender sender) {
        Player player = playerOnly(sender).orElse(null);
        if (player == null) {
            return null;
        }
        if (!plugin.data().status().loaded()) {
            // Before the first load the cache is empty, which must not be read as "no homes".
            send(sender, "home-unavailable");
            return null;
        }
        return player;
    }

    /**
     * The home name in {@code args}, or the default name when none was typed; null (and the
     * sender is told) when there are too many arguments or the name is not usable.
     */
    private String homeName(CommandSender sender, String label, String subcommand, String[] args) {
        if (args.length > 1) {
            usage(sender, label, subcommand);
            return null;
        }
        if (args.length == 0) {
            return plugin.settings().homes().defaultName();
        }
        String name = HomeNames.normalise(args[0]).orElse(null);
        if (name == null) {
            send(sender, "home-invalid-name");
        }
        return name;
    }

    /** The limit as the messages show it. */
    private String limitText(int limit) {
        return limit == HomeLimits.UNLIMITED
                ? plugin.text().plain(plugin.messages().get("home-limit-unlimited"), Map.of()) : String.valueOf(limit);
    }

    private void set(CommandSender sender, String label, String[] args) {
        Player player = homeOwner(sender);
        String name = player == null ? null : homeName(sender, label, "set", args);
        if (name == null) {
            return;
        }
        Location at = player.getLocation();
        if (at.getWorld() == null) {
            send(sender, "home-unavailable");
            return;
        }
        int limit = plugin.homeLimit(player);
        Home home = Home.create(player.getUniqueId(), name, at.getWorld().getName(), at.getX(), at.getY(), at.getZ(),
                at.getYaw(), at.getPitch(), plugin.data().now());
        DataService.HomeSet set = plugin.data().setHome(home, limit);
        // The database has the last word on the limit. While it is unreachable (empty) the
        // cache's answer stands: the home is queued and saved when the database is back.
        whenDone(sender, set.stored(), stored -> {
            int count = plugin.data().homes(player.getUniqueId()).size();
            switch (stored.orElse(set.cached())) {
                case CREATED -> send(sender, "home-set", "home", name, "count", String.valueOf(count),
                        "limit", limitText(limit));
                case MOVED -> send(sender, "home-moved", "home", name);
                case LIMIT_REACHED -> send(sender, "home-limit-reached", "count", String.valueOf(count),
                        "limit", limitText(limit));
            }
        });
    }

    private void home(CommandSender sender, String label, String[] args) {
        Player player = homeOwner(sender);
        String name = player == null ? null : homeName(sender, label, "home", args);
        if (name == null) {
            return;
        }
        Home home = plugin.data().home(player.getUniqueId(), name).orElse(null);
        if (home == null) {
            if (args.length == 0 && plugin.data().homes(player.getUniqueId()).isEmpty()) {
                send(sender, "home-none", "label", label);
            } else {
                send(sender, "home-not-found", "home", name);
            }
            return;
        }
        // The world is looked up and the event fired on the global thread; the teleport itself
        // belongs to the player's thread.
        plugin.scheduler().runGlobal(() -> {
            World world = plugin.getServer().getWorld(home.world());
            if (world == null) {
                send(sender, "home-world-missing", "home", name, "world", home.world());
                return;
            }
            Location to = new Location(world, home.x(), home.y(), home.z(), home.yaw(), home.pitch());
            HomeTeleportEvent event = new HomeTeleportEvent(player, name, to);
            plugin.getServer().getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return;
            }
            plugin.scheduler().runForEntity(player, () -> plugin.platform().teleport(player, to,
                    () -> send(sender, "home-teleported", "home", name)), null);
        });
    }

    private void delete(CommandSender sender, String label, String[] args) {
        Player player = homeOwner(sender);
        if (player == null) {
            return;
        }
        if (args.length != 1) {
            usage(sender, label, "delete");
            return;
        }
        String name = HomeNames.normalise(args[0]).orElse(null);
        if (name == null || !plugin.data().deleteHome(player.getUniqueId(), name, plugin.data().now())) {
            send(sender, "home-not-found", "home", args[0]);
            return;
        }
        send(sender, "home-deleted", "home", name);
    }

    private void list(CommandSender sender, String label, String[] args) {
        Player player = homeOwner(sender);
        if (player == null) {
            return;
        }
        List<Home> homes = plugin.data().homes(player.getUniqueId());
        if (homes.isEmpty()) {
            send(sender, "home-none", "label", label);
            return;
        }
        send(sender, "home-list", "count", String.valueOf(homes.size()), "limit", limitText(plugin.homeLimit(player)),
                "homes", String.join(", ", homes.stream().map(Home::name).toList()));
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The sender as a player, for a subcommand (or a form of one) that only a player can use;
     * anyone else is told {@code players-only} and gets empty.
     */
    private Optional<Player> playerOnly(CommandSender sender) {
        if (sender instanceof Player player) {
            return Optional.of(player);
        }
        send(sender, "players-only");
        return Optional.empty();
    }

    /**
     * Runs {@code then} with the future's value on the sender's thread (immediately when the
     * future is already complete); a failure is reported as a storage error.
     */
    private <T> void whenDone(CommandSender sender, CompletableFuture<T> future, Consumer<T> then) {
        if (future.isDone()) {
            deliver(sender, future, then);
            return;
        }
        future.whenComplete((value, error) -> plugin.scheduler().runFor(sender, () -> deliver(sender, future, then)));
    }

    private <T> void deliver(CommandSender sender, CompletableFuture<T> future, Consumer<T> then) {
        T value;
        try {
            value = future.join();
        } catch (CompletionException | CancellationException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            send(sender, "storage-error", "error", cause.getMessage() == null ? cause.toString() : cause.getMessage());
            return;
        }
        then.accept(value);
    }

    private void send(CommandSender sender, String key, String... placeholders) {
        plugin.text().send(sender, plugin.messages().get(key), Messages.placeholders(placeholders));
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return complete(sender, args);
    }

    /** Any thread: reads only the data cache. */
    @Override
    public List<String> complete(CommandSender sender, String[] args) {
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            if ("help".startsWith(prefix)) {
                out.add("help");
            }
            for (Subcommand sub : subcommands) {
                if (!allowed(sub, sender)) {
                    continue;
                }
                if (sub.name().startsWith(prefix)) {
                    out.add(sub.name());
                }
                for (String alias : sub.aliases()) {
                    if (!prefix.isEmpty() && alias.startsWith(prefix)) {
                        out.add(alias);
                    }
                }
            }
            return out;
        }
        Subcommand sub = find(args[0]);
        if (sub == null || !allowed(sub, sender)) {
            return List.of();
        }
        String current = args[args.length - 1];
        int index = args.length - 2;
        return switch (sub.name()) {
            case "home", "delete" -> index == 0 ? homeNames(sender, current) : List.of();
            default -> List.of();
        };
    }

    /** The sender's own homes whose names start with {@code prefix}. */
    private List<String> homeNames(CommandSender sender, String prefix) {
        if (!(sender instanceof Player player)) {
            return List.of();
        }
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Home home : plugin.data().homes(player.getUniqueId())) {
            if (home.name().startsWith(lower)) {
                out.add(home.name());
            }
        }
        return out.size() > MAX_COMPLETIONS ? out.subList(0, MAX_COMPLETIONS) : out;
    }
}
