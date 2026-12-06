package sh.pcx.xhomes.common.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.common.service.PluginLog;

/** The update checker against a local HTTP server standing in for GitHub. */
class UpdateCheckerTest {

    private HttpServer server;
    private final AtomicReference<String> manifest = new AtomicReference<>("");
    private final AtomicInteger status = new AtomicInteger(200);

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/versions.json", exchange -> {
            byte[] body = manifest.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private UpdateChecker checker(String running) {
        return new UpdateChecker(PluginLog.NONE,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/versions.json", running);
    }

    @Test
    void aNewerReleaseIsReportedWithItsLinkAndNotes() {
        manifest.set("{\n  \"latest\": \"1.2.0\",\n  \"latest_url\": \"https://github.com/pcxgg/xhomes/releases\",\n"
                + "  \"latest_notes\": \"Faster \\\"info\\\" output\"\n}");
        UpdateChecker checker = checker("1.1.0");

        UpdateChecker.Result result = checker.check().orElseThrow();
        assertTrue(result.updateAvailable());
        assertEquals("1.2.0", result.latest());
        assertEquals("https://github.com/pcxgg/xhomes/releases", result.url());
        assertEquals("Faster \"info\" output", result.notes());
        assertEquals(Optional.of(result), checker.update());
    }

    @Test
    void theSameOrAnOlderReleaseIsNoUpdate() {
        manifest.set("{\"latest\": \"1.0.0\"}");
        UpdateChecker checker = checker("1.0.0");
        assertFalse(checker.check().orElseThrow().updateAvailable());
        assertTrue(checker.update().isEmpty());
        assertTrue(checker.result().isPresent());
        assertNull(checker.result().get().url());
    }

    @Test
    void aMissingOrBrokenManifestIsNoResultAndNoError() {
        status.set(404);
        assertTrue(checker("1.0.0").check().isEmpty());
        status.set(200);
        manifest.set("<html>not json</html>");
        assertTrue(checker("1.0.0").check().isEmpty());
        assertTrue(new UpdateChecker(PluginLog.NONE, "http://127.0.0.1:1/versions.json", "1.0.0").check().isEmpty());
    }

    @Test
    void versionsCompareByNumberNotByText() {
        assertEquals(0, UpdateChecker.compareVersions("1.1.0", "1.1.0"));
        assertTrue(UpdateChecker.compareVersions("1.9.0", "1.10.0") < 0);
        assertTrue(UpdateChecker.compareVersions("2.0.0", "1.99.99") > 0);
        assertEquals(0, UpdateChecker.compareVersions("1.0", "1.0.0"));
        assertTrue(UpdateChecker.compareVersions("1.0", "1.0.1") < 0);
    }

    @Test
    void aPreReleaseSortsBeforeItsRelease() {
        assertTrue(UpdateChecker.compareVersions("1.1.0-beta", "1.1.0") < 0);
        assertTrue(UpdateChecker.compareVersions("1.1.0-alpha", "1.1.0-beta") < 0);
        assertTrue(UpdateChecker.compareVersions("1.1.0", "1.1.0-rc1") > 0);
    }

    @Test
    void nullVersionsSortFirst() {
        assertTrue(UpdateChecker.compareVersions(null, "1.0.0") < 0);
        assertTrue(UpdateChecker.compareVersions("1.0.0", null) > 0);
        assertEquals(0, UpdateChecker.compareVersions(null, null));
    }

    @Test
    void oneClientServesEveryCheckAndClosingStopsIt() throws InterruptedException {
        manifest.set("{\"latest\": \"2.0.0\"}");
        UpdateChecker checker = checker("1.0.0");
        assertTrue(checker.check().isPresent());
        assertTrue(checker.check().isPresent(), "the client is reused, not closed after a check");

        checker.close();

        assertTrue(checker.client().awaitTermination(Duration.ofSeconds(5)));
        assertTrue(checker.check().isEmpty(), "a check after close fails quietly");
    }
}
