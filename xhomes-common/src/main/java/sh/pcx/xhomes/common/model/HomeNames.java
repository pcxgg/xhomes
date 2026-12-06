package sh.pcx.xhomes.common.model;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What a home may be called. Names are short, typed in chat and stored as part of a database
 * key, so they are limited to letters, digits, {@code -} and {@code _}, and compared in lower
 * case: SQLite compares text exactly and MySQL does not, and a player who types {@code Base}
 * means the home they called {@code base}.
 */
public final class HomeNames {

    /** The longest name, which is also the width of the database column. */
    public static final int MAX_LENGTH = 32;

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_LENGTH + "}");

    private HomeNames() {
    }

    /**
     * The name as it is stored and compared: lower case.
     *
     * @return empty when {@code typed} is not a usable name
     */
    public static Optional<String> normalise(String typed) {
        if (typed == null || !VALID.matcher(typed).matches()) {
            return Optional.empty();
        }
        return Optional.of(typed.toLowerCase(Locale.ROOT));
    }
}
