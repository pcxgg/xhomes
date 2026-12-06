package sh.pcx.xhomes.bukkit.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class PlatformTypeTest {

    private static final Set<String> PAPER = Set.of(
            "io.papermc.paper.threadedregions.scheduler.EntityScheduler",
            "net.kyori.adventure.text.minimessage.MiniMessage",
            "com.destroystokyo.paper.event.server.AsyncTabCompleteEvent");

    @Test
    void spigotWhenNoPaperClassesExist() {
        assertEquals(PlatformType.SPIGOT, PlatformType.detect(name -> false));
    }

    @Test
    void paperWhenAllPaperMarkersExist() {
        assertEquals(PlatformType.PAPER, PlatformType.detect(PAPER::contains));
    }

    @Test
    void foliaWinsOverPaper() {
        assertEquals(PlatformType.FOLIA, PlatformType.detect(name -> PAPER.contains(name)
                || name.equals("io.papermc.paper.threadedregions.RegionizedServer")));
        assertTrue(PlatformType.FOLIA.isFolia());
    }

    @Test
    void aForkMissingOnePaperApiIsTreatedAsSpigot() {
        // e.g. a Spigot fork that bundles Adventure but not Paper's schedulers.
        assertEquals(PlatformType.SPIGOT, PlatformType.detect(name -> name.contains("kyori")));
    }

    @Test
    void mockBukkitIsDetectedAsPaper() {
        assertEquals(PlatformType.PAPER, PlatformType.detect());
    }
}
