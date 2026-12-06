package sh.pcx.xhomes.bukkit.paper;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which tab completions the Paper listener answers, and with which arguments. */
class AsyncCompletionTest {

    private static final String NAMESPACE = "XHomes".toLowerCase(java.util.Locale.ROOT);
    private static final Set<String> LABELS = Set.of("xhomes", "xh");

    // TEMPLATE-SAMPLE: "seen" (the sample feature's subcommand) is only example input here; any
    // subcommand name will do.

    @Test
    void splitsArgumentsAfterTheLabel() {
        assertArrayEquals(new String[] {"seen", "Al"}, AsyncCompletion.arguments("/xh seen Al", LABELS, NAMESPACE));
    }

    @Test
    void keepsTheEmptyWordBeingTyped() {
        assertArrayEquals(new String[] {"seen", ""}, AsyncCompletion.arguments("/xhomes seen ", LABELS, NAMESPACE));
        assertArrayEquals(new String[] {""}, AsyncCompletion.arguments("/xh ", LABELS, NAMESPACE));
    }

    @Test
    void acceptsTheNamespacedLabel() {
        assertArrayEquals(new String[] {"li"}, AsyncCompletion.arguments("/" + NAMESPACE + ":xh li", LABELS, NAMESPACE));
        assertNull(AsyncCompletion.arguments("/other:xh li", LABELS, NAMESPACE));
    }

    @Test
    void ignoresOtherCommandsAndBareLabels() {
        assertNull(AsyncCompletion.arguments("/kick Alice", LABELS, NAMESPACE));
        assertNull(AsyncCompletion.arguments("/xh", LABELS, NAMESPACE));
    }
}
