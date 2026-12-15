package sh.pcx.xhomes.bukkit.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import sh.pcx.xhomes.common.config.ConfigMigration;
import sh.pcx.xhomes.common.config.ConfigMigrations;
import sh.pcx.xhomes.common.config.ConfigReader;
import sh.pcx.xhomes.common.config.MapConfigSource;
import sh.pcx.xhomes.common.config.Settings;

/**
 * Reads {@code config.yml} and the messages file from the data folder: writes the bundled files
 * on first start, migrates an older config.yml step by step (with a backup) and validates the
 * result once. Bad values never stop the plugin; they are replaced by defaults and reported.
 *
 * <p>A config.yml that cannot be parsed at all must not quietly turn into the defaults: those
 * could point the plugin at a different database or switch protections off. Every config that
 * loads is copied to {@value #LAST_GOOD}; at startup ({@link #loadForStartup}) a broken
 * config.yml is replaced by that copy, or, without one, by the defaults with the database left
 * closed ({@link Loaded#storageKnown()} false) until the file is fixed. A broken messages file
 * only costs its customisations: the bundled messages are used.
 *
 * <p>Called on the main thread (startup and {@code /<command> reload}).
 */
public final class ConfigFiles {

    public static final String CONFIG = "config.yml";
    public static final String MESSAGES = "messages.yml";
    /** Copy of the last config.yml that loaded, used at startup when config.yml is broken. */
    public static final String LAST_GOOD = "config.last-good.yml";

    /** Reads a bundled resource as text. */
    @FunctionalInterface
    public interface Resources {
        String read(String name) throws IOException;
    }

    /**
     * @param problems     values that were rejected and replaced by defaults, and the warnings of
     *                     a migration that kept a risky value (logged once, by the start that
     *                     migrated)
     * @param notices      one-off information for the admin (migration steps)
     * @param fallback     why config.yml itself was not used, null when it was
     * @param storageKnown false when the storage settings are only defaults standing in for an
     *                     unreadable config.yml: no database may be opened with them
     */
    public record Loaded(Settings settings, Messages messages, List<String> problems, List<String> notices,
                         String fallback, boolean storageKnown) {
    }

    private ConfigFiles() {
    }

    /** {@link #load(Path, Resources, List, int)} with the plugin's own migrations. */
    public static Loaded load(Path dataFolder, Resources resources) throws IOException {
        return load(dataFolder, resources, Settings.MIGRATIONS, Settings.CONFIG_VERSION);
    }

    /**
     * @throws IOException when a file cannot be read or written, or is not valid YAML; the
     *                     message says which file and why
     */
    public static Loaded load(Path dataFolder, Resources resources, List<ConfigMigration> migrations,
                              int currentVersion) throws IOException {
        Files.createDirectories(dataFolder);
        List<String> notices = new ArrayList<>();
        String configTemplate = resources.read(CONFIG);

        Path config = dataFolder.resolve(CONFIG);
        if (!Files.exists(config)) {
            Files.writeString(config, configTemplate, StandardCharsets.UTF_8);
        }

        YamlConfiguration yaml = parse(config);
        BukkitConfigSource source = new BukkitConfigSource(yaml);
        ConfigMigrations.Result migrated = ConfigMigrations.migrate(config, source.asMap(), configTemplate,
                migrations, currentVersion);
        if (migrated.changed()) {
            notices.add("Updated config.yml from version " + migrated.fromVersion() + " to " + migrated.toVersion()
                    + "; the old file was saved as " + migrated.backup().getFileName());
            notices.addAll(migrated.notes());
            for (String path : migrated.unplaced()) {
                notices.add("The old setting " + path + " no longer exists and was dropped (it is still in "
                        + migrated.backup().getFileName() + ")");
            }
            yaml = parse(config);
            source = new BukkitConfigSource(yaml);
        }

        ConfigReader reader = new ConfigReader(source);
        int version = ConfigMigrations.versionOf(source.asMap());
        if (version > currentVersion) {
            reader.problem(ConfigMigrations.VERSION_KEY + " " + version + " was written by a newer version of "
                    + "xHomes; settings this version does not know are ignored");
        }
        Settings settings = Settings.read(reader);
        saveLastGood(config, dataFolder.resolve(LAST_GOOD), notices);

        List<String> problems = new ArrayList<>(migrated.warnings());
        problems.addAll(reader.problems());
        settings = settings.withLanguage(availableLanguage(dataFolder, settings.language(), problems));
        Messages messages = loadMessages(dataFolder, resources, settings.language(), problems);
        return new Loaded(settings, messages, List.copyOf(problems), List.copyOf(notices), null, true);
    }

