package sh.pcx.xhomes.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SettingsTest {

    private static Settings read(Map<String, Object> values, List<String> problems) {
        ConfigReader reader = new ConfigReader(new MapConfigSource(values));
        Settings settings = Settings.read(reader);
        problems.addAll(reader.problems());
        return settings;
    }

    @Test
    void anEmptyFileGivesTheDefaults() {
        List<String> problems = new java.util.ArrayList<>();
        Settings settings = read(Map.of(), problems);
        assertEquals("en", settings.language());
        assertFalse(settings.debug());
        assertEquals(StorageType.SQLITE, settings.storage().type());
        assertEquals(StorageSettings.DEFAULT_TABLE_PREFIX, settings.storage().tablePrefix());
        assertEquals(HomesSettings.DEFAULTS, settings.homes());
        assertEquals(List.of(), problems);
    }

    @Test
    void theUpdateCheckerAndMetricsAreOnAndWebhooksOffByDefault() {
        Settings settings = read(Map.of(), new java.util.ArrayList<>());
        assertTrue(settings.updateChecker());
        assertTrue(settings.metrics());
        assertFalse(settings.webhooks().enabled());
        assertFalse(settings.webhooks().sends(WebhookSettings.Event.HOME_SET));
    }

    @Test
    void theIntegrationsCanBeSwitchedOff() {
        Settings settings = read(Map.of("update-checker", Map.of("enabled", false),
                "metrics", Map.of("enabled", false)), new java.util.ArrayList<>());
        assertFalse(settings.updateChecker());
        assertFalse(settings.metrics());
    }

    @Test
    void ranksAreReadWithTheirLimitsAndTheirNamesInLowerCase() {
        List<String> problems = new java.util.ArrayList<>();
        Settings settings = read(Map.of("homes", Map.of("default-name", "Base", "default-limit", 2,
                "limits", Map.of("VIP", 5, "mvp", "10"))), problems);
        assertEquals("base", settings.homes().defaultName());
        assertEquals(2, settings.homes().limits().defaultLimit());
        assertEquals(Map.of("vip", 5, "mvp", 10), settings.homes().limits().ranks());
        assertEquals(List.of(), problems);
    }

    @Test
    void aBadLimitRankOrDefaultNameIsReportedAndLeftOut() {
        List<String> problems = new java.util.ArrayList<>();
        Settings settings = read(Map.of("homes", Map.of("default-name", "my home", "default-limit", -4,
                "limits", Map.of("vip", "many", "bad rank", 5, "mvp", 2000, "elite", 7))), problems);
        assertEquals("home", settings.homes().defaultName());
        assertEquals(3, settings.homes().limits().defaultLimit());
        assertEquals(Map.of("elite", 7), settings.homes().limits().ranks());
        assertEquals(5, problems.size(), problems.toString());
    }

    @Test
    void theMigrationStepsLeadFromTheFirstLayoutToTheCurrentOne() {
        ConfigMigrations.verifyChain(Settings.MIGRATIONS, Settings.CONFIG_VERSION);
    }

    @Test
    void mariadbIsReadAsMysql() {
        Settings settings = read(Map.of("storage", Map.of("type", "MariaDB")), new java.util.ArrayList<>());
        assertEquals(StorageType.MYSQL, settings.storage().type());
    }

    @Test
    void anUnknownStorageTypeOrBadPrefixFallsBack() {
        List<String> problems = new java.util.ArrayList<>();
        Settings settings = read(Map.of("storage", Map.of("type", "mongo", "table-prefix", "drop table;")), problems);
        assertEquals(StorageType.SQLITE, settings.storage().type());
        assertEquals(StorageSettings.DEFAULT_TABLE_PREFIX, settings.storage().tablePrefix());
        assertEquals(2, problems.size(), problems.toString());
    }

    @Test
    void aStorageTypeThePlatformDoesNotSupportIsRefused() {
        ConfigReader reader = new ConfigReader(new MapConfigSource(Map.of("storage", Map.of("type", "sqlite"))));
        StorageSettings storage = StorageSettings.read(reader, StorageType.MYSQL, Set.of(StorageType.MYSQL), 30);
        assertEquals(StorageType.MYSQL, storage.type());
        assertTrue(reader.problems().get(0).contains("not supported here"));
    }

    @Test
    void theDescriptionNeverContainsThePassword() {
        ConfigReader reader = new ConfigReader(new MapConfigSource(Map.of("storage", Map.of("type", "mysql",
                "mysql", Map.of("password", "hunter2")))));
        StorageSettings storage = StorageSettings.read(reader, StorageType.SQLITE,
                Set.of(StorageType.SQLITE, StorageType.MYSQL), 30);
        assertFalse(storage.describe().contains("hunter2"));
    }
}
