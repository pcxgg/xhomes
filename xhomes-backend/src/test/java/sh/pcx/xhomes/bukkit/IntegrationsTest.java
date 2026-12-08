package sh.pcx.xhomes.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.placeholder.XHomesExpansion;

/**
 * The optional integrations: the PlaceholderAPI expansion, the PCX service's notices, the Discord
 * webhook and the bStats switch. A local HTTP server stands in for api.pcx.sh and Discord.
 */
class IntegrationsTest extends PluginTestSupport {

    private HttpServer http;
    private final LinkedBlockingQueue<String> posts = new LinkedBlockingQueue<>();
    private final AtomicInteger serviceRequests = new AtomicInteger();
    private String previousServiceUrl;

    @AfterEach
    void stopHttp() {
        if (http != null) {
            http.stop(0);
        }
        if (previousServiceUrl != null) {
            System.setProperty(XHomesPlugin.SERVICE_URL_PROPERTY, previousServiceUrl);
        }
    }

    /** Serves {@code record} as the plugin's record on the PCX service and records what is posted to /hook. */
    private String startHttp(String record) throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/v1/plugins/xhomes", exchange -> {
            serviceRequests.incrementAndGet();
            byte[] body = record.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.createContext("/hook", exchange -> {
            posts.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        http.start();
        return "http://127.0.0.1:" + http.getAddress().getPort();
    }

    @Test
    void theExpansionAnswersLikePlaceholderApiWouldAsk() {
        PlayerMock alice = server.addPlayer("Alice");
        XHomesExpansion expansion = new XHomesExpansion(plugin, plugin.placeholders());

        assertEquals("xhomes", expansion.getIdentifier());
        assertEquals("Supatuck", expansion.getAuthor());
        assertEquals(plugin.getPluginMeta().getVersion(), expansion.getVersion());
        assertTrue(expansion.persist());
        assertEquals("0", expansion.onRequest(alice, "homes"));
        assertEquals("3", expansion.onRequest(alice, "limit"));
        assertEquals(plugin.getPluginMeta().getVersion(), expansion.onRequest(null, "version"));
        assertNull(expansion.onRequest(alice, "no_such_placeholder"));
    }

    /** Points the plugin at the stand-in service and restarts it with {@code edit} applied to config.yml. */
    private void restartAgainst(String base, UnaryOperator<String> edit) throws IOException {
        previousServiceUrl = System.getProperty(XHomesPlugin.SERVICE_URL_PROPERTY);
        System.setProperty(XHomesPlugin.SERVICE_URL_PROPERTY, base);
        restartWithConfig(edit);
    }

    /** A record saying 99.0.0 is out, with an announcement for every version and one known problem. */
    private static final String RECORD = """
            {"name": "xHomes", "latest": "99.0.0", "latest_url": "https://example.org/get",
             "latest_notes": "Everything is faster.",
             "announcements": [{"id": "hello", "level": "info", "text": "Hello admins."},
                               {"id": "old-only", "level": "critical", "text": "Not for you.", "max_version": "0.0.1"}],
             "compatibility": {"minecraft": {"1.0": "98.0.0"}},
             "unsafe_versions": [{"range": ">=0.0.0", "reason": "it is a test", "fixed_in": "99.0.0"}],
             "changelog": []}
            """;

    @Test
    void adminsAreToldWhatTheServiceSaysWhenTheyJoin() throws IOException {
        String base = startHttp(RECORD);
        restartAgainst(base, config -> config);
        await("the service's answer", () -> plugin.service().info().isPresent());

        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.disconnect();
        admin.reconnect();
        PlayerMock player = server.addPlayer("Player");

        List<String> told = lines(admin);
        String version = plugin.getPluginMeta().getVersion();
        assertTrue(told.contains("xHomes 99.0.0 is available; this server runs " + version
                + ". https://example.org/get"), told.toString());
        assertTrue(told.contains("xHomes news: Hello admins. https://docs.pcx.sh/xhomes/"), told.toString());
        assertTrue(told.contains("xHomes " + version + " has a known problem: it is a test. Update to 99.0.0. "
                + "https://docs.pcx.sh/xhomes/"), told.toString());
        assertFalse(told.stream().anyMatch(line -> line.contains("Not for you")), "filtered by version");
        assertFalse(told.stream().anyMatch(line -> line.contains("does not support")), "another Minecraft version");
        assertEquals(List.of(), lines(player));

        admin.disconnect();
        admin.reconnect();
        assertFalse(lines(admin).stream().anyMatch(line -> line.contains("Hello admins")),
                "an announcement is shown once per start");
        assertTrue(Files.readString(plugin.getDataFolder().toPath().resolve("announcements-shown.txt")).contains("hello"));
    }

    @Test
    void anAdminOnAMinecraftVersionTheReleaseDoesNotSupportIsWarned() throws IOException {
        String minecraft = plugin.minecraftVersion();
        String base = startHttp(RECORD.replace("\"1.0\": \"98.0.0\"", "\"" + minecraft + "\": \"98.0.0\""));
        restartAgainst(base, config -> config);
        await("the service's answer", () -> plugin.service().info().isPresent());

        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.disconnect();
        admin.reconnect();

        assertTrue(lines(admin).contains("xHomes " + plugin.getPluginMeta().getVersion()
                + " does not support Minecraft " + minecraft + "; 98.0.0 or newer does. https://example.org/get"));
    }

    @Test
    void theServiceIsNeverAskedWhileItIsSwitchedOff() throws IOException {
        String base = startHttp(RECORD);
        restartAgainst(base, config -> config.replaceFirst("(?m)^  enabled: true(\\R  # Tell admins)",
                "  enabled: false$1"));
        assertFalse(plugin.settings().service().enabled(), "the switch was found");

        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.disconnect();
        admin.reconnect();
        server.getScheduler().performTicks(40);

        assertEquals(0, serviceRequests.get());
        assertTrue(plugin.service().info().isEmpty());
        assertFalse(lines(admin).stream().anyMatch(line -> line.contains("is available")));
    }

    @Test
    void aReloadThatSwitchesTheServiceOnAsksAtOnce() throws IOException {
        String base = startHttp(RECORD);
        restartAgainst(base, config -> config.replaceFirst("(?m)^  enabled: true(\\R  # Tell admins)",
                "  enabled: false$1"));
        server.getScheduler().performTicks(40);
        assertEquals(0, serviceRequests.get());

        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replaceFirst("(?m)^  enabled: false(\\R  # Tell admins)",
                "  enabled: true$1"));
        assertNull(plugin.reload().error());
        assertTrue(plugin.settings().service().enabled(), "the switch was found");

        await("the service's answer", () -> plugin.service().info().isPresent());
        assertEquals(1, serviceRequests.get(), "asked at once, not after six hours");
    }

