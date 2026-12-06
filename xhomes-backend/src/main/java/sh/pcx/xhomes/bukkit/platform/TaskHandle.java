package sh.pcx.xhomes.bukkit.platform;

/** A scheduled task that can be cancelled. */
public interface TaskHandle {

    /** A task that was never scheduled (the plugin is disabled, or the entity was gone). */
    TaskHandle NONE = new TaskHandle() {
        @Override
        public void cancel() {
        }

        @Override
        public boolean isCancelled() {
            return true;
        }
    };

    void cancel();

    boolean isCancelled();
}
