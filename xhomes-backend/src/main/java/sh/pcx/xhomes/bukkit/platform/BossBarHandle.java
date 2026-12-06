package sh.pcx.xhomes.bukkit.platform;

import java.util.Map;

/**
 * One player's boss bar, created hidden by {@link Text#bossBar}. Call on the player's entity
 * thread.
 */
public interface BossBarHandle {

    /**
     * Shows the bar, or updates it if it is already shown.
     *
     * @param progress 0 to 1
     * @param color    PINK, BLUE, RED, GREEN, YELLOW, PURPLE or WHITE
     * @param style    SOLID, SEGMENTED_6, SEGMENTED_10, SEGMENTED_12 or SEGMENTED_20
     */
    void show(String template, Map<String, String> placeholders, float progress, String color, String style);

    /** Hides the bar; a no-op when it is not shown. */
    void hide();
}
