package sh.pcx.xhomes.common.config;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Everything config.yml says, validated once. Exists so the rest of the plugin reads typed,
 * already-checked values and never touches YAML. Immutable; a reload swaps the whole record,
 * so any thread may read the one it holds.
 *
 * @param language      one of {@link #LANGUAGES}: which bundled messages file is used
 * @param debug         log extra detail
 * @param updateChecker look for a newer release on startup and tell admins
 * @param metrics       send anonymous usage statistics to bStats
 * @param webhooks      Discord messages for the plugin's events
 * @param storage       the database
 * @param shortCommands player commands that each run one subcommand directly
 * @param homes         home limits and the default home name
 */
public record Settings(String language, boolean debug, boolean updateChecker, boolean metrics,
                       WebhookSettings webhooks, StorageSettings storage, ShortCommandSettings shortCommands,
                       HomesSettings homes) {

    /**
     * The current {@code config-version}. Bump it together with the bundled config.yml when a
     * setting is renamed or moved, and add the step to {@link #MIGRATIONS}.
     */
    public static final int CONFIG_VERSION = 1;

    /**
     * The numbered config.yml migrations, one per version below {@link #CONFIG_VERSION}:
     * {@code ConfigMigration.of(1, (tree, notes) -> tree.move("old-key", "section.new-key"))}.
     */
    public static final List<ConfigMigration> MIGRATIONS = List.of();

    /**
     * Languages with a bundled messages file; English is the fallback for all of them. Adding
     * one: copy messages.yml to messages_<code>.yml, translate the values (keep every key and
     * every {@code <tag>}), and add the code here. LanguageTest enforces the parity.
     */
    public static final List<String> LANGUAGES = List.of("en");

    /**
     * What a language code looks like, here and on the PCX service: {@code de}, {@code pt_br}.
     * Codes are lower case; nothing else may reach a file name.
     */
    public static final Pattern LANGUAGE_CODE = Pattern.compile("[a-z]{2,3}([_-][a-z0-9]{2,8})?");

    /** Reads every section; bad values are reported to {@code reader} and replaced by defaults. */
    public static Settings read(ConfigReader reader) {
        return new Settings(
                reader.choice("language", "en", LANGUAGES),
                reader.bool("debug", false),
                reader.bool("update-checker.enabled", true),
                reader.bool("metrics.enabled", true),
                WebhookSettings.read(reader),
                StorageSettings.read(reader, StorageType.SQLITE, Set.of(StorageType.SQLITE, StorageType.MYSQL), 30),
                ShortCommandSettings.read(reader),
                HomesSettings.read(reader));
    }
}
