package sh.pcx.xhomes.bukkit.command;

import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;

/**
 * One short player command ({@code /<name> args}), registered at runtime by
 * {@link ShortCommands}. It only forwards: {@link XHomesCommand} runs the subcommand with the
 * same handler, permission check and completion as {@code /<alias> <subcommand> args}, so the
 * two can never drift apart.
 *
 * <p>It names its plugin ({@link PluginIdentifiableCommand}), so another plugin that finds the
 * label taken can tell whose it is, as {@link ShortCommands} does in turn.
 */
final class ShortCommand extends Command implements PluginIdentifiableCommand {

    private final Plugin plugin;
    private final XHomesCommand root;
    private final String subcommand;

    /**
     * @param subcommand the root command's subcommand this runs
     * @param permission the subcommand's permission: a player without it is not offered the command
     */
    ShortCommand(Plugin plugin, XHomesCommand root, String subcommand, String name, List<String> aliases,
                 String description, String usage, String permission) {
        super(name, description, usage, aliases);
        this.plugin = plugin;
        this.root = root;
        this.subcommand = subcommand;
        setPermission(permission);
    }

    /** The subcommand this runs. */
    String subcommand() {
        return subcommand;
    }

    @Override
    public Plugin getPlugin() {
        return plugin;
    }

    /** On the sender's thread, like every command. */
    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        root.runShort(sender, label, subcommand, args);
        return true;
    }

    /** Any thread: completion reads only memory. */
    @Override
    public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
        return root.completeShort(sender, subcommand, args);
    }
}
