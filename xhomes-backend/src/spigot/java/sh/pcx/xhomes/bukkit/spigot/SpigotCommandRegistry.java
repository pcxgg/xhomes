package sh.pcx.xhomes.bukkit.spigot;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.SimpleCommandMap;
import sh.pcx.xhomes.bukkit.platform.CommandRegistry;

/**
 * The command map on Spigot. Spigot's API has no getter for the map and no way to remove a
 * command, so this reaches them through the server object, by name and without NMS: the public
 * {@code getCommandMap()} and {@code syncCommands()} of CraftBukkit's server class, and the
 * map's commands through its public {@code getKnownCommands()} or, failing that, the protected
 * {@code knownCommands} field Bukkit's {@link SimpleCommandMap} has always had. When any of it is
 * missing, {@link #create} reports why and returns {@link CommandRegistry#UNAVAILABLE}.
 *
 * <p>{@code syncCommands()} rebuilds the server's command tree from the map and sends every
 * player the new list; without it a command still runs, but the client does not complete it.
 * Threading as in {@link CommandRegistry}: main thread.
 */
final class SpigotCommandRegistry implements CommandRegistry {

    private final CommandMap map;
    private final Map<String, Command> known;
    private final Runnable sync;

    SpigotCommandRegistry(CommandMap map, Map<String, Command> known, Runnable sync) {
        this.map = map;
        this.known = known;
        this.sync = sync;
    }

    /**
     * The registry of {@code server} (CraftBukkit's server object), or
     * {@link CommandRegistry#UNAVAILABLE} after telling {@code warn} why not.
     */
    static CommandRegistry create(Object server, Consumer<String> warn) {
        try {
            Object found = server.getClass().getMethod("getCommandMap").invoke(server);
            if (!(found instanceof CommandMap map)) {
                throw new IllegalStateException("getCommandMap() returned " + found);
            }
            Map<String, Command> known = knownCommands(map);
            Runnable sync = syncCommands(server, warn);
            return new SpigotCommandRegistry(map, known, sync);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            warn.accept("This server's command map cannot be reached (" + reason(e) + "), so the short commands "
                    + "are not registered; the /<command> <subcommand> forms work as usual.");
            return CommandRegistry.UNAVAILABLE;
        }
    }

    /** The map's label-to-command table, which Bukkit's register() also writes. */
    @SuppressWarnings("unchecked")
    static Map<String, Command> knownCommands(CommandMap map) throws ReflectiveOperationException {
        try {
            Method getter = map.getClass().getMethod("getKnownCommands");
            return (Map<String, Command>) getter.invoke(map);
        } catch (NoSuchMethodException e) {
            if (!(map instanceof SimpleCommandMap)) {
                throw e;
            }
            Field field = SimpleCommandMap.class.getDeclaredField("knownCommands");
            field.setAccessible(true);
            return (Map<String, Command>) field.get(map);
        }
    }

    /** Calls the server's syncCommands(); a server without it gets no client update, which only costs completion. */
    private static Runnable syncCommands(Object server, Consumer<String> warn) {
        Method method;
        try {
            method = server.getClass().getMethod("syncCommands");
        } catch (NoSuchMethodException e) {
            warn.accept("This server cannot resend its command list, so players' clients complete a renamed short "
                    + "command only after they rejoin.");
            return () -> { };
        }
        return () -> {
            try {
                method.invoke(server);
            } catch (ReflectiveOperationException | RuntimeException e) {
                warn.accept("Could not send players the new command list (" + reason(e) + "); they see it after "
                        + "they rejoin.");
            }
        };
    }

    private static String reason(Throwable e) {
        Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        return cause.toString();
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public Optional<Command> find(String label) {
        return Optional.ofNullable(map.getCommand(label));
    }

    @Override
    public void register(String prefix, Command command) {
        map.register(prefix, command);
    }

    @Override
    public void unregister(Command command) {
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, Command> entry : known.entrySet()) {
            if (entry.getValue() == command) {
                labels.add(entry.getKey());
            }
        }
        for (String label : labels) {
            known.remove(label);
        }
        command.unregister(map);
    }

    @Override
    public void sync() {
        sync.run();
    }
}
