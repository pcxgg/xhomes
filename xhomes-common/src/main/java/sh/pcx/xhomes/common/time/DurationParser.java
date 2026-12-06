package sh.pcx.xhomes.common.time;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the durations admins write in config files and commands: {@code 30s}, {@code 10m},
 * {@code 1d12h}, {@code 2w}, or {@code permanent}. Units are s, m, h, d and w; a bare number is
 * seconds. Exists so every duration in the plugin is written the same way.
 */
public final class DurationParser {

    /**
     * What {@code permanent} reads as: a span that never ends. {@link DurationFormatter} writes it
     * back as the {@code duration-permanent} word. Compare with {@link #isPermanent}.
     */
    public static final Duration PERMANENT = Duration.ofMillis(Long.MAX_VALUE);

    private static final Pattern PART = Pattern.compile("(\\d+)\\s*([smhdw]?)");

    private DurationParser() {
    }

    /**
     * Any thread.
     *
     * @throws IllegalArgumentException with a message fit for the admin when {@code text} is
     *                                  not a duration
     */
    public static Duration parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("no duration given");
        }
        String input = text.trim().toLowerCase(Locale.ROOT);
        if (input.equals("permanent")) {
            return PERMANENT;
        }
        Matcher matcher = PART.matcher(input);
        long seconds = 0;
        int position = 0;
        while (position < input.length()) {
            if (Character.isWhitespace(input.charAt(position))) {
                position++;
                continue;
            }
            if (!matcher.find(position) || matcher.start() != position) {
                throw new IllegalArgumentException("'" + text.trim() + "' is not a duration such as 30s, 10m or 1d12h");
            }
            long amount;
            try {
                amount = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("'" + text.trim() + "' is too long", e);
            }
            long unit = switch (matcher.group(2)) {
                case "m" -> 60;
                case "h" -> 3600;
                case "d" -> 86_400;
                case "w" -> 604_800;
                default -> 1;
            };
            try {
                seconds = Math.addExact(seconds, Math.multiplyExact(amount, unit));
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("'" + text.trim() + "' is too long", e);
            }
            position = matcher.end();
        }
        return Duration.ofSeconds(seconds);
    }

    /** Whether {@code duration} is {@link #PERMANENT} (or longer). Any thread. */
    public static boolean isPermanent(Duration duration) {
        return duration.compareTo(PERMANENT) >= 0;
    }
}
