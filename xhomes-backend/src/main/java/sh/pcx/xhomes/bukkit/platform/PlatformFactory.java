package sh.pcx.xhomes.bukkit.platform;

import org.bukkit.plugin.Plugin;

/**
 * Implemented once per platform source set (paper, spigot) and loaded by class name, so the
 * shared code never links against a platform-specific class.
 */
public interface PlatformFactory {

    Platform create(Plugin plugin, PlatformType type);
}
