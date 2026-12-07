package sh.pcx.xhomes.bukkit.command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.platform.CommandRegistry;
import sh.pcx.xhomes.common.config.ShortCommandSettings;

/**
 * Registers the short player commands that {@code short-commands} in config.yml asks for, and
 * removes them again on reload and disable. Each one forwards to a subcommand of
 * {@link XHomesCommand} (see {@link ShortCommand}).
 *
 * <h2>Never taking another plugin's name</h2>
 * A label that already answers to a command (another plugin's, the server's, or this plugin's
 * own root command) is left alone: the short command, or that one alias of it, is skipped and
 * the reason is reported as one line naming the owner and the setting to change. The plugin
 * registers its short commands one tick after it is enabled, when the server has finished
 * starting and every other plugin has registered its commands, so the check sees them all.
 *
 * <h2>Threading</h2>
 * As {@link CommandRegistry}: the main thread, or on Folia the thread the reload runs on.
 */
public final class ShortCommands {

    private final Plugin plugin;
    private final XHomesCommand root;
    private final CommandRegistry registry;
    private final List<ShortCommand> registered = new ArrayList<>();
    /** Subcommand to registered name, replaced whole after each change, for {@link #nameFor} on any thread. */
    private volatile Map<String, String> names = Map.of();

    public ShortCommands(Plugin plugin, XHomesCommand root, CommandRegistry registry) {
        this.plugin = plugin;
        this.root = root;
        this.registry = registry;
    }

    /**
     * Removes the short commands registered now and registers the ones {@code settings} switches
     * on (whose subcommand's feature is on), then sends players the new command list when
     * anything changed.
     *
     * @return one line per short command or alias that was skipped because its name is taken,
     *         to log and to show to whoever reloaded
     */
    public List<String> apply(ShortCommandSettings settings) {
        boolean changed = !registered.isEmpty();
        clear();
        if (!registry.available()) {
            // Reported once by the platform when it found no command map.
            return List.of();
        }
        List<String> problems = new ArrayList<>();
        String prefix = plugin.getName().toLowerCase(Locale.ROOT);
        for (ShortCommandSettings.ShortCommand entry : settings.enabled()) {
            String path = "short-commands." + entry.subcommand();
            Optional<String> owner = owner(entry.name());
            if (owner.isPresent()) {
                problems.add(path + ": /" + entry.name() + " is already a command of " + owner.get()
                        + ", so it is not registered; give it another name in config.yml");
                continue;
            }
            List<String> aliases = new ArrayList<>();
            for (String alias : entry.aliases()) {
                Optional<String> aliasOwner = owner(alias);
                if (aliasOwner.isPresent()) {
                    problems.add(path + ".aliases: /" + alias + " is already a command of " + aliasOwner.get()
                            + ", so that alias is not registered");
                } else {
                    aliases.add(alias);
                }
            }
            Optional<ShortCommand> command = root.shortCommand(entry.subcommand(), entry.name(), aliases);
            if (command.isEmpty()) {
                // The subcommand's feature is switched off.
                continue;
            }
            registry.register(prefix, command.get());
            registered.add(command.get());
            changed = true;
        }
        names = currentNames();
        if (changed) {
            registry.sync();
        }
        return problems;
    }

    /** Removes every short command this plugin registered; players' lists follow on the next sync. */
    public void clear() {
        for (ShortCommand command : registered) {
            registry.unregister(command);
        }
        registered.clear();
        names = Map.of();
    }

    /** The labels registered now, names first, for /info and the tests. */
    public List<String> labels() {
        List<String> out = new ArrayList<>();
        for (ShortCommand command : registered) {
            out.add(command.getName());
            out.addAll(command.getAliases());
        }
        return out;
    }

    /**
     * The name of the registered short command for {@code subcommand}, for a message that tells
     * a player what to type next; empty when that short command is off or its name was taken.
     * Any thread: a player's region on Folia asks while a reload may be changing the commands.
     */
    public Optional<String> nameFor(String subcommand) {
        return Optional.ofNullable(names.get(subcommand));
    }

    private Map<String, String> currentNames() {
        Map<String, String> out = new HashMap<>();
        for (ShortCommand command : registered) {
            out.put(command.subcommand(), command.getName());
        }
        return Map.copyOf(out);
    }

    /** Who already answers to {@code label}: a plugin's name, or "the server". Empty when it is free. */
    private Optional<String> owner(String label) {
        Optional<Command> existing = registry.find(label);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        if (existing.get() instanceof PluginIdentifiableCommand owned) {
            String name = owned.getPlugin().getName();
            return Optional.of(owned.getPlugin() == plugin ? name + " itself" : name);
        }
        return Optional.of("the server");
    }
}
