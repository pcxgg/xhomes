package sh.pcx.xhomes.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void theServiceAndMetricsAreOnAndWebhooksOffByDefault() {
        Settings settings = read(Map.of(), new java.util.ArrayList<>());
        assertEquals(ServiceSettings.DEFAULTS, settings.service());
        assertTrue(settings.service().checks());
        assertTrue(settings.metrics());
        assertFalse(settings.webhooks().enabled());
        assertFalse(settings.webhooks().sends(WebhookSettings.Event.HOME_SET));
    }

    @Test
    void theIntegrationsCanBeSwitchedOff() {
        Settings settings = read(Map.of("service", Map.of("enabled", false),
                "metrics", Map.of("enabled", false)), new java.util.ArrayList<>());
        assertFalse(settings.service().checks());
        assertFalse(settings.service().reports());
        assertFalse(settings.metrics());
    }

    @Test
    void eachPartOfTheServiceHasItsOwnSwitchUnderTheMasterSwitch() {
        ServiceSettings service = read(Map.of("service", Map.of("updates", false, "reports", "off")),
                new java.util.ArrayList<>()).service();
        assertFalse(service.updates());
        assertFalse(service.reports());
        assertTrue(service.announcements());
        assertTrue(service.languages());
        assertTrue(service.checks(), "announcements and compatibility still need the check");

        ServiceSettings onlyUpdates = read(Map.of("service", Map.of("announcements", false, "compatibility", false)),
                new java.util.ArrayList<>()).service();
        assertTrue(onlyUpdates.checks());
        ServiceSettings none = read(Map.of("service", Map.of("updates", false, "announcements", false,
                "compatibility", false)), new java.util.ArrayList<>()).service();
        assertFalse(none.checks(), "nothing to fetch, so no request at start-up");
        assertTrue(none.changelog(), "the changelog command still asks when an admin runs it");
    }

    @Test
    void theUpdateCheckerSwitchMovesToTheServiceSection() {
        ConfigTree off = new ConfigTree(Map.of("update-checker", Map.of("enabled", false)));
        List<String> notes = new java.util.ArrayList<>();
        Settings.serviceReplacesUpdateChecker(off, notes);
        assertEquals(false, off.get("service.enabled"));
        assertNull(off.get("update-checker"));
        assertEquals(1, notes.size());

        ConfigTree on = new ConfigTree(Map.of("update-checker", Map.of("enabled", true)));
        Settings.serviceReplacesUpdateChecker(on, new java.util.ArrayList<>());
        assertNull(on.get("service"), "on is the default");
        assertNull(on.get("update-checker"));

        ConfigTree absent = new ConfigTree(Map.of("debug", true));
        List<String> none = new java.util.ArrayList<>();
        Settings.serviceReplacesUpdateChecker(absent, none);
        assertEquals(List.of(), none);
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
    void aLanguageIsAnyWellFormedCodeInLowerCase() {
        List<String> problems = new java.util.ArrayList<>();
        assertEquals("pt_br", read(Map.of("language", "PT_BR"), problems).language());
        assertEquals(List.of(), problems);
        assertEquals("en", read(Map.of("language", "../../evil"), problems).language());
        assertTrue(problems.get(0).startsWith("language: '../../evil' is not a language code"), problems.toString());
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

    @Test
    void sslVerifyIsOnByDefaultAndDescribed() {
        StorageSettings fresh = read(Map.of(), new java.util.ArrayList<>()).storage();
        assertFalse(fresh.ssl());
        assertTrue(fresh.sslVerify(), "a new install checks the certificate once ssl is switched on");

        StorageSettings verified = read(Map.of("storage", Map.of("type", "mysql",
                "mysql", Map.of("ssl", true))), new java.util.ArrayList<>()).storage();
        assertTrue(verified.sslVerify());
        assertTrue(verified.describe().endsWith(", TLS)"), verified.describe());

        StorageSettings unchecked = read(Map.of("storage", Map.of("type", "mysql",
                "mysql", Map.of("ssl", true, "ssl-verify", false))), new java.util.ArrayList<>()).storage();
        assertFalse(unchecked.sslVerify());
        assertTrue(unchecked.describe().contains("without certificate check"), unchecked.describe());
    }

    @Test
    void anOldConfigWithSslKeepsConnectingWithoutTheCheckAndIsWarnedOnce() {
        for (Object on : List.of(true, Boolean.TRUE, "true", "yes", "on", "TRUE", "True", " Yes ", "ON", "On")) {
            ConfigTree tree = new ConfigTree(Map.of("storage", Map.of("mysql", Map.of("ssl", on))));
            List<String> notes = new java.util.ArrayList<>();
            List<String> warnings = new java.util.ArrayList<>();
            Settings.sslVerifyKeepsOldConnections(tree, notes, warnings);
            assertEquals(false, tree.get("storage.mysql.ssl-verify"), "ssl: " + on);
            assertEquals(on, tree.get("storage.mysql.ssl"), "ssl stays as it was");
            assertEquals(List.of(Settings.SSL_VERIFY_WARNING), warnings);
            assertEquals(List.of(), notes);
        }
        String w = Settings.SSL_VERIFY_WARNING;
        assertTrue(w.contains("NOT") && w.contains("pose as the database"), "the risk: " + w);
        assertTrue(w.contains("set storage.mysql.ssl-verify to true") && w.contains("trust store"), "the switch: " + w);
    }

    @Test
    void aConfigWithSslOffOrAnExplicitChoiceGetsNoWarning() {
        for (Map<String, Object> mysql : List.<Map<String, Object>>of(Map.of("ssl", false), Map.of(),
                Map.of("ssl", true, "ssl-verify", true))) {
            ConfigTree tree = new ConfigTree(Map.of("storage", Map.of("mysql", mysql)));
            List<String> warnings = new java.util.ArrayList<>();
            Settings.sslVerifyKeepsOldConnections(tree, new java.util.ArrayList<>(), warnings);
            assertEquals(List.of(), warnings, mysql.toString());
            assertEquals(mysql.get("ssl-verify"), tree.get("storage.mysql.ssl-verify"),
                    "left to the template's default, or the owner's choice: " + mysql);
        }
        ConfigTree none = new ConfigTree(Map.of("debug", true));
        Settings.sslVerifyKeepsOldConnections(none, new java.util.ArrayList<>(), new java.util.ArrayList<>());
        assertNull(none.get("storage"));
    }

    @Test
    void theStepReadsSslExactlyAsThePluginDoes() {
        List<Object> values = List.of(true, false, "true", "false", "yes", "no", "on", "off", "TRUE", "No", " On ",
                "OFF", "1", "0", "y", "maybe", "", 1);
        for (Object value : values) {
            ConfigReader reader = new ConfigReader(new MapConfigSource(Map.of("v", value)));
            boolean plugin = reader.bool("v", false);
            ConfigTree tree = new ConfigTree(Map.of("storage", Map.of("mysql", Map.of("ssl", value))));
            List<String> warnings = new java.util.ArrayList<>();
            Settings.sslVerifyKeepsOldConnections(tree, new java.util.ArrayList<>(), warnings);
            assertEquals(plugin, !warnings.isEmpty(), "ssl: '" + value + "'");
            assertEquals(plugin ? Boolean.FALSE : null, tree.get("storage.mysql.ssl-verify"), "ssl: '" + value + "'");
            assertEquals(ConfigReader.parseBool(value) == null ? null : plugin, ConfigReader.parseBool(value));
        }
    }

    @Test
    void anOldSslVerifyThePluginWouldNotReadIsReplacedByFalseAndAChoiceIsKept() {
        for (Object unreadable : List.of("maybe", "", "1")) {
            ConfigTree tree = new ConfigTree(Map.of("storage", Map.of("mysql", Map.of("ssl", true,
                    "ssl-verify", unreadable))));
            List<String> warnings = new java.util.ArrayList<>();
            Settings.sslVerifyKeepsOldConnections(tree, new java.util.ArrayList<>(), warnings);
            assertEquals(false, tree.get("storage.mysql.ssl-verify"), "would have read as the default, on: " + unreadable);
            assertEquals(List.of(Settings.SSL_VERIFY_WARNING), warnings);
        }
        for (Object choice : List.of(true, false, "yes", "Off")) {
            ConfigTree tree = new ConfigTree(Map.of("storage", Map.of("mysql", Map.of("ssl", "on",
                    "ssl-verify", choice))));
            List<String> warnings = new java.util.ArrayList<>();
            Settings.sslVerifyKeepsOldConnections(tree, new java.util.ArrayList<>(), warnings);
            assertEquals(choice, tree.get("storage.mysql.ssl-verify"));
            assertEquals(List.of(), warnings);
        }
    }
}
