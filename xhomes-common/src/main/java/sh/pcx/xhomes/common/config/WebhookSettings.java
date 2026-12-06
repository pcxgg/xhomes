package sh.pcx.xhomes.common.config;

import java.net.URI;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * The {@code webhooks:} section: Discord messages for the plugin's events. Off by default, so a
 * fresh install never posts anywhere. Immutable; any thread.
 *
 * @param enabled   master switch
 * @param url       the Discord webhook URL; blank switches webhooks off
 * @param username  name the messages are posted under, blank for the webhook's own
 * @param avatarUrl avatar the messages are posted with, blank for the webhook's own
 * @param events    one template per event
 */
public record WebhookSettings(boolean enabled, String url, String username, String avatarUrl,
                              Map<Event, Template> events) {

    /**
     * What a message is sent for. Each event is a section of the same name under
     * {@code webhooks:} with {@code enabled}, {@code title}, {@code description} and
     * {@code color}; the defaults below are used for whatever a section leaves out.
     */
    public enum Event {
        // TEMPLATE-SAMPLE: the sample feature's event. Replace it with your plugin's events and
        // their sections in config.yml.
        /** A player joined for the first time. */
        FIRST_JOIN("first-join", "{player} joined for the first time",
                "**{player}** joined the server for the first time.", 0x3498DB);

        private final String key;
        private final String title;
        private final String description;
        private final int color;

        Event(String key, String title, String description, int color) {
            this.key = key;
            this.title = title;
            this.description = description;
            this.color = color;
        }

        /** The section name in config.yml. */
        public String key() {
            return key;
        }
    }

    /**
     * One event's embed. Placeholders are written {@code {player}}: Discord markdown, not
     * MiniMessage, so the tags of messages.yml would be shown literally.
     *
     * @param color RGB
     */
    public record Template(boolean enabled, String title, String description, int color) {
    }

    /** No webhooks: for code that runs before the config was read. */
    public static final WebhookSettings OFF = new WebhookSettings(false, "", "", "", Map.of());

    public WebhookSettings {
        events = Map.copyOf(events);
    }

    /** Whether anything at all is sent for {@code event}. */
    public boolean sends(Event event) {
        Template template = events.get(event);
        return enabled && !url.isBlank() && template != null && template.enabled();
    }

    /** Reads the section; bad values are reported to {@code reader} and switch webhooks off. */
    static WebhookSettings read(ConfigReader reader) {
        boolean enabled = reader.bool("webhooks.enabled", false);
        String url = reader.string("webhooks.url", "").trim();
        if (!url.isEmpty() && !validUrl(url)) {
            reader.problem("webhooks.url: '" + url + "' is not an http(s) URL; webhooks are off until it is fixed");
            url = "";
        }
        if (enabled && url.isEmpty()) {
            reader.problem("webhooks.enabled is true but webhooks.url is empty; webhooks are off");
        }
        Map<Event, Template> events = new EnumMap<>(Event.class);
        for (Event event : Event.values()) {
            String path = "webhooks." + event.key();
            events.put(event, new Template(
                    reader.bool(path + ".enabled", true),
                    reader.string(path + ".title", event.title),
                    reader.string(path + ".description", event.description),
                    color(reader, path + ".color", event.color)));
        }
        return new WebhookSettings(enabled, url,
                reader.string("webhooks.username", "xHomes").trim(),
                reader.string("webhooks.avatar-url", "").trim(),
                events);
    }

    private static boolean validUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            return (scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * "#RRGGBB" or "RRGGBB" (six hex digits, even when all of them are decimal digits), or a
     * decimal number of any other length, as Discord writes colours.
     */
    private static int color(ConfigReader reader, String path, int def) {
        String text = reader.string(path, null);
        if (text == null) {
            return def;
        }
        String t = text.trim();
        try {
            int value = t.startsWith("#") ? Integer.parseInt(t.substring(1), 16)
                    : t.matches("[0-9A-Fa-f]{6}") ? Integer.parseInt(t, 16)
                    : Integer.parseInt(t);
            if (value < 0 || value > 0xFFFFFF) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException e) {
            reader.problem(path + ": '" + text + "' is not a colour such as \"#3498DB\", using the default");
            return def;
        }
    }
}
