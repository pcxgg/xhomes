package sh.pcx.xhomes.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigReaderTest {

    private static ConfigReader reader(Map<String, Object> values) {
        return new ConfigReader(new MapConfigSource(values));
    }

    @Test
    void missingValuesUseTheDefaultWithoutAProblem() {
        ConfigReader reader = reader(Map.of());
        assertEquals("x", reader.string("a", "x"));
        assertTrue(reader.bool("b", true));
        assertEquals(5, reader.integer("c", 5, 0, 10));
        assertEquals(Duration.ofMinutes(10), reader.duration("d", "10m"));
        assertEquals(List.of(), reader.problems());
    }

    @Test
    void badValuesFallBackAndAreReportedOnce() {
        ConfigReader reader = reader(Map.of("flag", "maybe", "count", 99, "wait", "soon", "name", List.of("a")));
        assertFalse(reader.bool("flag", false));
        assertEquals(5, reader.integer("count", 5, 0, 10));
        assertEquals(Duration.ofSeconds(30), reader.duration("wait", "30s"));
        assertEquals("x", reader.string("name", "x"));
        assertEquals(4, reader.problems().size(), reader.problems().toString());
        assertTrue(reader.problems().get(0).startsWith("flag: 'maybe'"));
    }

    @Test
    void booleansAcceptYesAndOff() {
        ConfigReader reader = reader(Map.of("a", "yes", "b", "off"));
        assertTrue(reader.bool("a", false));
        assertFalse(reader.bool("b", true));
    }

    @Test
    void nestedSectionsAreReadByDottedPath() {
        ConfigReader reader = reader(Map.of("storage", Map.of("mysql", Map.of("port", 3307))));
        assertEquals(3307, reader.integer("storage.mysql.port", 3306, 1, 65535));
        assertEquals(List.of("mysql"), reader.keys("storage"));
    }

    @Test
    void aChoiceIsLowerCasedAndCheckedAgainstTheAllowedValues() {
        ConfigReader reader = reader(Map.of("language", "EN", "other", "xx"));
        assertEquals("en", reader.choice("language", "en", List.of("en")));
        assertEquals("en", reader.choice("other", "en", List.of("en")));
        assertEquals(1, reader.problems().size());
    }

    @Test
    void aScalarIsReadAsAOneElementList() {
        assertEquals(List.of("world"), reader(Map.of("worlds", "world")).stringList("worlds", List.of()));
    }

    @Test
    void aStringMapSkipsNestedEntries() {
        ConfigReader reader = reader(Map.of("props", Map.of("a", "1", "b", Map.of())));
        assertEquals(Map.of("a", "1"), reader.stringMap("props"));
        assertEquals(1, reader.problems().size());
    }
}
