package sh.pcx.xhomes.common.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A mutable copy of a parsed config file, addressed by dotted paths. What a
 * {@link ConfigMigration} step edits: it exists so steps can say "move a.b to c" without
 * walking nested maps themselves.
 *
 * <p>Not thread-safe; used by the one thread that migrates the file.
 */
public final class ConfigTree {

    private final Map<String, Object> root;

    /** A deep copy of {@code parsed}; the original is never changed. */
    public ConfigTree(Map<?, ?> parsed) {
        this.root = copy(parsed);
    }

    /** The value at {@code path}, null when absent; sections come back as maps. */
    public Object get(String path) {
        return new MapConfigSource(root).get(path);
    }

    public boolean has(String path) {
        return get(path) != null;
    }

    /** Sets {@code path}, creating the sections on the way. A null value removes it. */
    public void set(String path, Object value) {
        if (value == null) {
            remove(path);
            return;
        }
        String[] parts = path.split("\\.");
        Map<String, Object> section = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object child = section.get(parts[i]);
            if (!(child instanceof Map)) {
                Map<String, Object> created = new LinkedHashMap<>();
                section.put(parts[i], created);
                section = created;
            } else {
                section = asSection(child);
            }
        }
        section.put(parts[parts.length - 1], value instanceof Map<?, ?> map ? copy(map) : value);
    }

    /** Removes {@code path} and returns what was there, null when absent. */
    public Object remove(String path) {
        int dot = path.lastIndexOf('.');
        Object parent = dot < 0 ? root : get(path.substring(0, dot));
        if (!(parent instanceof Map)) {
            return null;
        }
        return asSection(parent).remove(path.substring(dot + 1));
    }

    /**
     * Moves the value at {@code from} to {@code to}; a no-op when {@code from} is absent. An
     * existing value at {@code to} is replaced.
     *
     * @return whether anything moved
     */
    public boolean move(String from, String to) {
        Object value = remove(from);
        if (value == null) {
            return false;
        }
        set(to, value);
        return true;
    }

    /** The whole tree as nested maps (a live view; callers must not keep it). */
    public Map<String, Object> asMap() {
        return root;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asSection(Object value) {
        return (Map<String, Object>) value;
    }

    private static Map<String, Object> copy(Map<?, ?> source) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (source == null) {
            return out;
        }
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            out.put(String.valueOf(entry.getKey()), copyValue(entry.getValue()));
        }
        return out;
    }

    private static Object copyValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return copy(map);
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object element : list) {
                out.add(copyValue(element));
            }
            return out;
        }
        return value;
    }
}
