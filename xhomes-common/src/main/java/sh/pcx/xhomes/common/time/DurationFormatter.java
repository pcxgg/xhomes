package sh.pcx.xhomes.common.time;

/**
 * Renders millisecond spans for players ("1d 2h 3m") in the units of their language. Exists so
 * every time shown to a player is rounded and abbreviated the same way.
 */
public final class DurationFormatter {

    /**
     * The words a span is written with: a suffix per unit, put after the number ("d" gives
     * "1d", " Tage" gives "1 Tage"), and the word for a span that never ends.
     */
    public record Units(String day, String hour, String minute, String second, String permanent) {

        /** "1d 2h": the units {@link DurationParser} reads. */
        public static final Units ENGLISH = new Units("d", "h", "m", "s", "permanent");
    }

    private DurationFormatter() {
    }

    /** {@link #format(long, Units)} in English units. Any thread. */
    public static String format(long millis) {
        return format(millis, Units.ENGLISH);
    }

    /**
     * Rounds up to whole seconds, so a fresh 24 h span reads "1d" rather than "23h 59m 59s",
     * and shows at most the three largest units. Negative spans read as zero; a
     * {@link DurationParser#PERMANENT} span ({@code Long.MAX_VALUE} ms) reads as the permanent
     * word. Any thread.
     */
    public static String format(long millis, Units units) {
        if (millis == Long.MAX_VALUE) {
            return units.permanent();
        }
        long seconds = Math.max(0, millis / 1000 + (millis % 1000 > 0 ? 1 : 0));
        if (seconds == 0) {
            return "0" + units.second();
        }
        long[] amounts = {seconds / 86_400, seconds % 86_400 / 3600, seconds % 3600 / 60, seconds % 60};
        String[] names = {units.day(), units.hour(), units.minute(), units.second()};
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < amounts.length && used < 3; i++) {
            if (amounts[i] > 0) {
                if (out.length() > 0) {
                    out.append(' ');
                }
                out.append(amounts[i]).append(names[i]);
                used++;
            }
        }
        return out.toString();
    }
}
