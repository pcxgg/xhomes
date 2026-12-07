package sh.pcx.xhomes.bukkit.platform;

import java.lang.reflect.InvocationTargetException;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Everything that differs between Spigot, Paper and Folia, behind one interface. The shared
 * code only ever talks to a {@code Platform}; see {@link Scheduler} and {@link Text} for the
 * rules each part enforces.
 */
public interface Platform {

    PlatformType type();

    Scheduler scheduler();

    Text text();

    /**
     * Serves the command's tab completion off the main thread where the platform supports it
     * (Paper's AsyncTabCompleteEvent). Elsewhere the Bukkit TabCompleter is used.
     *
     * @param labels the command's name and aliases, lower case
     */
    default void enableAsyncCompletion(Plugin plugin, AsyncCompleter completer, java.util.Set<String> labels) {
    }

    /**
     * The server's command map, for commands registered and removed at runtime (the short player
     * commands). {@link CommandRegistry#UNAVAILABLE} where it cannot be reached.
     */
    default CommandRegistry commands() {
        return CommandRegistry.UNAVAILABLE;
    }

    /**
     * True while the server is shutting down, when the platform can tell (Paper and Folia).
     * On Spigot plugins are disabled before players are disconnected, so it is not needed.
     */
    default boolean isStopping() {
        return false;
    }

    /**
     * Moves the player, then runs {@code then} on the player's entity thread. Spigot teleports
     * at once; Paper and Folia teleport asynchronously (Folia forbids a synchronous teleport into
     * another region). Call on the player's entity thread.
     */
    default void teleport(Player player, Location to, Runnable then) {
        player.teleport(to);
        then.run();
    }

    /** Releases platform resources (audiences). Called once on disable. */
    default void close() {
        text().close();
    }

    /** Detects the server software and creates its platform. */
    static Platform create(Plugin plugin) {
        return create(plugin, PlatformType.detect());
    }

    static Platform create(Plugin plugin, PlatformType type) {
        try {
            Class<?> factory = Class.forName(type.factoryClass(), true, Platform.class.getClassLoader());
            return ((PlatformFactory) factory.getDeclaredConstructor().newInstance()).create(plugin, type);
        } catch (ClassNotFoundException | NoSuchMethodException | InstantiationException
                 | IllegalAccessException | LinkageError e) {
            throw new IllegalStateException("Cannot set up xHomes for " + type.displayName() + ": " + e, e);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Cannot set up xHomes for " + type.displayName() + ": "
                    + e.getCause(), e.getCause());
        }
    }
}
