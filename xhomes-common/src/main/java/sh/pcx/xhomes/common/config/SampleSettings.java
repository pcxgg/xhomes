package sh.pcx.xhomes.common.config;

// TEMPLATE-SAMPLE: the settings of the sample "seen" feature. Replace with your own feature's
// settings record, read from its own config.yml section.

/**
 * The {@code seen:} section of the sample feature: whether joins are recorded and whether a
 * returning player is greeted. Immutable; any thread.
 *
 * @param enabled     record joins and answer {@code /<command> seen}
 * @param welcomeBack greet a returning player with their join count
 */
public record SampleSettings(boolean enabled, boolean welcomeBack) {

    /** The defaults, for code that runs before the config was read. */
    public static final SampleSettings DEFAULTS = new SampleSettings(true, true);

    static SampleSettings read(ConfigReader reader) {
        return new SampleSettings(
                reader.bool("seen.enabled", DEFAULTS.enabled()),
                reader.bool("seen.welcome-back", DEFAULTS.welcomeBack()));
    }
}
