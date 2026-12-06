package sh.pcx.xhomes.common.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.common.config.ConfigReader;
import sh.pcx.xhomes.common.config.MapConfigSource;
import sh.pcx.xhomes.common.config.Settings;
import sh.pcx.xhomes.common.config.WebhookSettings;
import sh.pcx.xhomes.common.config.WebhookSettings.Event;
import sh.pcx.xhomes.common.service.PluginLog;

// TEMPLATE-SAMPLE: these tests send the sample feature's FIRST_JOIN event. Keep them (escaping,
// mentions, the queue, failures) and send one of your own events instead.

/** The webhook sender against a local HTTP server standing in for Discord. */
class DiscordWebhookTest {

    private HttpServer server;
    private final LinkedBlockingQueue<String> bodies = new LinkedBlockingQueue<>();
    private final AtomicInteger status = new AtomicInteger(204);
    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private DiscordWebhook webhook;

    private final PluginLog log = new PluginLog() {
        @Override
        public void info(String message) {
        }

        @Override
        public void warn(String message) {
            warnings.add(message);
        }

        @Override
        public void error(String message, Throwable error) {
            warnings.add(message);
        }

        @Override
        public void debug(String message) {
        }
    };

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(status.get(), -1);
            exchange.close();
        });
        server.start();
        webhook = new DiscordWebhook(log);
    }

    @AfterEach
    void stop() {
        webhook.close(1000);
        server.stop(0);
    }

    private WebhookSettings settings(Object... pairs) {
        Object[] all = new Object[pairs.length + 4];
        all[0] = "webhooks.enabled";
        all[1] = true;
        all[2] = "webhooks.url";
        all[3] = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
        System.arraycopy(pairs, 0, all, 4, pairs.length);
        return Settings.read(new ConfigReader(source(all))).webhooks();
    }

    /** A config from dotted paths and values. */
    static MapConfigSource source(Object... pairs) {
        Map<String, Object> root = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            String[] parts = ((String) pairs[i]).split("\\.");
            Map<String, Object> node = root;
            for (int p = 0; p < parts.length - 1; p++) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) node.computeIfAbsent(parts[p], k -> new HashMap<>());
                node = child;
            }
            node.put(parts[parts.length - 1], pairs[i + 1]);
        }
        return new MapConfigSource(root);
    }

    @Test
    void anEmbedIsPostedWithEscapedValuesAndNoMentions() throws InterruptedException {
        webhook.send(settings(), Event.FIRST_JOIN, Map.of("player", "evil_*name* @everyone\nsecond"));

        String body = bodies.poll(5, TimeUnit.SECONDS);
        assertNotNull(body, "posted");
        assertTrue(body.contains("\"allowed_mentions\":{\"parse\":[]}"), body);
        assertTrue(body.contains("\"title\":\"evil\\\\_\\\\*name\\\\* \\\\@everyone second joined"), body);
        assertTrue(body.contains("\"color\":3447003"), body);
        assertTrue(body.contains("\"username\":\"xHomes\""), body);
    }

    @Test
    void customTemplatesAndColoursAreUsed() throws InterruptedException {
        WebhookSettings settings = settings("webhooks.first-join.title", "Hello {player} ({unknown})",
                "webhooks.first-join.color", "#00ff00", "webhooks.username", "");
        webhook.send(settings, Event.FIRST_JOIN, Map.of("player", "Steve"));

        String body = bodies.poll(5, TimeUnit.SECONDS);
        assertNotNull(body);
        assertTrue(body.contains("\"title\":\"Hello Steve ({unknown})\""), body);
        assertTrue(body.contains("\"color\":65280"), body);
        assertFalse(body.contains("username"), body);
    }

    @Test
    void nothingIsSentWhenWebhooksOrTheEventAreOff() throws InterruptedException {
        webhook.send(settings("webhooks.first-join.enabled", false), Event.FIRST_JOIN, Map.of("player", "Steve"));
        WebhookSettings defaults = Settings.read(new ConfigReader(source())).webhooks();
        assertFalse(defaults.sends(Event.FIRST_JOIN), "off by default");
        webhook.send(defaults, Event.FIRST_JOIN, Map.of());
        webhook.send(WebhookSettings.OFF, Event.FIRST_JOIN, Map.of());
        assertNull(bodies.poll(300, TimeUnit.MILLISECONDS));
    }

    @Test
    void aFailureIsLoggedOnceAndNeverThrown() throws InterruptedException {
        status.set(500);
        WebhookSettings settings = settings();
        webhook.send(settings, Event.FIRST_JOIN, Map.of("player", "A"));
        webhook.send(settings, Event.FIRST_JOIN, Map.of("player", "B"));
        assertNotNull(bodies.poll(5, TimeUnit.SECONDS));
        assertNotNull(bodies.poll(5, TimeUnit.SECONDS));
        webhook.close(2000);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).startsWith("Discord answered the first-join webhook with HTTP 500"));
    }

    @Test
    void anUnreachableUrlOnlyWarns() {
        WebhookSettings settings = settings("webhooks.url", "http://127.0.0.1:1/hook");
        webhook.send(settings, Event.FIRST_JOIN, Map.of("player", "A"));
        webhook.close(10_000);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).startsWith("Could not send the first-join webhook"), warnings.get(0));
    }

    @Test
    void badSettingsAreReportedAndSwitchWebhooksOff() {
        ConfigReader reader = new ConfigReader(source("webhooks.enabled", true, "webhooks.url", "ftp://x",
                "webhooks.first-join.color", "reddish"));
        WebhookSettings settings = Settings.read(reader).webhooks();
        assertFalse(settings.sends(Event.FIRST_JOIN));
        assertEquals(3, reader.problems().size(), reader.problems().toString());
    }

    @Test
    void sixHexDigitsAreAColourEvenWhenTheyAreAllDecimalDigits() {
        assertEquals(0x123456, settings("webhooks.first-join.color", "123456").events().get(Event.FIRST_JOIN).color());
        assertEquals(0x00FF00, settings("webhooks.first-join.color", "#00ff00").events().get(Event.FIRST_JOIN).color());
        assertEquals(0x00FF00, settings("webhooks.first-join.color", "00FF00").events().get(Event.FIRST_JOIN).color());
        assertEquals(3447003, settings("webhooks.first-join.color", "3447003").events().get(Event.FIRST_JOIN).color(),
                "a decimal number as Discord writes it");
    }

    @Test
    void closingStopsTheHttpClient() throws InterruptedException {
        webhook.close(1000);
        assertTrue(webhook.client().awaitTermination(Duration.ofSeconds(5)));
    }

    @Test
    void retryAfterIsReadFromTheRateLimitBody() {
        assertEquals(1500, DiscordWebhook.retryAfterMs("{\"message\": \"rate limited\", \"retry_after\": 1.5}"));
        assertEquals(1000, DiscordWebhook.retryAfterMs("nonsense"));
    }

    @Test
    void jsonStringsAreQuoted() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\"", DiscordWebhook.quote("a\"b\\c\n\u0001"));
    }
}
