package sh.pcx.xhomes.common.update;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sh.pcx.xhomes.common.service.PluginLog;

/**
 * Tells the server owner when a newer release exists. Reads {@code versions.json} from the
 * repository's default branch on GitHub:
 *
 * <pre>
 * {
 *   "latest": "1.1.0",
 *   "latest_url": "https://github.com/pcxgg/xhomes/releases/tag/v1.1.0",
 *   "latest_notes": "One line about what changed"
 * }
 * </pre>
 *
 * <p>Advisory only: it never downloads anything. A failed check (offline server, GitHub down,
 * a broken file) is only noted in the debug log, because it changes nothing for the server.
 * {@link #check} blocks on the network, so call it off the game threads; the result is then
 * readable from any thread. One HTTP client serves every check; {@link #close} releases it on
 * disable.
 */
public final class UpdateChecker implements AutoCloseable {

    /** Where the release manifest lives: {@code versions.json} on the default branch. */
    public static final String MANIFEST_URL = "https://raw.githubusercontent.com/pcxgg/xhomes/main/versions.json";

    private static final Pattern FIELD = Pattern.compile("\"([a-z_]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /**
     * What the manifest says, compared with the running version.
     *
     * @param running         the version of this jar
     * @param latest          the newest release
     * @param url             where to get it, null when the manifest has none
     * @param notes           one line about the release, null when the manifest has none
     * @param updateAvailable {@code latest} is newer than {@code running}
     */
    public record Result(String running, String latest, String url, String notes, boolean updateAvailable) {
    }

    private final PluginLog log;
    private final String manifestUrl;
    private final String running;
    private final AtomicReference<Result> result = new AtomicReference<>();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * @param manifestUrl usually {@link #MANIFEST_URL}; tests point it at a local server
     * @param running     the version of this jar
     */
    public UpdateChecker(PluginLog log, String manifestUrl, String running) {
        this.log = log;
        this.manifestUrl = manifestUrl;
        this.running = running;
    }

    /**
     * Fetches the manifest and remembers the result. Blocks for up to about 15 seconds; never
     * throws. Off the game threads.
     *
     * @return the result, empty when the check failed
     */
    public Optional<Result> check() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(manifestUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "XHomes-UpdateChecker/" + running)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.debug("Update check: " + manifestUrl + " answered HTTP " + response.statusCode());
                return Optional.empty();
            }
            Optional<Result> parsed = parse(response.body(), running);
            if (parsed.isEmpty()) {
                log.debug("Update check: " + manifestUrl + " has no \"latest\" version");
                return Optional.empty();
            }
            result.set(parsed.get());
            return parsed;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            log.debug("Update check failed: " + e);
            return Optional.empty();
        }
    }

    /**
     * Stops the HTTP client, aborting a check still waiting for GitHub (it then returns empty).
     * Call on disable; any thread.
     */
    @Override
    public void close() {
        http.shutdownNow();
    }

    /** The shared client. Visible for tests. */
    HttpClient client() {
        return http;
    }

    /** The last successful check, if any. Any thread. */
    public Optional<Result> result() {
        return Optional.ofNullable(result.get());
    }

    /** The newer release, if the last check found one. Any thread. */
    public Optional<Result> update() {
        return result().filter(Result::updateAvailable);
    }

    /** Reads the manifest. Visible for tests. */
    static Optional<Result> parse(String json, String running) {
        String latest = null;
        String url = null;
        String notes = null;
        Matcher matcher = FIELD.matcher(json == null ? "" : json);
        while (matcher.find()) {
            String value = unescape(matcher.group(2));
            switch (matcher.group(1)) {
                case "latest" -> latest = value.trim();
                case "latest_url" -> url = value.isBlank() ? null : value.trim();
                case "latest_notes" -> notes = value.isBlank() ? null : value.trim();
                default -> {
                    // Other keys are for other tools.
                }
            }
        }
        if (latest == null || latest.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Result(running, latest, url, notes, compareVersions(running, latest) < 0));
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) {
                out.append(c);
                continue;
            }
            char next = text.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'u' -> {
                    if (i + 4 < text.length()) {
                        try {
                            out.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            out.append("\\u");
                        }
                    } else {
                        out.append("\\u");
                    }
                }
                default -> out.append(next);
            }
        }
        return out.toString();
    }

    /**
     * Compares dotted versions: numeric parts as numbers, a missing part as zero, anything else
     * as text. A version with a suffix ({@code 1.1.0-beta}) sorts before the plain one.
     */
    static int compareVersions(String a, String b) {
        if (Objects.equals(a, b)) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        String[] aRelease = a.split("-", 2);
        String[] bRelease = b.split("-", 2);
        String[] ap = aRelease[0].split("\\.");
        String[] bp = bRelease[0].split("\\.");
        for (int i = 0; i < Math.max(ap.length, bp.length); i++) {
            String ai = i < ap.length ? ap[i] : "0";
            String bi = i < bp.length ? bp[i] : "0";
            int cmp;
            try {
                cmp = Long.compare(Long.parseLong(ai), Long.parseLong(bi));
            } catch (NumberFormatException e) {
                cmp = ai.compareTo(bi);
            }
            if (cmp != 0) {
                return cmp;
            }
        }
        boolean aPre = aRelease.length > 1;
        boolean bPre = bRelease.length > 1;
        if (aPre != bPre) {
            return aPre ? -1 : 1;
        }
        return aPre ? aRelease[1].compareTo(bRelease[1]) : 0;
    }
}
