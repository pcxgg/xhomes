package sh.pcx.xhomes.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.placeholder.XHomesExpansion;

/**
 * The optional integrations: the PlaceholderAPI expansion, the update notice, the Discord
 * webhook and the bStats switch. A local HTTP server stands in for GitHub and Discord.
 */
class IntegrationsTest extends PluginTestSupport {

    private HttpServer http;
    private final LinkedBlockingQueue<String> posts = new LinkedBlockingQueue<>();
    private String previousUpdateUrl;

    @AfterEach
    void stopHttp() {
        if (http != null) {
            http.stop(0);
        }
        if (previousUpdateUrl != null) {
            System.setProperty(XHomesPlugin.UPDATE_URL_PROPERTY, previousUpdateUrl);
        }
    }

    /** Serves {@code manifest} at /versions.json and records what is posted to /hook. */
    private String startHttp(String manifest) throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/versions.json", exchange -> {
            byte[] body = manifest.getBytes(StandardCharsets.UTF_8);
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

    @Test
    void adminsAreToldAboutANewerReleaseWhenTheyJoin() throws IOException {
        String base = startHttp("{\"latest\": \"99.0.0\", \"latest_url\": \"https://example.org/get\"}");
        previousUpdateUrl = System.getProperty(XHomesPlugin.UPDATE_URL_PROPERTY);
        System.setProperty(XHomesPlugin.UPDATE_URL_PROPERTY, base + "/versions.json");
        restartWithConfig(config -> config);
        await("the update check", () -> plugin.updates().update().isPresent());

        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.disconnect();
        admin.reconnect();
        PlayerMock player = server.addPlayer("Player");

        assertTrue(lines(admin).contains("xHomes 99.0.0 is available; this server runs "
                + plugin.getPluginMeta().getVersion() + ". https://example.org/get"));
        assertFalse(lines(player).stream().anyMatch(line -> line.contains("is available")));
    }

    @Test
    void noNoticeWhileTheUpdateCheckerIsOff() throws IOException {
        String base = startHttp("{\"latest\": \"99.0.0\"}");
        previousUpdateUrl = System.getProperty(XHomesPlugin.UPDATE_URL_PROPERTY);
        System.setProperty(XHomesPlugin.UPDATE_URL_PROPERTY, base + "/versions.json");
        restartWithConfig(config -> config.replace("update-checker:\n  enabled: true",
                "update-checker:\n  enabled: false"));

        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.disconnect();
        admin.reconnect();

        assertTrue(plugin.updates().result().isEmpty(), "not checked");
        assertFalse(lines(admin).stream().anyMatch(line -> line.contains("is available")));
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