    @Test
    void anUnreachableServiceChangesNothing() {
        // The test JVM points the client at port 1, where nothing listens.
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.disconnect();
        admin.reconnect();

        assertTrue(plugin.isEnabled());
        assertTrue(plugin.service().info().isEmpty());
        assertEquals(List.of(), lines(admin));
    }

    @Test
    void aNewHomeIsPostedToTheWebhookOnceAndAMoveIsNot() throws Exception {
        String base = startHttp("{}");
        restartWithConfig(config -> config
                .replace("webhooks:\n  enabled: false", "webhooks:\n  enabled: true")
                .replace("  url: \"\"", "  url: \"" + base + "/hook\""));

        PlayerMock alice = server.addPlayer("Alice");
        alice.performCommand("xh set base");
        awaitSaved();
        server.getScheduler().performTicks(2);
        String body = posts.poll(5, TimeUnit.SECONDS);
        assertTrue(body != null && body.contains("\"title\":\"Alice set a home\"")
                && body.contains("set the home **base** in world."), body);

        alice.performCommand("xh set base");
        awaitSaved();
        server.getScheduler().performTicks(2);
        assertNull(posts.poll(500, TimeUnit.MILLISECONDS), "a moved home is not posted");
    }

    @Test
    void webhooksAreOffByDefault() throws InterruptedException {
        server.addPlayer("Alice").performCommand("xh set base");
        awaitSaved();
        server.getScheduler().performTicks(2);
        assertFalse(plugin.settings().webhooks().enabled());
        assertNull(posts.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void metricsNeedTheSwitchAndARealServiceId() {
        assertTrue(XHomesPlugin.metricsWanted(true, 12345));
        assertFalse(XHomesPlugin.metricsWanted(false, 12345));
        assertFalse(XHomesPlugin.metricsWanted(true, 0));
    }

    @Test
    void metricsAreOnByDefaultWithTheRegisteredServiceId() {
        assertEquals(35937, XHomesPlugin.BSTATS_ID);
        assertTrue(plugin.metricsOn());
    }
}
