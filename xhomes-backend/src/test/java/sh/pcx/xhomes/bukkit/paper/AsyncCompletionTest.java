package sh.pcx.xhomes.bukkit.paper;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which tab completions the Paper listener answers, and with which arguments. */
class AsyncCompletionTest {

    private static final String NAMESPACE = "xHomes".toLowerCase(java.util.Locale.ROOT);
    private static final Set<String> LABELS = Set.of("xhomes", "xh");

    @Test
    void splitsArgumentsAfterTheLabel() {
        assertArrayEquals(new String[] {"home", "ba"}, AsyncCompletion.arguments("/xh home ba", LABELS, NAMESPACE));
    }

    @Test
    void keepsTheEmptyWordBeingTyped() {
        assertArrayEquals(new String[] {"home", ""}, AsyncCompletion.arguments("/xhomes home ", LABELS, NAMESPACE));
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
