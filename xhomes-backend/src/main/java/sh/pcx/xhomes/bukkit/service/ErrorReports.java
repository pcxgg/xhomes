package sh.pcx.xhomes.bukkit.service;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import sh.pcx.xhomes.common.pcxapi.ErrorReport;
import sh.pcx.xhomes.common.pcxapi.Secrets;

/**
 * The two halves of {@code /xh report}: remembering the plugin's last error, and holding a
 * prepared report until the admin who asked for it confirms. Nothing is sent from here and
 * nothing is sent automatically; the report is written to {@value #PREVIEW_FILE} so the admin can
 * read every byte that will go out, and only {@link #take} hands it to the command that sends it.
 * Any thread.
 */
public final class ErrorReports {

    /** The prepared report as plain text, in the data folder. */
    public static final String PREVIEW_FILE = "report-preview.txt";
    /** How long a prepared report waits for its confirm. */
    public static final long CONFIRM_MS = 5 * 60 * 1000L;

    /** Facts about the server that go into a report. */
    public record Environment(String plugin, String pluginVersion, String platform, String minecraftVersion,
                              String javaVersion) {
    }

    private record Pending(ErrorReport report, long expires) {
    }

    private final Path dataFolder;
    private final LongSupplier clock;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final LastError lastError = new LastError();

    public ErrorReports(Path dataFolder, LongSupplier clock) {
        this.dataFolder = dataFolder;
        this.clock = clock;
    }

    /** The handler to add to the plugin's logger, so its errors are remembered. */
    public Handler handler() {
        return lastError;
    }

    /** The last error the plugin logged, with its stack trace; empty when there was none. */
    public String lastError() {
        return lastError.text;
    }

    /**
     * Builds a report for {@code requester} (a player's UUID or "console"), writes it to
     * {@value #PREVIEW_FILE} and keeps it for {@link #CONFIRM_MS}. Blocking file work.
     *
     * @param configText the config.yml as it is on disk; it is stripped here
     */
    public ErrorReport prepare(String requester, Environment environment, String configText, String notes)
            throws IOException {
        ErrorReport report = new ErrorReport(environment.plugin(), environment.pluginVersion(),
                environment.platform(), environment.minecraftVersion(), environment.javaVersion(), lastError(),
                Secrets.strip(configText), notes == null ? "" : notes.strip());
        Files.createDirectories(dataFolder);
        Files.writeString(dataFolder.resolve(PREVIEW_FILE), report.preview(), StandardCharsets.UTF_8);
        pending.put(requester, new Pending(report, clock.getAsLong() + CONFIRM_MS));
        return report;
    }

    /** The report {@code requester} prepared, if it has not expired; it is removed either way. */
    public Optional<ErrorReport> take(String requester) {
        Pending waiting = pending.remove(requester);
        if (waiting == null || clock.getAsLong() > waiting.expires()) {
            return Optional.empty();
        }
        return Optional.of(waiting.report());
    }

    /** Remembers the newest SEVERE record, or WARNING with an exception, as text. */
    private static final class LastError extends Handler {

        private volatile String text = "";

        @Override
        public void publish(LogRecord record) {
            if (record == null || (record.getLevel().intValue() < Level.SEVERE.intValue()
                    && (record.getThrown() == null || record.getLevel().intValue() < Level.WARNING.intValue()))) {
                return;
            }
            StringWriter out = new StringWriter();
            out.append(Instant.ofEpochMilli(record.getMillis()).toString()).append(' ')
                    .append(record.getLevel().getName()).append(": ")
                    .append(record.getMessage() == null ? "" : record.getMessage()).append('\n');
            if (record.getThrown() != null) {
                record.getThrown().printStackTrace(new PrintWriter(out));
            }
            text = out.toString();
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
