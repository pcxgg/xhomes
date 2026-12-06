package sh.pcx.xhomes.common.config;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts values into the bundled config.yml text. A migrated file is written as the bundled
 * template with the admin's values filled in, rather than as a dumped YAML tree, so every
 * comment of the current layout survives a migration.
 *
 * <p>Understands the subset of YAML the bundled templates use: nested {@code key: value}
 * sections indented with spaces, block or flow lists, comments on their own lines. A comment
 * after a replaced value is dropped. Stateless; any thread.
 */
public final class ConfigTemplate {

    private static final Pattern KEY_LINE =
            Pattern.compile("^( *)([A-Za-z0-9_.-]+|\"[^\"]*\"|'[^']*'):(?: (.*))?$");

    private ConfigTemplate() {
    }

    /** Every key path of {@code template}, sections included, in file order. */
    public static Set<String> paths(String template) {
        Set<String> out = new LinkedHashSet<>();
        scan(template, (path, line) -> out.add(path));
        return out;
    }

    /**
     * The leaf values of {@code tree} keyed by dotted path, descending into a section only
     * where the template has keys below it. A section the template keeps whole (such as
     * {@code properties: {}}) stays one map value.
     */
    public static Map<String, Object> leaves(Map<String, Object> tree, String template) {
        Set<String> paths = paths(template);
        Map<String, Object> out = new LinkedHashMap<>();
        flatten("", tree, paths, out);
        return out;
    }

    private static void flatten(String prefix, Map<?, ?> section, Set<String> paths, Map<String, Object> out) {
        for (Map.Entry<?, ?> entry : section.entrySet()) {
            String path = prefix + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> map && hasChildren(paths, path)) {
                flatten(path + ".", map, paths, out);
            } else {
                out.put(path, value);
            }
        }
    }

    private static boolean hasChildren(Set<String> paths, String path) {
        String prefix = path + ".";
        for (String candidate : paths) {
            if (candidate.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns {@code template} with the value of every dotted path in {@code values} replaced.
     *
     * @param unplaced receives the paths of {@code values} that the template does not contain
     */
    public static String fill(String template, Map<String, Object> values, List<String> unplaced) {
        Map<String, Object> remaining = new LinkedHashMap<>(values);
        String[] lines = template.split("\n", -1);
        StringBuilder out = new StringBuilder(template.length() + 64);
        Deque<Integer> indents = new ArrayDeque<>();
        Deque<String> keys = new ArrayDeque<>();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher matcher = keyLine(line);
            if (matcher == null) {
                append(out, line, i, lines.length);
                continue;
            }
            int indent = matcher.group(1).length();
            while (!indents.isEmpty() && indents.peek() >= indent) {
                indents.pop();
                keys.pop();
            }
            String key = unquote(matcher.group(2));
            String path = join(keys, key);
            String rest = matcher.group(3) == null ? "" : matcher.group(3).strip();

            if (remaining.containsKey(path)) {
                Object value = remaining.remove(path);
                append(out, matcher.group(1) + matcher.group(2) + ": " + render(value), i, lines.length);
                if (rest.isEmpty() || rest.startsWith("#")) {
                    // Skip the block list (or nested lines) that belonged to the old value.
                    while (i + 1 < lines.length && isChildOrListItem(lines[i + 1], indent)) {
                        i++;
                    }
                }
                continue;
            }
            append(out, line, i, lines.length);
            if (rest.isEmpty() || rest.startsWith("#")) {
                indents.push(indent);
                keys.push(key);
            }
        }
        unplaced.addAll(remaining.keySet());
        return out.toString();
    }

    private static void scan(String template, BiConsumer<String, String> visitor) {
        Deque<Integer> indents = new ArrayDeque<>();
        Deque<String> keys = new ArrayDeque<>();
        for (String line : template.split("\n", -1)) {
            Matcher matcher = keyLine(line);
            if (matcher == null) {
                continue;
            }
            int indent = matcher.group(1).length();
            while (!indents.isEmpty() && indents.peek() >= indent) {
                indents.pop();
                keys.pop();
            }
            String key = unquote(matcher.group(2));
            visitor.accept(join(keys, key), line);
            String rest = matcher.group(3) == null ? "" : matcher.group(3).strip();
            if (rest.isEmpty() || rest.startsWith("#")) {
                indents.push(indent);
                keys.push(key);
            }
        }
    }

    private static Matcher keyLine(String line) {
        String stripped = line.strip();
        if (stripped.isEmpty() || stripped.startsWith("#") || stripped.startsWith("-")) {
            return null;
        }
        Matcher matcher = KEY_LINE.matcher(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
        return matcher.matches() ? matcher : null;
    }

    private static String join(Deque<String> keys, String key) {
        if (keys.isEmpty()) {
            return key;
        }
        List<String> parts = new ArrayList<>(keys);
        Collections.reverse(parts);
        return String.join(".", parts) + "." + key;
    }

    private static boolean isChildOrListItem(String line, int keyIndent) {
        String stripped = line.strip();
        if (stripped.isEmpty() || stripped.startsWith("#")) {
            return false;
        }
        int indent = line.length() - line.stripLeading().length();
        return indent > keyIndent || (indent == keyIndent && stripped.startsWith("-"));
    }

    private static String unquote(String key) {
        if (key.length() >= 2 && (key.startsWith("\"") && key.endsWith("\"")
                || key.startsWith("'") && key.endsWith("'"))) {
            return key.substring(1, key.length() - 1);
        }
        return key;
    }

    private static void append(StringBuilder out, String line, int index, int count) {
        out.append(line);
        if (index < count - 1) {
            out.append('\n');
        }
    }

    /** YAML flow text for a scalar, list or map. Strings are always double-quoted. */
    static String render(Object value) {
        if (value == null) {
            return "\"\"";
        }
        if (value instanceof Boolean || value instanceof Number) {
            return String.valueOf(value);
        }
        if (value instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object element : list) {
                parts.add(render(element));
            }
            return "[" + String.join(", ", parts) + "]";
        }
        if (value instanceof Map<?, ?> map) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                parts.add(quote(String.valueOf(entry.getKey())) + ": " + render(entry.getValue()));
            }
            return "{" + String.join(", ", parts) + "}";
        }
        return quote(String.valueOf(value));
    }

    private static String quote(String text) {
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
                        out.append(String.format("\\x%02x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
