package sh.pcx.xhomes.bukkit.paper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import sh.pcx.xhomes.bukkit.platform.CommandRegistry;
import sh.pcx.xhomes.bukkit.platform.Scheduler;

/**
 * The command map on Paper and Folia, through Paper's own API: {@code Server#getCommandMap} and
 * {@code CommandMap#getKnownCommands}, whose changes Paper carries into its Brigadier command
 * tree. Threading as in {@link CommandRegistry}.
 */
final class PaperCommandRegistry implements CommandRegistry {

    private final Plugin plugin;
    private final Scheduler scheduler;

    PaperCommandRegistry(Plugin plugin, Scheduler scheduler) {
        this.plugin = plugin;
        this.scheduler = scheduler;
    }

    private CommandMap map() {
        return plugin.getServer().getCommandMap();
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public Optional<Command> find(String label) {
        return Optional.ofNullable(map().getCommand(label));
    }

    @Override
    public void register(String prefix, Command command) {
        map().register(prefix, command);
    }

    @Override
    public void unregister(Command command) {
        CommandMap map = map();
        Map<String, Command> known = map.getKnownCommands();
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, Command> entry : known.entrySet()) {
            if (entry.getValue() == command) {
                labels.add(entry.getKey());
            }
        }
        // Removed one by one: Paper's map forwards remove() to the Brigadier tree.
        for (String label : labels) {
            known.remove(label);
        }
        command.unregister(map);
    }

    /** Each player's command list is rebuilt on their own thread (their region on Folia). */
    @Override
    public void sync() {
        for (Player player : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            scheduler.runForEntity(player, player::updateCommands, null);
        }
    }
}
