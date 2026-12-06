package sh.pcx.xhomes.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The {@code debug} switch: debug lines reach the console only while it is on, and reload flips it. */
class DebugLogTest extends PluginTestSupport {

    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Handler capture = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(record.getLevel() + " " + record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void captureTheLog() {
        plugin.getLogger().addHandler(capture);
    }

    @AfterEach
    void releaseTheLog() {
        plugin.getLogger().removeHandler(capture);
    }

    private void setDebug(boolean on) throws Exception {
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        String text = Files.readString(config);
        Files.writeString(config, text.replace("debug: " + !on, "debug: " + on));
        console("xh reload");
        consoleLines();
    }

    @Test
    void debugLinesAreDroppedWhileDebugIsOff() {
        plugin.log().debug("hidden detail");
        plugin.log().info("plain line");

        assertEquals(List.of("INFO plain line"),
                logged.stream().filter(line -> line.contains("detail") || line.contains("plain line")).toList());
    }

    @Test
    void debugLinesAreLoggedAsInfoOnceDebugIsSwitchedOnAndStopWhenItIsOffAgain() throws Exception {
        setDebug(true);
        plugin.log().debug("shown detail");
        setDebug(false);
        plugin.log().debug("hidden again");

        assertEquals(List.of("INFO [debug] shown detail"),
                logged.stream().filter(line -> line.contains("detail") || line.contains("again")).toList());
    }

    @Test
    void theLogWrapperOnlyAsksTheSwitch() {
        List<String> lines = new CopyOnWriteArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        boolean[] debug = {false};
        BukkitLog log = new BukkitLog(logger, () -> debug[0]);

        log.debug("one");
        debug[0] = true;
        log.debug("two");

        assertEquals(List.of("[debug] two"), lines);
    }
}
