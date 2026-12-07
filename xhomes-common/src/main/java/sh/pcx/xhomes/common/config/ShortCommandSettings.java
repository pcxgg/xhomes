package sh.pcx.xhomes.common.config;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The {@code short-commands:} section: player commands that run one subcommand of the root
 * command directly ({@code /<name>} for {@code /<alias> <subcommand>}), with the same handler and the same
 * permission. Each can be switched off or renamed, because a short name is far more likely than
 * the plugin's own command to clash with another plugin's. Immutable; any thread.
 *
 * <p>Which subcommands offer one is the plugin's choice, made in {@link #OFFERED}; config.yml
 * only switches and renames them. A key under {@code short-commands} that is not offered is
 * reported and ignored.
 *
 * @param commands one entry per offered short command, in the order of {@link #OFFERED}
 */
public record ShortCommandSettings(List<ShortCommand> commands) {

    /**
     * One short command.
     *
     * @param subcommand the root command's subcommand it runs; its key in config.yml
     * @param enabled    register it at all
     * @param name       the command, lower case, without the slash
     * @param aliases    more names for it, lower case
     */
    public record ShortCommand(String subcommand, boolean enabled, String name, List<String> aliases) {

        public ShortCommand {
            aliases = List.copyOf(aliases);
        }

        /** The name, then the aliases. */
        public List<String> labels() {
            List<String> out = new ArrayList<>();
            out.add(name);
            out.addAll(aliases);
            return out;
        }
    }

    /**
     * The subcommands that offer a short command, with the defaults: on, named as players know
     * them from other home plugins ({@code /home}, {@code /sethome}, {@code /delhome},
     * {@code /homes}). Add an entry to give another subcommand one, and its section to config.yml.
     */
    public static final List<ShortCommand> OFFERED = List.of(
            new ShortCommand("home", true, "home", List.of()),
            new ShortCommand("set", true, "sethome", List.of()),
            new ShortCommand("delete", true, "delhome", List.of()),
            new ShortCommand("list", true, "homes", List.of()));

    /** The defaults, for code that runs before the config was read. */
    public static final ShortCommandSettings DEFAULTS = new ShortCommandSettings(OFFERED);

    /** What a command name may be: what Bukkit accepts and a player can type, lower case. */
    private static final Pattern LABEL = Pattern.compile("[a-z0-9_-]{1,32}");

    public ShortCommandSettings {
        commands = List.copyOf(commands);
    }

    /** The entries that are switched on. */
    public List<ShortCommand> enabled() {
        return commands.stream().filter(ShortCommand::enabled).toList();
    }

    static ShortCommandSettings read(ConfigReader reader) {
        return read(reader, OFFERED);
    }

    /** Reads the section for the short commands in {@code offers}; a plugin may offer none. */
    static ShortCommandSettings read(ConfigReader reader, List<ShortCommand> offers) {
        List<String> known = offers.stream().map(ShortCommand::subcommand).toList();
        for (String key : reader.keys("short-commands")) {
            if (!known.contains(key)) {
                reader.problem("short-commands." + key + ": there is no such short command ("
                        + (known.isEmpty() ? "this plugin has none"
                        : (known.size() == 1 ? "there is " : "there are ") + String.join(", ", known))
                        + "), ignoring it");
            }
        }
        // A name may be used once over all the entries; a second use is dropped.
        Set<String> taken = new HashSet<>();
        List<ShortCommand> out = new ArrayList<>();
        for (ShortCommand offered : offers) {
            String path = "short-commands." + offered.subcommand();
            boolean enabled = reader.bool(path + ".enabled", offered.enabled());
            String name = reader.string(path + ".name", offered.name()).trim().toLowerCase(Locale.ROOT);
            if (name.startsWith("/")) {
                name = name.substring(1);
            }
            if (!LABEL.matcher(name).matches()) {
                reader.problem(path + ".name: '" + name + "' is not a command name (letters, digits, - and _, "
                        + "at most 32), using " + offered.name());
                name = offered.name();
            }
            if (enabled && !taken.add(name)) {
                reader.problem(path + ".name: /" + name + " is used twice under short-commands, so this one is "
                        + "switched off; give it another name");
                enabled = false;
            }
            List<String> aliases = new ArrayList<>();
            for (String raw : reader.stringList(path + ".aliases", offered.aliases())) {
                String alias = raw.trim().toLowerCase(Locale.ROOT);
                if (alias.startsWith("/")) {
                    alias = alias.substring(1);
                }
                if (!LABEL.matcher(alias).matches()) {
                    reader.problem(path + ".aliases: '" + alias + "' is not a command name, ignoring it");
                } else if (enabled && !taken.add(alias)) {
                    reader.problem(path + ".aliases: /" + alias + " is used twice under short-commands, ignoring "
                            + "it here");
                } else if (enabled || !aliases.contains(alias)) {
                    aliases.add(alias);
                }
            }
            out.add(new ShortCommand(offered.subcommand(), enabled, name, aliases));
        }
        return new ShortCommandSettings(out);
    }
}
