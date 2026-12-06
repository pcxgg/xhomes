package sh.pcx.xhomes.common.service;

/**
 * Logging facade, so the common code logs the same way on Bukkit (java.util.logging) and on a
 * proxy (SLF4J). Messages say what happened, what it means and what to do about it.
 * Implementations are safe to call from any thread.
 */
public interface PluginLog {

    /** A log that drops everything; for tests and code that runs before logging is set up. */
    PluginLog NONE = new PluginLog() {
        @Override
        public void info(String message) {
        }

        @Override
        public void warn(String message) {
        }

        @Override
        public void error(String message, Throwable error) {
        }

        @Override
        public void debug(String message) {
        }
    };

    void info(String message);

    void warn(String message);

    void error(String message, Throwable error);

    /** Only shown when {@code debug: true}. */
    void debug(String message);
}
