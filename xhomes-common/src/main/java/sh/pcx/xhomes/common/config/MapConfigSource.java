package sh.pcx.xhomes.common.config;

import java.util.Map;

/**
 * A {@link ConfigSource} over nested maps, as produced by a YAML parser. Exists so the
 * settings model can be read (and tested) without any server API.
 */
public final class MapConfigSource implements ConfigSource {

    private final Map<?, ?> root;

    public MapConfigSource(Map<?, ?> root) {
        this.root = root == null ? Map.of() : root;
    }

    @Override
    public Object get(String path) {
        Object current = root;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(part);
            if (current == null) {
                return null;
            }
        }
        return current;
    }
}
