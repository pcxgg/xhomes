package sh.pcx.xhomes.bukkit.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import sh.pcx.xhomes.common.config.ConfigSource;

/**
 * A {@link ConfigSource} over a Bukkit configuration, so the common settings model can read
 * Bukkit YAML. Sections come back as maps. Read it from the thread that loaded the file.
 */
public final class BukkitConfigSource implements ConfigSource {

    private final ConfigurationSection root;

    public BukkitConfigSource(ConfigurationSection root) {
        this.root = root;
    }

    @Override
    public Object get(String path) {
        return convert(root.get(path));
    }

    /** The whole file as nested maps, for the config migrations. */
    public Map<String, Object> asMap() {
        return section(root);
    }

    private static Map<String, Object> section(ConfigurationSection section) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : section.getValues(false).entrySet()) {
            map.put(entry.getKey(), convert(entry.getValue()));
        }
        return map;
    }

    private static Object convert(Object value) {
        if (value instanceof ConfigurationSection section) {
            return section(section);
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object element : list) {
                out.add(convert(element));
            }
            return out;
        }
        return value;
    }
}
