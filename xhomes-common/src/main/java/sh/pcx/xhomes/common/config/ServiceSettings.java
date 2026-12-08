package sh.pcx.xhomes.common.config;

/**
 * The {@code service:} section: what the plugin asks the PCX service (api.pcx.sh) for. Each
 * part needs {@code enabled} as well as its own switch; the accessors answer for both.
 * Immutable; any thread.
 *
 * @param enabled       the master switch: off, the plugin never contacts the service
 * @param updates       tell admins about a newer release
 * @param announcements show the plugin author's announcements to admins
 * @param compatibility warn when this Minecraft version needs a newer plugin version, or this
 *                      plugin version is known to be unsafe
 * @param changelog     {@code /<alias> changelog}
 * @param languages     {@code /<alias> language download <code>}
 * @param reports       {@code /<alias> report}: an error report the admin confirms before sending
 */
public record ServiceSettings(boolean enabled, boolean updates, boolean announcements, boolean compatibility,
                              boolean changelog, boolean languages, boolean reports) {

    /** Everything on, the default. */
    public static final ServiceSettings DEFAULTS = new ServiceSettings(true, true, true, true, true, true, true);

    static ServiceSettings read(ConfigReader reader) {
        return new ServiceSettings(
                reader.bool("service.enabled", DEFAULTS.enabled),
                reader.bool("service.updates", DEFAULTS.updates),
                reader.bool("service.announcements", DEFAULTS.announcements),
                reader.bool("service.compatibility", DEFAULTS.compatibility),
                reader.bool("service.changelog", DEFAULTS.changelog),
                reader.bool("service.languages", DEFAULTS.languages),
                reader.bool("service.reports", DEFAULTS.reports));
    }

    @Override
    public boolean updates() {
        return enabled && updates;
    }

    @Override
    public boolean announcements() {
        return enabled && announcements;
    }

    @Override
    public boolean compatibility() {
        return enabled && compatibility;
    }

    @Override
    public boolean changelog() {
        return enabled && changelog;
    }

    @Override
    public boolean languages() {
        return enabled && languages;
    }

    @Override
    public boolean reports() {
        return enabled && reports;
    }

    /** Whether the start-up check runs at all: something it fetches is wanted. */
    public boolean checks() {
        return updates() || announcements() || compatibility();
    }

    /** Whether a part the check serves (updates, announcements, compatibility) is on here but was off in {@code previous}. */
    public boolean checkSwitchedOn(ServiceSettings previous) {
        return (updates() && !previous.updates())
                || (announcements() && !previous.announcements())
                || (compatibility() && !previous.compatibility());
    }
}
