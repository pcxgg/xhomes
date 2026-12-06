package sh.pcx.xhomes.common.config;

import java.util.List;

/**
 * One step of the config.yml layout history: rewrites a file of {@code config-version}
 * {@link #fromVersion()} into the layout of the next version. Steps are applied in order by
 * {@link ConfigMigrations}, so a step only ever knows its own two versions.
 *
 * <p>Adding a step: bump {@code Settings.CONFIG_VERSION} and the {@code config-version} in the
 * bundled config.yml, then add the step to {@code Settings.MIGRATIONS}. Rename and move keys
 * here; new keys need no step (the bundled template supplies them with their defaults).
 *
 * <p>Called on the thread that loads the config (the main thread at startup or reload).
 */
public interface ConfigMigration {

    /** The version this step reads; it writes {@code fromVersion() + 1}. */
    int fromVersion();

    /**
     * Rewrites {@code tree} in place.
     *
     * @param notes receives one line per change the admin should know about
     */
    void apply(ConfigTree tree, List<String> notes);

    /** A step from a lambda; for short steps and tests. */
    static ConfigMigration of(int fromVersion, Body body) {
        return new ConfigMigration() {
            @Override
            public int fromVersion() {
                return fromVersion;
            }

            @Override
            public void apply(ConfigTree tree, List<String> notes) {
                body.apply(tree, notes);
            }
        };
    }

    /** The body of a step made with {@link #of}. */
    @FunctionalInterface
    interface Body {
        void apply(ConfigTree tree, List<String> notes);
    }
}
