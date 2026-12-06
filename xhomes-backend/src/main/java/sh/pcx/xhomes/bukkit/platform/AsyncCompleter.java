package sh.pcx.xhomes.bukkit.platform;

import java.util.List;
import org.bukkit.command.CommandSender;

/**
 * Tab completion that is safe to compute on any thread: it reads only in-memory state
 * (the data cache and the online player list), never the database or world state. Exists so
 * the command can answer completions off the main thread on Paper.
 */
@FunctionalInterface
public interface AsyncCompleter {

    /** @param args the arguments after the label; the last one is the word being typed */
    List<String> complete(CommandSender sender, String[] args);
}
