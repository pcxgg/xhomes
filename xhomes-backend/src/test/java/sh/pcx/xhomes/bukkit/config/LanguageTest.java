package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.config.Settings;

/**
 * The language setting and the bundled translations. Adding a language is: copy messages.yml
 * to messages_<code>.yml, translate the values, add the code to Settings.LANGUAGES. These tests
 * then check that the language is listed; the test kit's MessagesContract checks that the
 * translation has every key and keeps every tag.
 */
class LanguageTest {

    private static final Path RESOURCES = Path.of("src/main/resources");

    @TempDir
    Path folder;

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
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

    @Test
    void aDownloadedLanguageIsUsedOverEnglish() throws IOException {
        Files.writeString(folder.resolve("config.yml"), ConfigFilesTest.bundled("config.yml")
                .replace("language: \"en\"", "language: \"pt_br\""), StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("messages_pt_br.yml"), "no-permission: \"<red>Sem permissão.\"\n",
                StandardCharsets.UTF_8);

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertEquals("pt_br", loaded.settings().language());
        assertEquals(List.of(), loaded.problems());
        assertEquals("<red>Sem permissão.", loaded.messages().get("no-permission"));
        assertEquals("<green>xHomes reloaded.", loaded.messages().get("reload-done"),
                "English fills what the file lacks");
    }
}
