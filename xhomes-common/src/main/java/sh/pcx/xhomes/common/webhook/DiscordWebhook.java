package sh.pcx.xhomes.common.webhook;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sh.pcx.xhomes.common.config.WebhookSettings;
import sh.pcx.xhomes.common.service.PluginLog;

/**
 * Posts the plugin's events to a Discord webhook. Everything happens on one daemon thread of its
 * own: {@link #send} only queues, so a slow, failing or rate-limited Discord can never hold up
 * the game or the database. Failures are logged once and the message is dropped; nothing is
 * retried except one wait on Discord's own rate limit.
 *
 * <p>Placeholder values are escaped for Discord markdown, and the message is posted with
 * mentions switched off, so a player name can neither format the message nor ping anyone.
 */
public final class DiscordWebhook implements AutoCloseable {

    /** Messages waiting to be sent; more than this are dropped. */
    static final int QUEUE_SIZE = 100;
    private static final int TITLE_LIMIT = 256;
    private static final int DESCRIPTION_LIMIT = 4096;
    private static final long MAX_RATE_LIMIT_WAIT_MS = 10_000;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z_]+)}");
    private static final Pattern RETRY_AFTER = Pattern.compile("\"retry_after\"\\s*:\\s*([0-9.]+)");

    private final PluginLog log;
    private final HttpClient http;
    private final ThreadPoolExecutor executor;
    private volatile String lastLoggedFailure;

    public DiscordWebhook(PluginLog log) {
        this.log = log;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_SIZE), runnable -> {
                    Thread thread = new Thread(runnable, "XHomes-webhook");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * Queues the message for {@code event} if the settings send it. Any thread; never blocks
     * and never throws.
     *
     * @param placeholders values for the {@code {name}} placeholders in the templates
     */
    public void send(WebhookSettings settings, WebhookSettings.Event event, Map<String, String> placeholders) {
        if (settings == null || !settings.sends(event)) {
            return;
        }
        String body = body(settings, settings.events().get(event), placeholders);
        String url = settings.url();
        try {
            executor.execute(() -> post(url, body, event));
        } catch (RejectedExecutionException e) {
            log.debug("Dropped the " + event.key() + " webhook: " + (executor.isShutdown() ? "shutting down"
                    : QUEUE_SIZE + " messages are already waiting"));
        }
    }

    /** The JSON Discord expects. Visible for tests. */
    static String body(WebhookSettings settings, WebhookSettings.Template template, Map<String, String> values) {
        StringBuilder json = new StringBuilder(256).append('{');
        if (!settings.username().isEmpty()) {
            json.append("\"username\":").append(quote(limit(settings.username(), 80))).append(',');
        }
        if (!settings.avatarUrl().isEmpty()) {
            json.append("\"avatar_url\":").append(quote(settings.avatarUrl())).append(',');
        }
        json.append("\"allowed_mentions\":{\"parse\":[]},\"embeds\":[{")
                .append("\"title\":").append(quote(limit(fill(template.title(), values), TITLE_LIMIT)))
                .append(",\"description\":").append(quote(limit(fill(template.description(), values),
                        DESCRIPTION_LIMIT)))
                .append(",\"color\":").append(template.color())
                .append("}]}");
        return json.toString();
    }

    /** Replaces {@code {name}} with the escaped value; unknown placeholders stay as written. */
    static String fill(String template, Map<String, String> values) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            matcher.appendReplacement(out, Matcher.quoteReplacement(value == null ? matcher.group()
                    : escapeMarkdown(value)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** Backslash-escapes Discord markdown and strips line breaks from a value. */
    static String escapeMarkdown(String value) {
        StringBuilder out = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\n' || c == '\r') {
                out.append(' ');
                continue;
            }
            if ("\\*_~`|>[]()#-<@:".indexOf(c) >= 0) {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String limit(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    /** A JSON string literal. Visible for tests. */
    static String quote(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** Webhook thread. */
    private void post(String url, String body, WebhookSettings.Event event) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "XHomes-Webhook")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429) {
                long wait = retryAfterMs(response.body());
                if (wait <= MAX_RATE_LIMIT_WAIT_MS) {
                    Thread.sleep(wait);
                    response = http.send(request, HttpResponse.BodyHandlers.ofString());
                }
            }
            if (response.statusCode() / 100 != 2) {
                failed("Discord answered the " + event.key() + " webhook with HTTP " + response.statusCode()
                        + "; check webhooks.url in config.yml");
                return;
            }
            lastLoggedFailure = null;
            log.debug("Sent the " + event.key() + " webhook");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            failed("Could not send the " + event.key() + " webhook (the message is dropped): " + e);
        }
    }

    /** Discord's {@code retry_after} (seconds) in milliseconds; 1 s when it cannot be read. */
    static long retryAfterMs(String body) {
        Matcher matcher = RETRY_AFTER.matcher(body == null ? "" : body);
        if (!matcher.find()) {
            return 1000;
        }
        try {
            return (long) Math.ceil(Double.parseDouble(matcher.group(1)) * 1000);
        } catch (NumberFormatException e) {
            return 1000;
        }
    }

    /** Warns once per distinct problem; repeats go to debug. */
    private void failed(String message) {
        if (message.equals(lastLoggedFailure)) {
            log.debug(message);
            return;
        }
        lastLoggedFailure = message;
        log.warn(message);
    }

    /** Sends what is queued for up to {@code waitMs}, then drops the rest and stops the HTTP client. */
    public void close(long waitMs) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(waitMs, TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            http.shutdownNow();
        }
    }

    /** The HTTP client. Visible for tests. */
    HttpClient client() {
        return http;
    }

    @Override
    public void close() {
        close(2000);
    }
}
