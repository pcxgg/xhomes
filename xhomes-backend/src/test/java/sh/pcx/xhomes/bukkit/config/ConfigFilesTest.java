package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.config.ConfigMigration;
import sh.pcx.xhomes.common.config.HomesSettings;
import sh.pcx.xhomes.common.config.ServiceSettings;
import sh.pcx.xhomes.common.config.Settings;
import sh.pcx.xhomes.common.config.StorageType;

/** Reading, migrating and falling back on the files in the data folder. */
class ConfigFilesTest {

    @TempDir
    Path folder;

    static String bundled(String name) throws IOException {
        try (InputStream in = ConfigFilesTest.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException(name + " not on the test classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void writeConfig(String text) throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(ConfigFiles.CONFIG), text);
    }

    @Test
    void theFirstStartWritesTheBundledFilesAndTheyValidateCleanly() throws IOException {
        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertEquals(bundled("config.yml"), Files.readString(folder.resolve("config.yml")));
        assertEquals(bundled("messages.yml"), Files.readString(folder.resolve("messages.yml")));
        assertEquals(List.of(), loaded.problems(), "the bundled config must validate cleanly");
        assertEquals(List.of(), loaded.notices());
        assertTrue(loaded.storageKnown());
        assertNull(loaded.fallback());

        Settings settings = loaded.settings();
        assertEquals("en", settings.language());
        assertFalse(settings.debug());
        assertEquals(StorageType.SQLITE, settings.storage().type());
        assertEquals(HomesSettings.DEFAULTS, settings.homes());
    }

    @Test
    void badValuesAreReportedAndReplacedByDefaults() throws IOException {
        writeConfig(bundled("config.yml")
                .replace("debug: false", "debug: maybe")
                .replace("port: 3306", "port: 99999"));

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertFalse(loaded.settings().debug());
        assertEquals(3306, loaded.settings().storage().port());
        assertEquals(2, loaded.problems().size(), loaded.problems().toString());
    }

    @Test
    void invalidYamlIsAnErrorThatNamesTheFile() throws IOException {
        writeConfig("debug: [unclosed\n");

        IOException error = assertThrows(IOException.class, () -> ConfigFiles.load(folder, ConfigFilesTest::bundled));
        assertTrue(error.getMessage().startsWith("config.yml is not valid YAML"), error.getMessage());
    }

    @Test
    void aBrokenConfigAtStartupUsesTheLastConfigThatLoaded() throws IOException {
        writeConfig(bundled("config.yml").replace("type: \"sqlite\"", "type: \"mysql\""));
        ConfigFiles.load(folder, ConfigFilesTest::bundled);
        writeConfig("debug: [unclosed\n");

        ConfigFiles.Loaded loaded = ConfigFiles.loadForStartup(folder, ConfigFilesTest::bundled);

        assertNotNull(loaded.fallback());
        assertTrue(loaded.fallback().contains(ConfigFiles.LAST_GOOD), loaded.fallback());
        assertTrue(loaded.storageKnown());
        assertEquals(StorageType.MYSQL, loaded.settings().storage().type());
    }

    @Test
    void aBrokenConfigWithoutALastGoodCopyNeverOpensTheDefaultDatabase() throws IOException {
        writeConfig("debug: [unclosed\n");

        ConfigFiles.Loaded loaded = ConfigFiles.loadForStartup(folder, ConfigFilesTest::bundled);

        assertFalse(loaded.storageKnown(), "defaults must not stand in for the admin's database");
        assertTrue(loaded.fallback().contains("WITHOUT A DATABASE"), loaded.fallback());
        assertEquals("debug: [unclosed\n", Files.readString(folder.resolve("config.yml")), "left for the admin to fix");
    }

    @Test
    void theUpdateCheckerOfTheFirstLayoutBecomesTheServiceSection() throws IOException {
        writeConfig("config-version: 1\nupdate-checker:\n  enabled: false\nhomes:\n  default-limit: 5\n");

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertFalse(loaded.settings().service().enabled(), "switched off, it still contacts nothing");
        assertEquals(5, loaded.settings().homes().limits().defaultLimit());
        String migrated = Files.readString(folder.resolve("config.yml"));
        assertFalse(migrated.contains("update-checker"), migrated);
        assertTrue(migrated.contains("config-version: " + Settings.CONFIG_VERSION), migrated);
        assertTrue(Files.exists(folder.resolve("config.v1-backup.yml")));
        assertTrue(loaded.notices().stream().anyMatch(note -> note.contains("service.enabled: false")),
                loaded.notices().toString());
        assertEquals(List.of(), loaded.problems());

        writeConfig("config-version: 1\nupdate-checker:\n  enabled: true\n");
        Files.delete(folder.resolve("config.v1-backup.yml"));
        assertEquals(ServiceSettings.DEFAULTS, ConfigFiles.load(folder, ConfigFilesTest::bundled).settings().service());
    }

    /** A 1.0.0 config.yml (version 2) with the given storage.mysql.ssl line. */
    static String version2(String ssl) throws IOException {
        String text = bundled("config.yml").replace("config-version: " + Settings.CONFIG_VERSION, "config-version: 2");
        int start = text.indexOf("    # With ssl on: check");
        int end = text.indexOf("    ssl-verify: true\n") + "    ssl-verify: true\n".length();
        return (text.substring(0, start) + text.substring(end))
                .replace("type: \"sqlite\"", "type: \"mysql\"")
                .replace("    ssl: false\n", "    " + ssl + "\n");
    }

    @Test
    void aNewConfigVerifiesTheCertificate() throws IOException {
        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);
        assertTrue(loaded.settings().storage().sslVerify());
        assertTrue(Files.readString(folder.resolve("config.yml")).contains("ssl-verify: true"));
    }

    @Test
    void aConfigFromBeforeSslVerifyThatHadSslKeepsConnectingAndWarnsOnce() throws IOException {
        writeConfig(version2("ssl: true"));

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertTrue(loaded.settings().storage().ssl());
        assertFalse(loaded.settings().storage().sslVerify(), "encrypted, unchecked: as it connected before");
        String migrated = Files.readString(folder.resolve("config.yml"));
        assertTrue(migrated.contains("    ssl: true\n    # With ssl on"), migrated);
        assertTrue(migrated.contains("    ssl-verify: false\n"), migrated);
        assertTrue(Files.exists(folder.resolve("config.v2-backup.yml")));
        List<String> warnings = loaded.problems().stream().filter(p -> p.contains("ssl-verify")).toList();
        assertEquals(1, warnings.size(), loaded.problems().toString());
        assertTrue(warnings.get(0).contains("NOT checked"), warnings.get(0));

        ConfigFiles.Loaded again = ConfigFiles.load(folder, ConfigFilesTest::bundled);
        assertEquals(List.of(), again.problems(), "the warning is shown once, by the start that migrated");
        assertEquals(List.of(), again.notices());
        assertFalse(again.settings().storage().sslVerify(), "and the choice stays");
        assertEquals(migrated, Files.readString(folder.resolve("config.yml")));
    }

    @Test
    void everySpellingOfSslOnThePluginReadsKeepsAnOldInstallUnchecked() throws IOException {
        for (String ssl : List.of("ssl: true", "ssl: \"true\"", "ssl: 'TRUE'", "ssl: yes", "ssl: \"Yes\"", "ssl: On",
                "ssl: \"on\"", "ssl: \" ON \"")) {
            Files.deleteIfExists(folder.resolve("config.v2-backup.yml"));
            writeConfig(version2(ssl));

            ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

            assertTrue(loaded.settings().storage().ssl(), ssl);
            assertFalse(loaded.settings().storage().sslVerify(), ssl);
            assertTrue(Files.readString(folder.resolve("config.yml")).contains("    ssl-verify: false\n"), ssl);
            assertEquals(1, loaded.problems().stream().filter(p -> p.contains("ssl-verify")).count(),
                    ssl + ": " + loaded.problems());
            assertFalse(ConfigFiles.load(folder, ConfigFilesTest::bundled).settings().storage().sslVerify(), ssl);
        }
    }

    @Test
    void aFlowStyleStorageSectionFromBeforeSslVerifyStaysUnchecked() throws IOException {
        writeConfig("config-version: 2\nstorage: {type: mysql, mysql: {host: db.example, ssl: \"yes\", "
                + "properties: {}}}\n");

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertEquals("db.example", loaded.settings().storage().host());
        assertTrue(loaded.settings().storage().ssl());
        assertFalse(loaded.settings().storage().sslVerify());
        assertTrue(Files.readString(folder.resolve("config.yml")).contains("    ssl-verify: false\n"));
        assertFalse(ConfigFiles.load(folder, ConfigFilesTest::bundled).settings().storage().sslVerify());

        writeConfig("config-version: 2\nstorage: {mysql: {ssl: true, ssl-verify: true}}\n");
        assertTrue(ConfigFiles.load(folder, ConfigFilesTest::bundled).settings().storage().sslVerify(),
                "an explicit choice is kept");
    }

    @Test
    void aConfigAlreadyAtTheNewVersionKeepsWhatItSays() throws IOException {
        writeConfig(bundled("config.yml").replace("    ssl: false\n", "    ssl: true\n"));
        assertTrue(ConfigFiles.load(folder, ConfigFilesTest::bundled).settings().storage().sslVerify());
        writeConfig(bundled("config.yml").replace("    ssl: false\n", "    ssl: true\n")
                .replace("ssl-verify: true", "ssl-verify: false"));
        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);
        assertFalse(loaded.settings().storage().sslVerify());
        assertFalse(loaded.notices().stream().anyMatch(n -> n.contains("Updated config.yml")), loaded.notices().toString());
    }

