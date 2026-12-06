package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.config.Settings;

/**
 * The language setting and the bundled translations. Adding a language is: copy messages.yml
 * to messages_<code>.yml, translate the values, add the code to Settings.LANGUAGES. These tests
 * then check that the translation has every key and keeps every tag.
 */
class LanguageTest {

    private static final Pattern TAG = Pattern.compile("<([a-z_-]+)>");
    private static final Path RESOURCES = Path.of("src/main/resources");

    @TempDir
    Path folder;

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static Set<String> tags(String template) {
        Set<String> out = new TreeSet<>();
        Matcher matcher = TAG.matcher(template);
        while (matcher.find()) {
            out.add(matcher.group(1));
        }
        return out;
    }

    @Test
    void everyTranslationHasEveryEnglishKeyAndKeepsItsTags() throws Exception {
        YamlConfiguration english = yaml(ConfigFilesTest.bundled("messages.yml"));
        for (String language : Settings.LANGUAGES) {
            if (language.equals("en")) {
                continue;
            }
            YamlConfiguration translation = yaml(ConfigFilesTest.bundled(ConfigFiles.messagesFile(language)));
            assertEquals(english.getKeys(false), translation.getKeys(false), language + ": the keys");
            for (String key : english.getKeys(false)) {
                assertEquals(tags(english.getString(key)), tags(translation.getString(key)), language + ": " + key);
            }
        }
    }

    @Test
    void everyBundledMessagesFileIsAListedLanguage() throws IOException {
        List<String> files = new ArrayList<>();
        try (Stream<Path> listing = Files.list(RESOURCES)) {
            listing.map(path -> path.getFileName().toString())
                    .filter(name -> name.startsWith("messages_") && name.endsWith(".yml"))
                    .forEach(files::add);
        }
        for (String file : files) {
            String language = file.substring("messages_".length(), file.length() - ".yml".length());
            assertTrue(Settings.LANGUAGES.contains(language), file + " is not in Settings.LANGUAGES");
        }
        for (String language : Settings.LANGUAGES) {
            assertTrue(Files.isRegularFile(RESOURCES.resolve(ConfigFiles.messagesFile(language))),
                    language + " is listed but has no messages file");
        }
    }

    @Test
    void everyMessageIsASingleTextSoKeysStayFlat() throws Exception {
        YamlConfiguration english = yaml(ConfigFilesTest.bundled("messages.yml"));
        for (String key : english.getKeys(false)) {
            assertTrue(english.isString(key), key + " is not a single text");
        }
    }

    @Test
    void englishFillsKeysATranslationLacks() throws Exception {
        Messages messages = Messages.load(yaml(""), yaml("a: \"english a\"\nb: \"english b\""),
                yaml("a: \"deutsch a\""));
        assertEquals("deutsch a", messages.get("a"));
        assertEquals("english b", messages.get("b"));
    }

    @Test
    void anUnknownLanguageFallsBackToEnglish() throws IOException {
        Files.writeString(folder.resolve("config.yml"), ConfigFilesTest.bundled("config.yml")
                .replace("language: \"en\"", "language: \"tlh\""), StandardCharsets.UTF_8);

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertEquals("en", loaded.settings().language());
        assertTrue(loaded.problems().stream().anyMatch(p -> p.startsWith("language: 'tlh'")),
                loaded.problems().toString());
        assertEquals("<red>You don't have permission to do that.", loaded.messages().get("no-permission"));
    }
}
