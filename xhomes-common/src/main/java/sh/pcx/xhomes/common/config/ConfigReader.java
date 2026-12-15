package sh.pcx.xhomes.common.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import sh.pcx.xhomes.common.time.DurationParser;

/**
 * Typed, validating access to a {@link ConfigSource}. A bad value never throws: it is replaced
 * by the default and reported once through {@link #problems()}, so one typo in config.yml can
 * never take the plugin down. Settings records read themselves through this class only.
 *
 * <p>Not thread-safe; a reader is used by one thread while settings are built, then dropped.
 */
public final class ConfigReader {

    private final ConfigSource source;
    private final List<String> problems = new ArrayList<>();

    public ConfigReader(ConfigSource source) {
        this.source = source;
    }

    /** Human-readable descriptions of every value that was rejected, in read order. */
    public List<String> problems() {
        return problems;
    }

    /** Reports a value a settings record rejected after reading it. */
    public void problem(String message) {
        problems.add(message);
    }

    public boolean has(String path) {
        return source.get(path) != null;
    }

    public String string(String path, String def) {
        Object value = source.get(path);
        if (value == null) {
            return def;
        }
        if (value instanceof Map || value instanceof List) {
            problems.add(path + ": expected text, using '" + def + "'");
            return def;
        }
        return String.valueOf(value);
    }

    /**
     * One of {@code allowed}, compared in lower case; anything else is reported and replaced
     * by {@code def}.
     *
     * @return the value in lower case
     */
    public String choice(String path, String def, Collection<String> allowed) {
        String value = string(path, def).trim().toLowerCase(Locale.ROOT);
        if (!allowed.contains(value)) {
            problems.add(path + ": '" + value + "' is not one of " + String.join(", ", allowed) + ", using " + def);
            return def;
        }
        return value;
    }

    public boolean bool(String path, boolean def) {
        Object value = source.get(path);
        if (value == null) {
            return def;
        }
        Boolean parsed = parseBool(value);
        if (parsed != null) {
            return parsed;
        }
        problems.add(path + ": '" + value + "' is not true or false, using " + def);
        return def;
    }

    /**
     * A config value as {@link #bool} reads it: a YAML boolean, or the text true, yes or on
     * (false, no or off) in any case and with surrounding spaces. Migration steps that decide on
     * a boolean use this too, so they can never read a value differently from the plugin.
     *
     * @return null when {@code value} is null or not a boolean
     */
    public static Boolean parseBool(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        if (text.equals("true") || text.equals("yes") || text.equals("on")) {
            return true;
        }
        if (text.equals("false") || text.equals("no") || text.equals("off")) {
            return false;
        }
        return null;
    }

    public int integer(String path, int def, int min, int max) {
        Object value = source.get(path);
        if (value == null) {
            return def;
        }
        long number;
        if (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            number = n.longValue();
        } else {
            try {
                number = Long.parseLong(String.valueOf(value).trim());
            } catch (NumberFormatException e) {
                problems.add(path + ": '" + value + "' is not a whole number, using " + def);
                return def;
            }
        }
        if (number < min || number > max) {
            problems.add(path + ": " + number + " is outside " + min + ".." + max + ", using " + def);
            return def;
        }
        return (int) number;
    }

    /** A duration such as {@code 30s} or {@code 1d12h} (see {@link DurationParser}). */
    public Duration duration(String path, String def) {
        Object value = source.get(path);
        if (value == null) {
            return DurationParser.parse(def);
        }
        try {
            if (value instanceof Map || value instanceof List) {
                throw new IllegalArgumentException("expected text such as 30s");
            }
            return DurationParser.parse(String.valueOf(value));
        } catch (IllegalArgumentException e) {
            problems.add(path + ": " + e.getMessage() + ", using " + def);
            return DurationParser.parse(def);
        }
    }

    /** Accepts a list, or a single scalar as a one-element list. */
    public List<String> stringList(String path, List<String> def) {
        Object value = source.get(path);
        if (value == null) {
            return def;
        }
        if (value instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object element : list) {
                if (element != null && !(element instanceof Map) && !(element instanceof List)) {
                    out.add(String.valueOf(element));
                }
            }
            return out;
        }
        if (value instanceof Map) {
            problems.add(path + ": expected a list, using " + def);
            return def;
        }
        return List.of(String.valueOf(value));
    }

    /** A flat section of scalars; non-scalar entries are reported and skipped. */
    public Map<String, String> stringMap(String path) {
        Object value = source.get(path);
        Map<String, String> out = new LinkedHashMap<>();
        if (value == null) {
            return out;
        }
        if (!(value instanceof Map<?, ?> map)) {
            problems.add(path + ": expected a section of key: value pairs, ignoring it");
            return out;
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object v = entry.getValue();
            if (v == null || v instanceof Map || v instanceof List) {
                problems.add(path + "." + entry.getKey() + ": expected a single value, ignoring it");
                continue;
            }
            out.put(String.valueOf(entry.getKey()), String.valueOf(v));
        }
        return out;
    }

    /** Keys of a section, in file order; empty when absent. A non-section value is reported. */
    public List<String> keys(String path) {
        Object value = source.get(path);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            problems.add(path + ": expected a section, ignoring it");
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object key : map.keySet()) {
            out.add(String.valueOf(key));
        }
        return out;
    }
}
