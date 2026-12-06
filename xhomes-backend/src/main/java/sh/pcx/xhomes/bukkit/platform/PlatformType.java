package sh.pcx.xhomes.bukkit.platform;

import java.util.Locale;

/** The server software the plugin runs on, detected once at startup. */
public enum PlatformType {
    /** Spigot (or a fork without Paper's API): Bukkit scheduler, shaded Adventure. */
    SPIGOT("Spigot", "sh.pcx.xhomes.bukkit.spigot.SpigotPlatformFactory"),
    /** Paper or a Paper fork: Paper schedulers, native Adventure. */
    PAPER("Paper", "sh.pcx.xhomes.bukkit.paper.PaperPlatformFactory"),
    /** Folia: like Paper, and every world/entity access must run on the owning region. */
    FOLIA("Folia", "sh.pcx.xhomes.bukkit.paper.PaperPlatformFactory");

    /** System property that forces a platform; for tests and for troubleshooting. */
    public static final String OVERRIDE_PROPERTY = "xhomes.platform";

    private static final String FOLIA_MARKER = "io.papermc.paper.threadedregions.RegionizedServer";
    private static final String[] PAPER_MARKERS = {
        // Region/entity schedulers (Paper 1.20+), used on Paper as well as on Folia.
        "io.papermc.paper.threadedregions.scheduler.EntityScheduler",
        // Native Adventure and MiniMessage.
        "net.kyori.adventure.text.minimessage.MiniMessage",
        "com.destroystokyo.paper.event.server.AsyncTabCompleteEvent",
    };

    private final String displayName;
    private final String factoryClass;

    PlatformType(String displayName, String factoryClass) {
        this.displayName = displayName;
        this.factoryClass = factoryClass;
    }

    public String displayName() {
        return displayName;
    }

    /** The {@link PlatformFactory} implementation for this platform; loaded by name. */
    String factoryClass() {
        return factoryClass;
    }

    public boolean isFolia() {
        return this == FOLIA;
    }

    /** Detects the platform by the classes the server provides. */
    public static PlatformType detect() {
        String forced = System.getProperty(OVERRIDE_PROPERTY);
        if (forced != null && !forced.isBlank()) {
            return valueOf(forced.trim().toUpperCase(Locale.ROOT));
        }
        return detect(PlatformType::classExists);
    }

    /** @param present answers whether a fully qualified class name exists */
    static PlatformType detect(java.util.function.Predicate<String> present) {
        if (present.test(FOLIA_MARKER)) {
            return FOLIA;
        }
        for (String marker : PAPER_MARKERS) {
            if (!present.test(marker)) {
                return SPIGOT;
            }
        }
        return PAPER;
    }

    private static boolean classExists(String name) {
        try {
            Class.forName(name, false, PlatformType.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }
}
