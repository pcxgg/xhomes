package sh.pcx.xhomes.bukkit.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import sh.pcx.xhomes.bukkit.PluginTestSupport;
import sh.pcx.xhomes.bukkit.XHomesPlugin;
import sh.pcx.xhomes.bukkit.service.ErrorReports;
import sh.pcx.xhomes.common.pcxapi.ServiceClient;

/**
 * {@code /xh changelog}, {@code language download} and {@code report} against a local HTTP
 * server standing in for api.pcx.sh.
 */
class ServiceCommandsTest extends PluginTestSupport {

    private static final String RECORD = """
            {"name": "xHomes", "latest": "1.2.0", "latest_url": "https://example.org/get",
             "announcements": [], "compatibility": {"minecraft": {}}, "unsafe_versions": [],
             "changelog": [{"version": "1.2.0", "date": "2026-12-05", "notes": ["Folia support.", "Faster."]},
                           {"version": "1.1.0", "date": "2026-11-01", "notes": ["First."]}]}
            """;
    private static final String GERMAN = "no-permission: \"<red>Keine Berechtigung.\"\n";

    private HttpServer http;
    private String previousServiceUrl;
    private final List<String> reports = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startService() throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", this::answer);
        http.start();
        previousServiceUrl = System.getProperty(XHomesPlugin.SERVICE_URL_PROPERTY);
        System.setProperty(XHomesPlugin.SERVICE_URL_PROPERTY, "http://127.0.0.1:" + http.getAddress().getPort());
        restartWithConfig(config -> config);
    }

    @AfterEach
    void stopService() {
        http.stop(0);
        if (previousServiceUrl != null) {
            System.setProperty(XHomesPlugin.SERVICE_URL_PROPERTY, previousServiceUrl);
        }
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        byte[] body;
        int status = 200;
        if (path.equals("/v1/plugins/xhomes")) {
            body = RECORD.getBytes(StandardCharsets.UTF_8);
        } else if (path.equals("/v1/plugins/xhomes/translations/de")) {
            body = GERMAN.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("X-Pcx-Sha256", ServiceClient.sha256(body));
        } else if (path.equals("/v1/reports") && exchange.getRequestMethod().equals("POST")) {
            reports.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            body = "{\"id\":\"abc\",\"url\":\"https://paste.pcx.sh/abc\",\"expires\":\"x\"}".getBytes(StandardCharsets.UTF_8);
            status = 201;
        } else {
            body = "{\"error\":{\"code\":\"not_found\"}}".getBytes(StandardCharsets.UTF_8);
            status = 404;
        }
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Test
    void theChangelogListsTheRecentReleases() {
        await("the service's answer", () -> plugin.service().info().isPresent());
        consoleLines();

        console("xh changelog");

        List<String> lines = consoleLines();
        assertTrue(lines.get(0).startsWith("xHomes releases (this server runs "), lines.toString());
        assertEquals(List.of("1.2.0 2026-12-05", " - Folia support.", " - Faster.", "1.1.0 2026-11-01", " - First."),
                lines.subList(1, lines.size()));
    }

    @Test
    void aTranslationIsDownloadedCheckedAndSaved() throws IOException {
        console("xh language download de");
        awaitConsole("Saved messages_de.yml");

        Path file = plugin.getDataFolder().toPath().resolve("messages_de.yml");
        assertTrue(Files.readString(file).endsWith(GERMAN));

        // Switching to it is the admin's choice, and a reload applies it.
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("language: \"en\"", "language: \"de\""));
        console("xh reload");
        assertEquals("de", plugin.settings().language());
        PlayerMock player = server.addPlayer("Alice");
        player.performCommand("xh reload");
        assertEquals(List.of("Keine Berechtigung."), lines(player));
    }

    @Test
    void aMissingTranslationOrEnglishIsSaidAndNothingIsWritten() {
        console("xh language download fr");
        awaitConsole("could not be downloaded");
        console("xh language download en");
        awaitConsole("English is built in");
        assertFalse(Files.exists(plugin.getDataFolder().toPath().resolve("messages_fr.yml")));
    }

    @Test
    void aReportIsShownFirstAndOnlySentOnConfirm() throws Exception {
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("password: \"\"", "password: \"hunter2\""));
        plugin.getLogger().log(java.util.logging.Level.SEVERE, "Something broke",
                new IllegalStateException("store closed"));

        console("xh report after a reload");
        awaitConsole("report confirm");
        List<String> preview = consoleLines();
        assertTrue(preview.stream().anyMatch(line -> line.contains("SEVERE: Something broke")), preview.toString());
        assertTrue(preview.stream().anyMatch(line -> line.contains(ErrorReports.PREVIEW_FILE)), preview.toString());
        String file = Files.readString(plugin.getDataFolder().toPath().resolve(ErrorReports.PREVIEW_FILE));
        assertTrue(file.contains("java.lang.IllegalStateException: store closed"));
        assertFalse(file.contains("hunter2"));
        assertTrue(reports.isEmpty(), "nothing is sent before the confirm");

        console("xh report confirm");
        awaitConsole("Report sent: https://paste.pcx.sh/abc");

        assertEquals(1, reports.size());
        assertFalse(reports.get(0).contains("hunter2"));
        assertTrue(reports.get(0).contains("\"notes\":\"after a reload\""));

        console("xh report confirm");
        awaitConsole("No report is waiting");
        assertEquals(1, reports.size(), "a confirm sends once");
    }

    @Test
    void anUnreachableServiceIsSaidAndChangesNothing() throws IOException {
        // Nothing listens on port 1: the service is down or blocked.
        System.setProperty(XHomesPlugin.SERVICE_URL_PROPERTY, "http://127.0.0.1:1");
        restartWithConfig(config -> config);
        consoleLines();

        console("xh changelog");
        awaitConsole("The PCX service could not be reached");
        console("xh language download de");
        awaitConsole("could not be downloaded");
        console("xh report");
        awaitConsole("report confirm");
        console("xh report confirm");
        awaitConsole("The report could not be sent");

        assertTrue(plugin.isEnabled());
        assertFalse(Files.exists(plugin.getDataFolder().toPath().resolve("messages_de.yml")));
        PlayerMock alice = server.addPlayer("Alice");
        alice.performCommand("xh set base");
        awaitSaved();
        assertEquals(1, plugin.data().homes(alice.getUniqueId()).size(), "homes work as before");
    }

    @Test
    void aSwitchedOffCommandSaysWhichSwitchAndIsLeftOutOfHelp() throws IOException {
        restartWithConfig(config -> config.replace("  reports: true", "  reports: false")
                .replace("  languages: true", "  languages: false"));
        consoleLines();
        console("xh report");
        console("xh language download de");
        assertEquals(List.of(
                "This needs the PCX service, which is switched off in config.yml (service.reports).",
                "This needs the PCX service, which is switched off in config.yml (service.languages)."),
                consoleLines());
        assertTrue(reports.isEmpty());

        console("xh help");
        String help = String.join("\n", consoleLines());
        assertFalse(help.contains("report"), help);
        assertFalse(help.contains("language"), help);
        assertTrue(help.contains("changelog"), help);
        List<String> completions = new XHomesCommand(plugin).complete(server.getConsoleSender(), new String[] {""});
        assertFalse(completions.contains("report"), completions.toString());
        assertFalse(completions.contains("language"), completions.toString());
    }

    @Test
    void withTheServiceOffTheCommandsNameTheMasterSwitch() throws IOException {
        restartWithConfig(config -> config.replace("  enabled: true\n  # Tell admins", "  enabled: false\n  # Tell admins"));
        consoleLines();
        console("xh changelog");
        assertEquals(List.of("This needs the PCX service, which is switched off in config.yml (service.enabled)."),
                consoleLines());
    }

    @Test
    void withoutPermissionASwitchedOffCommandStillSaysNoPermission() throws IOException {
        restartWithConfig(config -> config.replace("  reports: true", "  reports: false"));
        PlayerMock bob = server.addPlayer("Bob");
        bob.performCommand("xh report");
        assertEquals("§cYou don't have permission to do that.", bob.nextMessage());
    }
}
