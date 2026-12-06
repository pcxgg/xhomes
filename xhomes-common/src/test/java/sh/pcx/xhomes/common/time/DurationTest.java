package sh.pcx.xhomes.common.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DurationTest {

    @Test
    void unitsCanBeCombinedAndSpaced() {
        assertEquals(Duration.ofHours(36), DurationParser.parse("1d12h"));
        assertEquals(Duration.ofMinutes(90), DurationParser.parse("1h 30m"));
        assertEquals(Duration.ofDays(14), DurationParser.parse("2W"));
    }

    @Test
    void aBareNumberIsSeconds() {
        assertEquals(Duration.ofSeconds(45), DurationParser.parse("45"));
    }

    @Test
    void textThatIsNotADurationIsRefusedWithAReadableMessage() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("soon"));
        assertEquals("'soon' is not a duration such as 30s, 10m or 1d12h", error.getMessage());
        assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("5x"));
        assertThrows(IllegalArgumentException.class, () -> DurationParser.parse(""));
        assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("99999999999999999999w"));
    }

    @Test
    void spansAreRoundedUpAndShowAtMostThreeUnits() {
        assertEquals("1d", DurationFormatter.format(86_400_000L - 1));
        assertEquals("1d 1h 1m", DurationFormatter.format(90_061_000L));
        assertEquals("0s", DurationFormatter.format(-5));
    }

    @Test
    void spansAreWrittenInTheGivenUnits() {
        DurationFormatter.Units german = new DurationFormatter.Units(" Tage", " Std.", " Min.", " Sek.", "dauerhaft");
        assertEquals("2 Tage 3 Std.", DurationFormatter.format(183_600_000L, german));
        assertEquals("dauerhaft", DurationFormatter.format(Long.MAX_VALUE, german));
    }

    @Test
    void permanentIsADurationThatReadsBackAsTheWord() {
        Duration permanent = DurationParser.parse(" Permanent ");
        assertTrue(DurationParser.isPermanent(permanent));
        assertFalse(DurationParser.isPermanent(DurationParser.parse("520w")));
        assertEquals("permanent", DurationFormatter.format(permanent.toMillis()));
    }
}
