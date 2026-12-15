package sh.pcx.xhomes.common.config;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Everything config.yml says, validated once. Exists so the rest of the plugin reads typed,
 * already-checked values and never touches YAML. Immutable; a reload swaps the whole record,
 * so any thread may read the one it holds.
 *
 * @param language      a language code: one of {@link #LANGUAGES}, or one whose messages file was
 *                      downloaded into the data folder (the loader checks that and falls back to
 *                      English)
 * @param debug         log extra detail
 * @param service       what the plugin asks the PCX service for
 * @param metrics       send anonymous usage statistics to bStats
 * @param webhooks      Discord messages for the plugin's events
 * @param storage       the database
 * @param shortCommands player commands that each run one subcommand directly
 * @param homes         home limits and the default home name
 */
public record Settings(String language, boolean debug, ServiceSettings service, boolean metrics,
                       WebhookSettings webhooks, StorageSettings storage, ShortCommandSettings shortCommands,
                       HomesSettings homes) {

    /**
     * The current {@code config-version}. Bump it together with the bundled config.yml when a
     * setting is renamed or moved, and add the step to {@link #MIGRATIONS}.
     */
    public static final int CONFIG_VERSION = 3;

    /**
     * The numbered config.yml migrations, one per version below {@link #CONFIG_VERSION}:
     * {@code ConfigMigration.of(1, (tree, notes) -> tree.move("old-key", "section.new-key"))}.
     */
    public static final List<ConfigMigration> MIGRATIONS = List.of(
            ConfigMigration.of(1, Settings::serviceReplacesUpdateChecker),
            ConfigMigration.warning(2, Settings::sslVerifyKeepsOldConnections));

    /**
     * Version 2: the PCX service replaces the update checker. {@code update-checker.enabled: false}
     * meant "contact nothing", so it becomes {@code service.enabled: false}; on (or absent), the
     * service's defaults apply.
     */
    static void serviceReplacesUpdateChecker(ConfigTree tree, List<String> notes) {
        Object old = tree.remove("update-checker");
        Object enabled = old instanceof Map<?, ?> section ? section.get("enabled") : null;
        if (enabled != null && String.valueOf(enabled).trim().equalsIgnoreCase("false")) {
            tree.set("service.enabled", false);
            notes.add("update-checker.enabled: false is now service.enabled: false (xHomes still contacts nothing)");
        } else if (old != null) {
            notes.add("update-checker is replaced by the service section (update notices, announcements and "
                    + "known problems from api.pcx.sh)");
        }
    }

    /**
     * Version 3: {@code storage.mysql.ssl-verify}, on by default, checks the database server's
     * certificate. A file from before it that had {@code ssl: true} encrypted without that check;
     * it gets {@code ssl-verify: false} written so it keeps connecting (a self-signed certificate
     * would otherwise be refused), with one warning that explains the risk and the switch. A file
     * with ssl off, or that already says ssl-verify (true or false), gets the new default from
     * the template or keeps its choice.
     */
    static void sslVerifyKeepsOldConnections(ConfigTree tree, List<String> notes, List<String> warnings) {
        // Read exactly as the plugin reads it, so a quoted "true" or an "On" counts as on.
        if (!Boolean.TRUE.equals(ConfigReader.parseBool(tree.get("storage.mysql.ssl")))) {
            return;
        }
        // A choice the owner wrote stays; anything the reader would not take as one would read as
        // the new default (on), which is exactly what must not happen to this install.
        if (ConfigReader.parseBool(tree.get("storage.mysql.ssl-verify")) != null) {
            return;
        }
        tree.set("storage.mysql.ssl-verify", false);
        warnings.add(SSL_VERIFY_WARNING);
    }

    /** The one-time warning of {@link #sslVerifyKeepsOldConnections}. */
    static final String SSL_VERIFY_WARNING = "storage.mysql.ssl-verify was set to false because ssl is on: the "
            + "database connection stays encrypted as before, but the database server's certificate is NOT "
            + "checked, so anyone who can intercept the traffic between this server and the database could pose "
            + "as the database and read or change homes. To check it, set storage.mysql.ssl-verify to true and "
            + "restart; the certificate must then be trusted by Java (a certificate from a public authority is), "
            + "or name your own trust store under storage.mysql.properties (see the comments in config.yml).";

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
                language(reader),
                reader.bool("debug", false),
                ServiceSettings.read(reader),
                reader.bool("metrics.enabled", true),
                WebhookSettings.read(reader),
                StorageSettings.read(reader, StorageType.SQLITE, Set.of(StorageType.SQLITE, StorageType.MYSQL), 30),
                ShortCommandSettings.read(reader),
                HomesSettings.read(reader));
    }

    /** The same settings in another language; the loader's fallback to English. */
    public Settings withLanguage(String other) {
        return new Settings(other, debug, service, metrics, webhooks, storage, shortCommands, homes);
    }

    /** A well-formed language code, lower case; whether its file exists is the loader's business. */
    private static String language(ConfigReader reader) {
        String value = reader.string("language", "en").trim().toLowerCase(Locale.ROOT);
        if (!LANGUAGE_CODE.matcher(value).matches()) {
            reader.problem("language: '" + value + "' is not a language code (such as en or pt_br), using en");
            return "en";
        }
        return value;
    }
}
