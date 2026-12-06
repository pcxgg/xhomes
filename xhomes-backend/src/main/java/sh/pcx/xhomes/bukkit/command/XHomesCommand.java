package sh.pcx.xhomes.bukkit.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.config.Messages;
import sh.pcx.xhomes.bukkit.platform.AsyncCompleter;
import sh.pcx.xhomes.common.model.PlayerRecord;
import sh.pcx.xhomes.common.service.DataService;

/**
 * {@code /xhomes} (alias {@code /xh}): one command tree for every platform, as a list of
 * {@link Subcommand} records. Executed through Bukkit's CommandExecutor on all three platforms;
 * tab completion through the TabCompleter, or Paper's AsyncTabCompleteEvent where available
 * ({@link #complete} only reads the data cache and the online player list, so it is safe on
 * any thread).
 *
 * <p>Adding a subcommand: a {@link Subcommand} entry, a handler method, a {@code help-<name>}
 * message, a permission in plugin.yml (and under {@code xhomes.admin}), and completions in
 * {@link #complete}. The help only lists what the sender may use.
 *
 * <p>Player names are resolved from the online players, then the cache, then the database
 * (asynchronously). {@code Bukkit.getOfflinePlayer(String)}, which can block on a web lookup,
 * is never used.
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
                // TEMPLATE-SAMPLE: the sample feature's subcommand.
                new Subcommand("seen", List.of(), "xhomes.seen", "<player>", this::seen),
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

    /**
     * Whether the sender may use (and sees) the subcommand. A subcommand of a feature that is
     * switched off counts as missing.
     */
    private boolean allowed(Subcommand sub, CommandSender sender) {
        return switch (sub.name()) {
            // TEMPLATE-SAMPLE: the sample feature's switch.
            case "seen" -> plugin.settings().seen().enabled() && sender.hasPermission(sub.permission());
            default -> sender.hasPermission(sub.permission());
        };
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
        send(sender, "info-data", "players", String.valueOf(status.cached()),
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

    // TEMPLATE-SAMPLE begin: the sample feature's subcommand.

    private void seen(CommandSender sender, String label, String[] args) {
        if (args.length != 1) {
            usage(sender, label, "seen");
            return;
        }
        String name = args[0];
        Player online = Bukkit.getPlayerExact(name);
        Optional<PlayerRecord> cached = online != null ? plugin.data().player(online.getUniqueId())
                : plugin.data().player(name);
        CompletableFuture<Optional<PlayerRecord>> found = cached.isPresent()
                ? CompletableFuture.completedFuture(cached) : plugin.data().findPlayer(name);
        whenDone(sender, found, record -> {
            if (record.isEmpty()) {
                send(sender, "player-not-found", "player", name);
                return;
            }
            PlayerRecord player = record.get();
            long now = plugin.data().now();
            if (online != null) {
                send(sender, "seen-online", "player", player.name(), "joins", String.valueOf(player.joins()),
                        "first", plugin.messages().duration(now - player.firstSeen()));
            } else {
                send(sender, "seen-offline", "player", player.name(), "joins", String.valueOf(player.joins()),
                        "time", plugin.messages().duration(now - player.lastSeen()));
            }
        });
    }

    // TEMPLATE-SAMPLE end

    // ------------------------------------------------------------------ helpers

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

    /** Any thread: reads only the data cache and the online player list. */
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
            // TEMPLATE-SAMPLE: the sample feature's completion.
            case "seen" -> index == 0 ? names(current) : List.of();
            default -> List.of();
        };
    }

    /** Online and cached names starting with {@code prefix}, sorted. */
    private List<String> names(String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        Set<String> out = new LinkedHashSet<>();
        List<Player> players;
        try {
            players = List.copyOf(Bukkit.getOnlinePlayers());
        } catch (java.util.ConcurrentModificationException e) {
            // Completing off the main thread while someone joins; the cache still answers.
            players = List.of();
        }
        for (Player player : players) {
            if (player.getName().toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(player.getName());
            }
        }
        out.addAll(plugin.data().namesStartingWith(prefix, MAX_COMPLETIONS));
        List<String> sorted = new ArrayList<>(out);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        return sorted.size() > MAX_COMPLETIONS ? sorted.subList(0, MAX_COMPLETIONS) : sorted;
    }
}
