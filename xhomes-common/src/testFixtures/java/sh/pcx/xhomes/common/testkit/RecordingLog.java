package sh.pcx.xhomes.common.testkit;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import sh.pcx.xhomes.common.service.PluginLog;

/**
 * Test kit: a {@link PluginLog} that keeps every line as {@code "INFO ..."}, {@code "WARN ..."},
 * {@code "ERROR ..."} or {@code "DEBUG ..."}.
 */
public final class RecordingLog implements PluginLog {

    public final List<String> lines = new CopyOnWriteArrayList<>();

    @Override
    public void info(String message) {
        lines.add("INFO " + message);
    }

    @Override
    public void warn(String message) {
        lines.add("WARN " + message);
    }

    @Override
    public void error(String message, Throwable error) {
        lines.add("ERROR " + message + (error == null ? "" : " (" + error + ")"));
    }

    @Override
    public void debug(String message) {
        lines.add("DEBUG " + message);
    }

    /** Whether a line starts with {@code start}. */
    public boolean has(String start) {
        return lines.stream().anyMatch(line -> line.startsWith(start));
    }

    public long count(String start) {
        return lines.stream().filter(line -> line.startsWith(start)).count();
    }

    @Override
    public String toString() {
        return String.join("\n", lines);
    }
}