    @Test
    void aBrokenConfigAfterTheUpgradeFallsBackOnTheOldLastGoodCopyAsTheOldVersionMeantIt() throws IOException {
        for (String ssl : List.of("ssl: true", "ssl: \"On\"")) {
            // What 1.0.0 left behind: its config.yml, copied to the last-good file on every load.
            Files.writeString(folder.resolve(ConfigFiles.LAST_GOOD), version2(ssl));
            writeConfig("debug: [unclosed\n");

            ConfigFiles.Loaded loaded = ConfigFiles.loadForStartup(folder, ConfigFilesTest::bundled);

            assertNotNull(loaded.fallback());
            assertTrue(loaded.storageKnown());
            assertEquals(StorageType.MYSQL, loaded.settings().storage().type());
            assertTrue(loaded.settings().storage().ssl(), ssl);
            assertFalse(loaded.settings().storage().sslVerify(), ssl + ": must not start checking certificates");
            assertTrue(loaded.problems().stream().anyMatch(p -> p.contains("ssl-verify was set to false")),
                    loaded.problems().toString());
            assertEquals(version2(ssl), Files.readString(folder.resolve(ConfigFiles.LAST_GOOD)), "read, not rewritten");
        }
    }

    @Test
    void aConfigThatCannotBeRewrittenOnTheFirstStartAfterTheUpgradeStaysUnchecked() throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(ConfigFiles.LAST_GOOD), version2("ssl: yes"));
        writeConfig(version2("ssl: yes"));
        Files.writeString(folder.resolve(ConfigFiles.MESSAGES), bundled("messages.yml"));
        Set<PosixFilePermission> was = Files.getPosixFilePermissions(folder);
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assertThrows(IOException.class, () -> ConfigFiles.load(folder, ConfigFilesTest::bundled),
                    "the migration's backup cannot be written");

            ConfigFiles.Loaded loaded = ConfigFiles.loadForStartup(folder, ConfigFilesTest::bundled);

            assertNotNull(loaded.fallback());
            assertTrue(loaded.settings().storage().ssl());
            assertFalse(loaded.settings().storage().sslVerify());
        } finally {
            Files.setPosixFilePermissions(folder, was);
        }
    }

    @Test
    void aLastGoodCopyAtTheNewVersionKeepsWhatItSays() throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(ConfigFiles.LAST_GOOD), bundled("config.yml")
                .replace("type: \"sqlite\"", "type: \"mysql\"").replace("    ssl: false\n", "    ssl: true\n"));
        writeConfig("debug: [unclosed\n");

        ConfigFiles.Loaded loaded = ConfigFiles.loadForStartup(folder, ConfigFilesTest::bundled);

        assertTrue(loaded.settings().storage().ssl());
        assertTrue(loaded.settings().storage().sslVerify(), "a 1.0.1 file that says check, checks");
        assertFalse(loaded.problems().stream().anyMatch(p -> p.contains("ssl-verify")), loaded.problems().toString());
    }

    @Test
    void aConfigFromBeforeSslVerifyWithoutSslGainsTheDefault() throws IOException {
        writeConfig(version2("ssl: false"));

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertFalse(loaded.settings().storage().ssl());
        assertTrue(loaded.settings().storage().sslVerify());
        assertTrue(Files.readString(folder.resolve("config.yml")).contains("    ssl-verify: true\n"));
        assertEquals(List.of(), loaded.problems());
    }

    @Test
    void anOlderConfigIsMigratedStepByStepWithABackup() throws IOException {
        String old = bundled("config.yml").replace("debug: false", "verbose: true");
        writeConfig(old);
        int next = Settings.CONFIG_VERSION + 1;
        List<ConfigMigration> steps = new java.util.ArrayList<>(Settings.MIGRATIONS);
        steps.add(ConfigMigration.of(Settings.CONFIG_VERSION, (tree, notes) -> {
            if (tree.move("verbose", "debug")) {
                notes.add("verbose is now debug");
            }
        }));

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled, steps, next);

        assertTrue(loaded.settings().debug());
        Path backup = folder.resolve("config.v" + Settings.CONFIG_VERSION + "-backup.yml");
        assertEquals(old, Files.readString(backup));
        String migrated = Files.readString(folder.resolve("config.yml"));
        assertTrue(migrated.contains("config-version: " + next), migrated);
        assertTrue(migrated.contains("debug: true"), migrated);
        assertTrue(migrated.contains("# Log extra detail"), "the comments are kept");
        assertTrue(loaded.notices().contains("verbose is now debug"), loaded.notices().toString());
        assertTrue(loaded.notices().get(0).contains(backup.getFileName().toString()), loaded.notices().toString());

        ConfigFiles.Loaded again = ConfigFiles.load(folder, ConfigFilesTest::bundled, steps, next);
        assertEquals(List.of(), again.notices(), "a migrated file is not migrated again");
    }

    @Test
    void aConfigFromANewerVersionIsReported() throws IOException {
        writeConfig(bundled("config.yml").replace("config-version: " + Settings.CONFIG_VERSION, "config-version: 99"));

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertTrue(loaded.problems().get(0).contains("newer version"), loaded.problems().toString());
    }

    @Test
    void aBrokenMessagesFileFallsBackToTheBundledMessages() throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("messages.yml"), "no-permission: [unclosed\n");

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        assertEquals(1, loaded.problems().size(), loaded.problems().toString());
        assertTrue(loaded.messages().get("no-permission").contains("permission"));
    }
}
