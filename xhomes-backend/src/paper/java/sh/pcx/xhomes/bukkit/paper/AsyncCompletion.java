package sh.pcx.xhomes.bukkit.paper;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import sh.pcx.xhomes.bukkit.platform.AsyncCompleter;

/**
 * Answers tab completion for the command off the main thread. Paper fires this event on a
 * network thread before falling back to the synchronous TabCompleter.
 */
final class AsyncCompletion implements Listener {

    private final AsyncCompleter completer;
    private final Set<String> labels;
    private final String namespace;

    /** @param namespace the plugin name in lower case, as in {@code /<namespace>:<label>} */
    AsyncCompletion(AsyncCompleter completer, Set<String> labels, String namespace) {
        this.completer = completer;
        this.labels = labels;
        this.namespace = namespace;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onTabComplete(AsyncTabCompleteEvent event) {
        if (!event.isCommand() || event.isHandled()) {
            return;
        }
        String[] args = arguments(event.getBuffer(), labels, namespace);
        if (args == null) {
            return;
        }
        List<String> completions = completer.complete(event.getSender(), args);
        event.setCompletions(completions);
        event.setHandled(true);
    }

    /**
     * The arguments after the label of {@code buffer} ("/xh help 2" gives ["help", "2"]), or
     * null when the buffer is not this command or has no argument yet.
     */
    static String[] arguments(String buffer, Set<String> labels, String namespace) {
        String text = buffer.startsWith("/") ? buffer.substring(1) : buffer;
        int space = text.indexOf(' ');
        if (space < 0) {
            return null;
        }
        String label = text.substring(0, space).toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            if (!label.substring(0, colon).equals(namespace)) {
                return null;
            }
            label = label.substring(colon + 1);
        }
        if (!labels.contains(label)) {
            return null;
        }
        return text.substring(space + 1).split(" ", -1);
    }
}