    /**
     * {@link #load}, except that a config.yml that cannot be read is replaced (see the class
     * comment) instead of failing. {@link Loaded#fallback()} says when that happened.
     *
     * @throws IOException only when the plugin jar's own files cannot be read
     */
    public static Loaded loadForStartup(Path dataFolder, Resources resources) throws IOException {
        try {
            return load(dataFolder, resources);
        } catch (IOException e) {
            String error = e.getMessage();
            List<String> problems = new ArrayList<>();
            Settings settings;
            String fallback;
            boolean storageKnown;
            Path lastGood = dataFolder.resolve(LAST_GOOD);
            YamlConfiguration previous = null;
            if (Files.isRegularFile(lastGood)) {
                try {
                    previous = parse(lastGood);
                } catch (IOException unreadable) {
                    problems.add(LAST_GOOD + " cannot be read either: " + unreadable.getMessage());
                }
            }
            if (previous != null) {
                // The copy may be from the version before an upgrade (config.yml broke, or could
                // not be rewritten, on the first start after it): read it as the migration would
                // have left it, so it means what it meant to that version. Without this an old
                // ssl: true would gain the new ssl-verify default and refuse its database.
                List<String> warnings = new ArrayList<>();
                Map<String, Object> upgraded = ConfigMigrations.upgraded(new BukkitConfigSource(previous).asMap(),
                        Settings.MIGRATIONS, Settings.CONFIG_VERSION, warnings);
                settings = Settings.read(new ConfigReader(new MapConfigSource(upgraded)));
                problems.addAll(warnings);
                storageKnown = true;
                fallback = "config.yml cannot be used (" + error + "). xHomes runs with the last "
                        + "configuration that loaded (" + LAST_GOOD + ") until config.yml is fixed; then run "
                        + "/xh reload.";
            } else {
                settings = Settings.read(new ConfigReader(new BukkitConfigSource(parseBundled(CONFIG,
                        resources.read(CONFIG)))));
                storageKnown = false;
                fallback = "config.yml cannot be used (" + error + ") and there is no earlier configuration to "
                        + "fall back on. xHomes runs on the defaults WITHOUT A DATABASE: nothing is "
                        + "saved until config.yml is fixed and the server restarted.";
            }
            settings = settings.withLanguage(availableLanguage(dataFolder, settings.language(), problems));
            Messages messages = loadMessages(dataFolder, resources, settings.language(), problems);
            return new Loaded(settings, messages, List.copyOf(problems), List.of(), fallback, storageKnown);
        }
    }

    private static void saveLastGood(Path config, Path lastGood, List<String> notices) {
        try {
            Files.copy(config, lastGood, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            notices.add("Could not save " + LAST_GOOD + " (the fallback for a broken config.yml): " + e.getMessage());
        }
    }

    /**
     * {@code language} when the plugin has its messages: bundled, or a file in the data folder
     * (downloaded with {@code /xh language download}). Otherwise English, with a problem.
     */
    static String availableLanguage(Path dataFolder, String language, List<String> problems) {
        if (Settings.LANGUAGES.contains(language) || Files.isRegularFile(dataFolder.resolve(messagesFile(language)))) {
            return language;
        }
        problems.add("language: '" + language + "' is not bundled and " + messagesFile(language)
                + " does not exist (get it with /xh language download " + language + "), using en");
        return "en";
    }

    /**
     * The messages for {@code language}. A messages file that is not valid YAML is reported in
     * {@code problems} and the bundled messages are used instead. A language that is not bundled
     * has only its file in the data folder, over English.
     */
    private static Messages loadMessages(Path dataFolder, Resources resources, String language,
                                         List<String> problems) throws IOException {
        // English is messages.yml; another language has its own file, messages_<language>.yml,
        // so switching languages never mixes an edited English file into a translation.
        String englishTemplate = resources.read(MESSAGES);
        List<YamlConfiguration> bundled = new ArrayList<>();
        bundled.add(parseBundled(MESSAGES, englishTemplate));
        String languageFile = messagesFile(language);
        String languageTemplate = englishTemplate;
        if (!language.equals("en") && Settings.LANGUAGES.contains(language)) {
            languageTemplate = resources.read(languageFile);
            bundled.add(parseBundled(languageFile, languageTemplate));
        }
        Path messagesPath = dataFolder.resolve(languageFile);
        if (!Files.exists(messagesPath)) {
            Files.writeString(messagesPath, languageTemplate, StandardCharsets.UTF_8);
        }
        YamlConfiguration custom;
        try {
            custom = parse(messagesPath);
        } catch (IOException e) {
            problems.add(e.getMessage() + "; using the bundled messages until it is fixed");
            custom = new YamlConfiguration();
        }
        return Messages.load(custom, bundled.toArray(new YamlConfiguration[0]));
    }

    /** {@code messages.yml} for English, {@code messages_<language>.yml} otherwise. */
    public static String messagesFile(String language) {
        return language.equals("en") ? MESSAGES : "messages_" + language + ".yml";
    }

    private static YamlConfiguration parseBundled(String name, String text) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            throw new IOException("The bundled " + name + " is broken: " + e.getMessage(), e);
        }
        return yaml;
    }

    private static YamlConfiguration parse(Path file) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (InvalidConfigurationException e) {
            throw new IOException(file.getFileName() + " is not valid YAML: " + firstLine(e.getMessage()), e);
        }
        return yaml;
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "unknown error";
        }
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
