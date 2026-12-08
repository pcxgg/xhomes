package test.xhomese2e;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * E2E-only helper, never shipped. The test servers have no permissions plugin and the specs
 * cannot edit files on the server, so they do both through this console command:
 *
 * <pre>
 *   /xhomese2e perm &lt;player&gt; &lt;permission&gt; &lt;true|false&gt;
 *   /xhomese2e config &lt;path&gt; &lt;value&gt;   sets a value in plugins/xHomes/config.yml (true, false,
 *                                    a number or text); run /xh reload afterwards
 *   /xhomese2e property &lt;name&gt;         a system property of the server's JVM (the PCX service
 *                                    address the server was started with)
 * </pre>
 *
 * Every answer starts with {@code e2e-} so the specs can tell it from other output.
 */
public final class E2EHelperPlugin extends JavaPlugin {

    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 4 && args[0].equals("perm")) {
            Player player = Bukkit.getPlayerExact(args[1]);
            if (player == null) {
                sender.sendMessage("e2e-error no player " + args[1]);
                return true;
            }
            PermissionAttachment attachment = attachments.computeIfAbsent(player.getUniqueId(),
                    id -> player.addAttachment(this));
            attachment.setPermission(args[2], Boolean.parseBoolean(args[3]));
            player.recalculatePermissions();
            sender.sendMessage("e2e-perm " + player.getName() + " " + args[2] + "=" + player.hasPermission(args[2]));
            return true;
        }
        if (args.length == 3 && args[0].equals("config")) {
            File file = new File(getDataFolder().getParentFile(), "xHomes/config.yml");
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            String raw = args[2];
            Object value = raw.equals("true") || raw.equals("false") ? (Object) Boolean.parseBoolean(raw)
                    : raw.matches("-?\\d+") ? (Object) Long.parseLong(raw) : raw;
            yaml.set(args[1], value);
            try {
                yaml.save(file);
            } catch (IOException e) {
                sender.sendMessage("e2e-error " + e.getMessage());
                return true;
            }
            sender.sendMessage("e2e-config " + args[1] + "=" + value);
            return true;
        }
        if (args.length == 2 && args[0].equals("property")) {
            sender.sendMessage("e2e-property " + args[1] + "=" + System.getProperty(args[1], ""));
            return true;
        }
        sender.sendMessage("e2e-error usage: /xhomese2e perm <player> <permission> <true|false>"
                + " | config <path> <value> | property <name>");
        return true;
    }
}
