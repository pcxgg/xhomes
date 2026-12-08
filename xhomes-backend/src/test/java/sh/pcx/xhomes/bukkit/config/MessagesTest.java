package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class MessagesTest {

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    @Test
    void missingKeysFallBackToTheBundledFile() throws Exception {
        Messages messages = Messages.load(yaml("a: \"custom <time>\"\n"), yaml("a: \"default a\"\nb: \"default b\"\n"));

        assertEquals("custom <time>", messages.get("a"));
        assertEquals("default b", messages.get("b"));
        assertTrue(messages.get("c").contains("missing message 'c'"));
    }

    @Test
    void placeholdersComeInPairs() {
        assertEquals("1", Messages.placeholders("a", "1", "b", null).get("a"));
        assertEquals("", Messages.placeholders("a", "1", "b", null).get("b"));
        assertThrows(IllegalArgumentException.class, () -> Messages.placeholders("a"));
    }
}
