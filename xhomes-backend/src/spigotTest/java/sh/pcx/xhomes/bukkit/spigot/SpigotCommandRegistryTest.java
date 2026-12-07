package sh.pcx.xhomes.bukkit.spigot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.SimpleCommandMap;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.bukkit.platform.CommandRegistry;

/**
 * {@link SpigotCommandRegistry} against spigot-api 1.21.1, whose {@link SimpleCommandMap} has no
 * public way to remove a command. CraftBukkit's server is stood in for by an object with the
 * two public methods the registry looks up by name.
 */
class SpigotCommandRegistryTest {

    /** A Bukkit server that answers nothing, for SimpleCommandMap's constructor. */
    private static Server server() {
        return (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[] {Server.class},
                (proxy, method, args) -> {
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) {
                        return false;
                    }
                    return type.isPrimitive() && type != void.class ? 0 : null;
                });
    }

    /** What the registry sees of CraftBukkit's server class. */
    public static final class FakeCraftServer {
        final SimpleCommandMap map = new SimpleCommandMap(server());
        int syncs;

        public CommandMap getCommandMap() {
            return map;
        }

        public void syncCommands() {
            syncs++;
        }
    }

    /** A server class without the methods, as on a server the registry does not know. */
    public static final class UnknownServer {
    }

    private static final class Plain extends Command {
        Plain(String name, List<String> aliases) {
            super(name, "", "/" + name, aliases);
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            return true;
        }
    }

    private final List<String> warnings = new ArrayList<>();

    @Test
    void aCommandIsRegisteredFoundAndRemovedWithEveryLabel() {
        FakeCraftServer craft = new FakeCraftServer();
        CommandRegistry registry = SpigotCommandRegistry.create(craft, warnings::add);
        Command command = new Plain("where", List.of("lo"));

        registry.register("sample", command);
        assertTrue(registry.available());
        assertEquals(Optional.of(command), registry.find("where"));
        assertSame(command, craft.map.getCommand("lo"));
        assertSame(command, craft.map.getCommand("sample:where"));

        registry.unregister(command);
        assertEquals(Optional.empty(), registry.find("where"));
        assertEquals(Optional.empty(), registry.find("lo"));
        assertEquals(Optional.empty(), registry.find("sample:where"));
        assertEquals(Optional.empty(), registry.find("sample:lo"));
        assertFalse(command.isRegistered());
        assertEquals(List.of(), warnings);
    }

    @Test
    void anotherCommandIsLeftAloneWhenOneIsRemoved() {
        FakeCraftServer craft = new FakeCraftServer();
        CommandRegistry registry = SpigotCommandRegistry.create(craft, warnings::add);
        Command mine = new Plain("where", List.of());
        Command theirs = new Plain("other", List.of());
        registry.register("sample", mine);
        registry.register("other", theirs);

        registry.unregister(mine);

        assertEquals(Optional.of(theirs), registry.find("other"));
    }

    @Test
    void syncAsksTheServerToResendTheCommandList() {
        FakeCraftServer craft = new FakeCraftServer();
        CommandRegistry registry = SpigotCommandRegistry.create(craft, warnings::add);

        registry.sync();

        assertEquals(1, craft.syncs);
    }

    @Test
    void aServerWithoutACommandMapGivesNoRegistryAndSaysWhy() {
        CommandRegistry registry = SpigotCommandRegistry.create(new UnknownServer(), warnings::add);

        assertSame(CommandRegistry.UNAVAILABLE, registry);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).startsWith("This server's command map cannot be reached"), warnings.toString());
    }
}
