package sh.pcx.xhomes.bukkit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.storage.DataSources;

/**
 * A 1.0.0 config.yml with {@code ssl: true}, pointing at a real server with a self-signed
 * certificate ({@code XHOMES_TEST_MYSQL_SSL_URL}, user and password in it): after the update it
 * still connects, encrypted, through the server's own driver, and the start that migrated it
 * warned once that the certificate is not checked.
 */
@EnabledIfEnvironmentVariable(named = "XHOMES_TEST_MYSQL_SSL_URL", matches = ".+")
class SslVerifyMigrationServerTest {

    @TempDir
    Path folder;

    @Test
    void anUpdatedConfigWithSslStillConnectsAndWarnedOnce() throws Exception {
        URI url = URI.create(System.getenv("XHOMES_TEST_MYSQL_SSL_URL"));
        String[] user = url.getUserInfo().split(":", 2);
        String old = ConfigFilesTest.version2("ssl: true")
                .replace("host: \"localhost\"", "host: \"127.0.0.1\"")
                .replace("port: 3306", "port: " + url.getPort())
                .replace("database: \"minecraft\"", "database: \"" + url.getPath().substring(1) + "\"")
                .replace("username: \"root\"", "username: \"" + user[0] + "\"")
                .replace("password: \"\"", "password: \"" + (user.length > 1 ? user[1] : "") + "\"");
        Files.writeString(folder.resolve(ConfigFiles.CONFIG), old);

        ConfigFiles.Loaded loaded = ConfigFiles.load(folder, ConfigFilesTest::bundled);

        List<String> warnings = loaded.problems().stream().filter(p -> p.contains("ssl-verify")).toList();
        assertEquals(1, warnings.size(), loaded.problems().toString());
        assertFalse(loaded.settings().storage().sslVerify());
        try (HikariDataSource ds = DataSources.create(loaded.settings().storage(), folder, "ssl-migration");
             Connection c = ds.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
            assertTrue(rs.next());
            String cipher = rs.getString(2);
            assertFalse(cipher == null || cipher.isBlank(), "encrypted: " + cipher);
        }
        assertEquals(List.of(), ConfigFiles.load(folder, ConfigFilesTest::bundled).problems(), "warned once");
    }
}
