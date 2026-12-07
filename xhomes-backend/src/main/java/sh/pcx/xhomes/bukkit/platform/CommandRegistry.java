package sh.pcx.xhomes.bukkit.platform;

import java.util.Optional;
import org.bukkit.command.Command;

/**
 * The server's command map, for commands a plugin registers and removes while it runs (the
 * short player commands, see {@code ShortCommands}); plugin.yml commands do not need it. Exists
 * because Bukkit's API can register a command but not remove one: Paper and Folia expose the
 * map's commands ({@code CommandMap#getKnownCommands}), Spigot only through its server class,
 * so each platform supplies its own (see the paper and spigot source sets). No NMS either way.
 *
 * <h2>Threading</h2>
 * The main thread on Spigot and Paper, the global region thread on Folia. Folia reads the
 * command tree on every region thread, so a change there races with a command being typed at
 * the same moment; changes happen only on start and on reload, which keeps that rare.
 */
public interface CommandRegistry {

    /** Registers nothing and finds nothing: for a server whose command map cannot be reached. */
    CommandRegistry UNAVAILABLE = new CommandRegistry() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public Optional<Command> find(String label) {
            return Optional.empty();
        }

        @Override
        public void register(String prefix, Command command) {
        }

        @Override
        public void unregister(Command command) {
        }

        @Override
        public void sync() {
        }
    };

    /** False when this server's command map cannot be reached; nothing is registered then. */
    boolean available();

    /** The command that answers to {@code label} (lower case), whoever registered it. */
    Optional<Command> find(String label);

    /**
     * Registers {@code command} under its name and aliases, and as {@code prefix:<label>} for
     * each. Check every label with {@link #find} first: a label that is taken stays with its
     * current owner.
     */
    void register(String prefix, Command command);

    /** Removes every label that leads to {@code command}. Nothing happens for one that is not registered. */
    void unregister(Command command);

    /**
     * Sends the online players their new command list, so that the client completes the new
     * commands and no longer offers removed ones. Call once after a round of changes.
     */
    void sync();
}
