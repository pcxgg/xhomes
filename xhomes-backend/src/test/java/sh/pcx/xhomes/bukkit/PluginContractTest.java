package sh.pcx.xhomes.bukkit;

import java.util.List;
import java.util.Set;
import sh.pcx.xhomes.bukkit.testkit.PluginContract;

/** The test kit's {@link PluginContract}: the standard flows of xHomes. */
class PluginContractTest extends PluginContract {

    @Override
    protected List<String> playerCommands() {
        return List.of(
                "xh",
                "xh info",
                "xh set",
                "xh set base",
                "xh list",
                "xh home",
                "xh home base",
                "xh home nowhere",
                "xh delete base",
                "sethome mine",
                "homes",
                "home mine",
                "delhome mine",
                "xh changelog",
                "xh language download de",
                "xh report");
    }

    @Override
    protected List<String> consoleCommands() {
        return List.of("xh info", reloadCommand(), "xh changelog", "xh report", "xh report confirm");
    }

    /**
     * Reload reads config.yml and the messages file on the thread that ran the command: a few
     * kilobytes from the local disk, when an admin asks for it. The one file read allowed here;
     * reading them off the server thread would need the reply to wait for a second task.
     */
    @Override
    protected Set<String> allowedCalls() {
        return Set.of("bukkit.config.ConfigFiles.parse");
    }

    @Override
    protected String reloadCommand() {
        return "xh reload";
    }
}
