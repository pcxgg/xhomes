package sh.pcx.xhomes.bukkit;

import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import sh.pcx.xhomes.common.service.PluginLog;

/**
 * {@link PluginLog} on the plugin's java.util.logging logger, so the common code logs into the
 * server console. Debug lines only appear while {@code debug: true}. Any thread.
 */
final class BukkitLog implements PluginLog {

    private final Logger logger;
    private final BooleanSupplier debug;

    BukkitLog(Logger logger, BooleanSupplier debug) {
        this.logger = logger;
        this.debug = debug;
    }

    @Override
    public void info(String message) {
        logger.info(message);
    }

    @Override
    public void warn(String message) {
        logger.warning(message);
    }

    @Override
    public void error(String message, Throwable error) {
        logger.log(Level.SEVERE, message, error);
    }

    @Override
    public void debug(String message) {
        if (debug.getAsBoolean()) {
            logger.info("[debug] " + message);
        }
    }
}
