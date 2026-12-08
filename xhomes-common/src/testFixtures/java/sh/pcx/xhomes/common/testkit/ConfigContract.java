package sh.pcx.xhomes.common.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import sh.pcx.xhomes.common.config.ConfigMigration;
import sh.pcx.xhomes.common.config.ConfigMigrations;
import sh.pcx.xhomes.common.config.ConfigReader;
import sh.pcx.xhomes.common.config.ConfigSource;
import sh.pcx.xhomes.common.config.MapConfigSource;

/**
 * Test kit: what every config file and the code that reads it must agree on. A plugin extends it
 * once per config file (the backend's config.yml, the proxy's) with the parsed bundled file and
 * the call that reads its settings.
 *
 * <p>The contract: the bundled file reads without a problem; every key in it is read by the code
 * (a key nobody reads is a setting that does nothing); every key the code reads is in it (a
 * setting admins cannot find); a wrong value at any key, of any type, is reported and does not
 * throw, so one typo never takes the plugin down; an empty file gives the defaults without a
 * problem; the migration steps chain from the first layout to the current version, which the
 * bundled file declares.
 *
 * <p>A key counts as read when the code asked for it or for a section above it (a section read as
 * a whole, such as a map of JDBC properties). Keys read by other code than the settings reader
 * go in {@link #readElsewhere()}; keys read on purpose without a line in the file (hidden
 * switches) in {@link #absentOnPurpose()}. Keys read only when another setting is switched on
 * (the database details once storage is enabled) are found through {@link #variants}.
 */
public abstract class ConfigContract {

    /** The bundled file, parsed: nested maps, lists and scalars. */
    protected abstract Map<?, ?> bundled() throws Exception;

    /** Reads the settings from {@code reader} the way the plugin does. */
    protected abstract void read(ConfigReader reader);

    /** The migration steps of this file. */
    protected abstract List<ConfigMigration> migrations();

    /** The layout version this build writes. */
    protected abstract int currentVersion();

    /** Keys in the file that other code reads (the layout version, by the migrations). */
    protected Set<String> readElsewhere() {
        return Set.of(ConfigMigrations.VERSION_KEY);
    }

    /** Keys the code reads that the bundled file leaves out on purpose. */
    protected Set<String> absentOnPurpose() {
        return Set.of();
    }

    /**
     * The bundled file and the variants of it that switch on what the bundled values leave off,
     * so that keys read only then count as read: for example the bundled file with
     * {@code storage.type} set to {@code mysql} through {@link #with}.
     */
    protected List<Map<?, ?>> variants(Map<?, ?> bundled) {
        return List.of(bundled);
    }

    /** A source that remembers every path asked for. */
    protected static final class RecordingSource implements ConfigSource {
        private final ConfigSource source;
        final Set<String> asked = new LinkedHashSet<>();

        RecordingSource(ConfigSource source) {
            this.source = source;
        }

        @Override
        public Object get(String path) {
            asked.add(path);
            return source.get(path);
        }
    }

    /** Reads {@code file} and returns the problems reported. */
    protected List<String> problems(Map<?, ?> file) {
        ConfigReader reader = new ConfigReader(new MapConfigSource(file));
        read(reader);
        return reader.problems();
    }

    /** Every leaf of {@code map} (a scalar, a list or an empty section) by its dotted path. */
    protected static Map<String, Object> leaves(Map<?, ?> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        collect("", map, out);
        return out;
    }

    private static void collect(String prefix, Map<?, ?> map, Map<String, Object> out) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String path = prefix + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> child && !child.isEmpty()) {
                collect(path + ".", child, out);
            } else {
                out.put(path, entry.getValue());
            }
        }
    }

    /** A deep copy of {@code map} with {@code path} set to {@code value}. */
    protected static Map<String, Object> with(Map<?, ?> map, String path, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        int dot = path.indexOf('.');
        String head = dot < 0 ? path : path.substring(0, dot);
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            Object v = entry.getValue();
            if (key.equals(head)) {
                v = dot < 0 ? value : with((Map<?, ?>) v, path.substring(dot + 1), value);
            }
            copy.put(key, v);
        }
        return copy;
    }

    private static boolean readOrUnder(String path, Set<String> asked) {
        for (String prefix = path; ; prefix = prefix.substring(0, prefix.lastIndexOf('.'))) {
            if (asked.contains(prefix)) {
                return true;
            }
            if (prefix.indexOf('.') < 0) {
                return false;
            }
        }
    }

    private Set<String> asked() throws Exception {
        Set<String> asked = new LinkedHashSet<>();
        for (Map<?, ?> variant : variants(bundled())) {
            RecordingSource source = new RecordingSource(new MapConfigSource(variant));
            read(new ConfigReader(source));
            asked.addAll(source.asked);
        }
        return asked;
    }

    @Test
    public void theBundledFileReadsWithoutProblems() throws Exception {
        for (Map<?, ?> variant : variants(bundled())) {
            assertEquals(List.of(), problems(variant));
        }
    }

    @Test
    public void everyKeyInTheBundledFileIsReadByTheCode() throws Exception {
        Set<String> asked = asked();
        Set<String> unread = new TreeSet<>();
        for (String path : leaves(bundled()).keySet()) {
            if (!readElsewhere().contains(path) && !readOrUnder(path, asked)) {
                unread.add(path);
            }
        }
        assertEquals(Set.of(), unread, "keys in the bundled file that no code reads");
    }

    @Test
    public void everyKeyTheCodeReadsIsInTheBundledFile() throws Exception {
        MapConfigSource file = new MapConfigSource(bundled());
        Set<String> missing = new TreeSet<>();
        for (String path : asked()) {
            if (file.get(path) == null && !absentOnPurpose().contains(path)) {
                missing.add(path);
            }
        }
        assertEquals(Set.of(), missing, "keys the code reads that the bundled file lacks");
    }

    @Test
    public void aWrongValueAtAnyKeyIsReportedAndNeverThrows() throws Exception {
        Map<?, ?> file = bundled();
        List<String> silent = new ArrayList<>();
        for (String path : leaves(file).keySet()) {
            if (readElsewhere().contains(path)) {
                continue;
            }
            boolean reported = false;
            for (Map<?, ?> variant : variants(file)) {
                try {
                    reported |= !problems(with(variant, path, Map.of("not", List.of("a", "value")))).isEmpty();
                } catch (RuntimeException e) {
                    fail(path + ": a wrong value threw " + e, e);
                    return;
                }
            }
            if (!reported) {
                silent.add(path);
            }
        }
        assertEquals(List.of(), silent, "keys where a wrong value is taken without a report");
    }

    @Test
    public void anEmptyFileGivesTheDefaultsWithoutProblems() {
        assertEquals(List.of(), problems(Map.of()));
    }

    @Test
    public void theMigrationsChainToTheCurrentVersionTheBundledFileDeclares() throws Exception {
        ConfigMigrations.verifyChain(migrations(), currentVersion());
        Object declared = new MapConfigSource(bundled()).get(ConfigMigrations.VERSION_KEY);
        assertFalse(declared == null, "the bundled file has no " + ConfigMigrations.VERSION_KEY);
        assertEquals(String.valueOf(currentVersion()), String.valueOf(declared));
    }
}
