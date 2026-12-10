package sh.pcx.xhomes.bukkit;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import org.bukkit.command.PluginCommand;
import org.bukkit.permissions.Permissible;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.xhomes.bukkit.command.ShortCommands;
import sh.pcx.xhomes.bukkit.command.XHomesCommand;
import sh.pcx.xhomes.bukkit.config.ConfigFiles;
import sh.pcx.xhomes.bukkit.config.Messages;
import sh.pcx.xhomes.bukkit.listener.SavedChangeListener;
import sh.pcx.xhomes.bukkit.listener.ServiceNoticeListener;
import sh.pcx.xhomes.bukkit.placeholder.Placeholders;
import sh.pcx.xhomes.bukkit.placeholder.XHomesExpansion;
import sh.pcx.xhomes.bukkit.platform.Platform;
import sh.pcx.xhomes.bukkit.platform.Scheduler;
import sh.pcx.xhomes.bukkit.platform.Text;
import sh.pcx.xhomes.bukkit.service.ErrorReports;
import sh.pcx.xhomes.bukkit.service.ServiceCheck;
import sh.pcx.xhomes.bukkit.service.ServiceNotices;
import sh.pcx.xhomes.common.config.Settings;
import sh.pcx.xhomes.common.config.StorageSettings;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.pcxapi.ServiceClient;
import sh.pcx.xhomes.common.pcxapi.Versions;
import sh.pcx.xhomes.common.service.DataService;
import sh.pcx.xhomes.common.service.PendingJournal;
import sh.pcx.xhomes.common.service.PluginLog;
import sh.pcx.xhomes.common.service.StorageThread;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.SqlDataStorage;
import sh.pcx.xhomes.common.storage.UnavailableStorage;
import sh.pcx.xhomes.common.webhook.DiscordWebhook;

/**
 * xHomes for Spigot, Paper and Folia. Wires the platform layer, the settings, the
 * messages and the cached {@link DataService} together; features live in their own classes.
 *
 * <p>No library is downloaded at runtime: HikariCP is shaded and relocated into the jar, and
 * the JDBC drivers (sqlite-jdbc, mysql-connector-j) come with every Spigot and Paper server, so
 * the plugin starts offline. Lifecycle methods run on the main thread.
 *
 * <p>The optional integrations (PlaceholderAPI, the Discord webhook, the PCX service and bStats)
 * are each behind a config switch and a {@code catch (LinkageError | RuntimeException)}: a
 * missing or broken integration costs that integration, never the plugin. The PCX service is
 * only ever asked asynchronously, and an unreachable service changes nothing; {@link ServiceCheck}
 * decides when, and {@link #reload} applies the {@code service:} switches at once.
 *
 * <p>Not {@code final}, unlike the other classes: MockBukkit loads the plugin through a
 * generated subclass and refuses a final one.
 */
public class XHomesPlugin extends JavaPlugin {

    /** Milliseconds the storage thread gets to finish its current task on shutdown. */
    private static final long STOP_TIMEOUT_MS = 5000;
    /** How often the storage thread runs its maintenance round. */
    private static final long MAINTENANCE_MS = 1000;
    /** Milliseconds the webhook thread gets to send what is queued on shutdown. */
    private static final long WEBHOOK_STOP_MS = 2000;
    /** The plugin's service id on bstats.org: https://bstats.org/plugin/bukkit/xHomes/35962. */
    static final int BSTATS_ID = 35962;
    /**
     * System property that points the PCX service client at another base URL: the unit tests use
     * a local stand-in, and the e2e servers an address where nothing answers.
     */
    public static final String SERVICE_URL_PROPERTY = "xhomes.service.url";
    /** How often the PCX service is asked again after start-up: every six hours, in ticks. */
    private static final long SERVICE_CHECK_TICKS = 6 * 60 * 60 * 20L;

    /**
     * What {@code /<command> reload} did.
     *
     * @param problems       config values that were rejected
     * @param notices        one-off information (a config migration)
     * @param storageChanged the storage section changed; it applies after a restart
     * @param error          why the files could not be read, null on success
     */
    public record ReloadResult(List<String> problems, List<String> notices, boolean storageChanged, String error) {
    }

    private Platform platform;
    private volatile Settings settings;
    private volatile Messages messages;
    private BukkitLog log;
    private StorageThread storageThread;
    private DataService data;
    private Placeholders placeholders;
    private DiscordWebhook webhook;
    private ServiceClient service;
    private ServiceNotices serviceNotices;
    private ServiceCheck serviceCheck;
    private ErrorReports reports;
    private Runnable unregisterExpansion;
    private ShortCommands shortCommands;
    /** The rank permissions this plugin registered; see {@link #registerLimitPermissions()}. */
    private final Set<String> limitPermissions = new HashSet<>();
    /** False while running on stand-in defaults because config.yml could not be read. */
    private boolean storageKnown = true;
    /** Set when onDisable starts: work that finishes after this must not schedule anything. */
    private volatile boolean stopping;

    @Override
    public void onEnable() {
        stopping = false;
        log = new BukkitLog(getLogger(), () -> settings != null && settings.debug());
        // Remembers the plugin's last error for /xh report; sends nothing.
        reports = new ErrorReports(dataFolder(), System::currentTimeMillis);
        getLogger().addHandler(reports.handler());
        try {
            platform = Platform.create(this);
        } catch (RuntimeException e) {
            getLogger().log(Level.SEVERE, e.getMessage() + " - xHomes is disabled", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        ConfigFiles.Loaded loaded;
        try {
            // Never fails over a broken config.yml; see ConfigFiles.
            loaded = ConfigFiles.loadForStartup(dataFolder(), this::bundled);
        } catch (IOException e) {
            getLogger().severe("The plugin jar is damaged: " + e.getMessage()
                    + " - xHomes is disabled until the jar is replaced");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        settings = loaded.settings();
        messages = loaded.messages();
        storageKnown = loaded.storageKnown();
        if (loaded.fallback() != null) {
            logFallback(loaded.fallback());
        }
        loaded.notices().forEach(getLogger()::info);
        loaded.problems().forEach(problem -> getLogger().warning("config.yml: " + problem));

        StorageSettings storage = settings.storage();
        storageThread = new StorageThread(getName() + "-storage");
        DataStorage dataStorage = storageKnown
                ? new SqlDataStorage(storage, dataFolder(), false, log::info, getName())
                : new UnavailableStorage("config.yml cannot be read, so the database is unknown");
        data = new DataService(dataStorage, storageThread, System::currentTimeMillis, log,
                new DataService.Options(false, storage.refreshIntervalMs(), storage.retryIntervalMs()),
                new PendingJournal(dataFolder().resolve(PendingJournal.FILE_NAME), System::currentTimeMillis));
        webhook = new DiscordWebhook(log);
        // Set before start(), so that changes replayed from the journal are announced when they
        // are saved.
        data.onChangeSaved(new SavedChangeListener(this)::changeSaved);
        data.start();
        storageThread.startMaintenance(data, MAINTENANCE_MS);

        placeholders = new Placeholders(this);
        registerPlaceholderExpansion();
        registerLimitPermissions();
        getServer().getPluginManager().registerEvents(new ServiceNoticeListener(this), this);
        XHomesCommand command = new XHomesCommand(this);
        PluginCommand pluginCommand = Objects.requireNonNull(getCommand("xhomes"), "plugin.yml command");
        pluginCommand.setExecutor(command);
        pluginCommand.setTabCompleter(command);
        platform.enableAsyncCompletion(this, command, XHomesCommand.LABELS);
        shortCommands = new ShortCommands(this, command, platform.commands());
        // One tick later, once the server has started and every other plugin's commands are
        // registered, so that a short command never takes a name another plugin uses.
        platform.scheduler().runGlobal(() -> {
            if (!stopping) {
                shortCommands.apply(settings.shortCommands())
                        .forEach(problem -> getLogger().warning("config.yml: " + problem));
            }
        });
        service = new ServiceClient(log, System.getProperty(SERVICE_URL_PROPERTY, ServiceClient.BASE_URL),
                getDescription().getVersion());
        serviceNotices = new ServiceNotices(log, () -> settings.service(), getDescription().getVersion(),
                minecraftVersion(), dataFolder());
        Scheduler scheduler = platform.scheduler();
        serviceCheck = new ServiceCheck(() -> settings.service(), this::askService,
                task -> scheduler.runGlobalTimer(task, SERVICE_CHECK_TICKS, SERVICE_CHECK_TICKS)::cancel);
        serviceCheck.apply();
        startMetrics();

        getLogger().info("xHomes " + getDescription().getVersion() + " enabled on "
                + platform.type().displayName() + ", storage: "
                + (storageKnown ? storage.describe() : "NONE (config.yml cannot be read)"));
    }

    /** A broken config.yml: hard to miss in the console. */
    private void logFallback(String fallback) {
        getLogger().severe("****************************************************************");
        getLogger().severe(fallback);
        getLogger().severe("****************************************************************");
    }

    /**
     * Makes each rank of {@code homes.limits} a permission {@code xhomes.limit.<rank>} that
     * nobody has by default. plugin.yml cannot declare them, because the admin names the ranks;
     * an undeclared permission would be held by every operator, and permissions plugins could
     * not offer it. Ranks that left the config are unregistered. Main thread.
     */
    private void registerLimitPermissions() {
        Map<String, Integer> ranks = settings.homes().limits().ranks();
        Set<String> wanted = new HashSet<>();
        for (Map.Entry<String, Integer> rank : ranks.entrySet()) {
            String name = HomeLimits.permission(rank.getKey());
            wanted.add(name);
            getServer().getPluginManager().removePermission(name);
            getServer().getPluginManager().addPermission(new Permission(name,
                    "Up to " + rank.getValue() + " homes (homes.limits." + rank.getKey() + " in xHomes's config.yml)",
                    PermissionDefault.FALSE));
        }
        for (String old : limitPermissions) {
            if (!wanted.contains(old)) {
                getServer().getPluginManager().removePermission(old);
            }
        }
        limitPermissions.clear();
        limitPermissions.addAll(wanted);
    }

    /**
     * How many homes {@code player} may have: no limit with {@code xhomes.bypass}, otherwise the
     * highest of the default and the ranks they hold. The player's thread.
     *
     * @return the limit, or {@link HomeLimits#UNLIMITED}
     */
    public int homeLimit(Permissible player) {
        if (player.hasPermission("xhomes.bypass")) {
            return HomeLimits.UNLIMITED;
        }
        return settings.homes().limits().limitFor(player::hasPermission);
    }

    private void registerPlaceholderExpansion() {
        Plugin placeholderApi = getServer().getPluginManager().getPlugin("PlaceholderAPI");
        if (placeholderApi == null || !placeholderApi.isEnabled()) {
            return;
        }
        try {
            unregisterExpansion = XHomesExpansion.register(this, placeholders);
            if (unregisterExpansion != null) {
                getLogger().info("Registered the PlaceholderAPI placeholders %xhomes_...%");
            } else {
                getLogger().warning("PlaceholderAPI did not accept the %xhomes_...% placeholders; they show "
                        + "as written until the server restarts");
            }
        } catch (LinkageError | RuntimeException e) {
            getLogger().warning("Could not register the PlaceholderAPI placeholders (this PlaceholderAPI version "
                    + "may be incompatible; everything else works): " + e);
        }
    }

    /**
     * Asks the PCX service what is new for this plugin, unless {@code service:} switches every
     * part that needs it off. Off the main thread; the answer is logged by {@link ServiceNotices}
     * and a failure is one debug line. Any thread; returns at once.
     */
    private void askService() {
        if (stopping || !settings.service().checks()) {
            return;
        }
        ServiceClient client = service;
        ServiceNotices notices = serviceNotices;
        platform.scheduler().runAsync(() -> client.fetch().thenAccept(answer -> answer.ifPresent(notices::handle)));
    }

    /** The server's Minecraft version, {@code 26.3}: what the compatibility table is keyed by. */
    public String minecraftVersion() {
        return Versions.minecraftOf(getServer().getBukkitVersion());
    }

    /**
     * Starts anonymous usage metrics, unless {@code metrics.enabled} is off or the plugin has no
     * bStats id yet. Server owners can also opt out for every plugin at once in
     * {@code plugins/bStats/config.yml}, which bStats reads itself.
     *
     * <p>Metrics are never worth a failed start, so anything that goes wrong here is only noted in
     * the debug log. That includes bStats refusing to run from its original package, which is what
     * happens in the unit tests, where the classes are not relocated.
     */
    private void startMetrics() {
        if (!metricsWanted(settings.metrics(), BSTATS_ID)) {
            log.debug("Usage metrics are off (" + (BSTATS_ID <= 0 ? "no bStats id" : "metrics.enabled is false")
                    + ")");
            return;
        }
        try {
            new org.bstats.bukkit.Metrics(this, BSTATS_ID);
        } catch (LinkageError | RuntimeException e) {
            log.debug("Usage metrics are off: " + e);
        }
    }

    /** Whether usage metrics run: {@code metrics.enabled} and a bStats id. Any thread. */
    public boolean metricsOn() {
        return metricsWanted(settings.metrics(), BSTATS_ID);
    }

    /** Whether bStats is started: switched on and the plugin has a real service id. */
    static boolean metricsWanted(boolean enabled, int serviceId) {
        return enabled && serviceId > 0;
    }

    @Override
    public void onDisable() {
        stopping = true;
        if (unregisterExpansion != null) {
            try {
                unregisterExpansion.run();
            } catch (LinkageError | RuntimeException e) {
                getLogger().warning("Could not unregister the PlaceholderAPI placeholders: " + e);
            }
            unregisterExpansion = null;
        }
        for (String permission : limitPermissions) {
            getServer().getPluginManager().removePermission(permission);
        }
        limitPermissions.clear();
        if (serviceCheck != null) {
            serviceCheck.stop();
        }
        if (platform != null) {
            platform.scheduler().cancelAll();
        }
        if (shortCommands != null) {
            shortCommands.clear();
            shortCommands = null;
        }
        if (storageThread != null && !storageThread.stop(STOP_TIMEOUT_MS)) {
            getLogger().warning("The database thread did not finish within " + STOP_TIMEOUT_MS + " ms; "
                    + "the last changes are written now");
        }
        if (data != null) {
            data.close();
        }
        if (webhook != null) {
            webhook.close(WEBHOOK_STOP_MS);
        }
        if (service != null) {
            service.close();
        }
        if (reports != null) {
            getLogger().removeHandler(reports.handler());
        }
        if (platform != null) {
            platform.close();
        }
        storageThread = null;
    }

    /**
     * Re-reads config.yml and the messages. Everything but the storage section applies at once;
     * on failure the previous settings stay active. Main thread.
     */
    public ReloadResult reload() {
        ConfigFiles.Loaded loaded;
        try {
            loaded = ConfigFiles.load(dataFolder(), this::bundled);
        } catch (IOException e) {
            getLogger().warning("Reload failed, the previous settings stay active: " + e.getMessage());
            return new ReloadResult(List.of(), List.of(), false, e.getMessage());
        }
        // Started without a usable config.yml: the database only opens after a restart.
        boolean storageChanged = !storageKnown || !loaded.settings().storage().equals(settings.storage());
        settings = loaded.settings();
        messages = loaded.messages();
        registerLimitPermissions();
        List<String> problems = new ArrayList<>(loaded.problems());
        if (shortCommands != null) {
            problems.addAll(shortCommands.apply(settings.shortCommands()));
        }
        // Starts or stops the PCX service check to match service:, asking at once for a part switched on.
        if (serviceCheck != null) {
            serviceCheck.apply();
        }
        loaded.notices().forEach(getLogger()::info);
        problems.forEach(problem -> getLogger().warning("config.yml: " + problem));
        return new ReloadResult(List.copyOf(problems), loaded.notices(), storageChanged, null);
    }

    private String bundled(String name) throws IOException {
        try (InputStream in = getResource(name)) {
            if (in == null) {
                throw new IOException(name + " is missing from the plugin jar");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Path dataFolder() {
        return getDataFolder().toPath();
    }

    // ------------------------------------------------------------------ accessors

    /** The data cache and database. Any thread. */
    public DataService data() {
        return data;
    }

    /** The Discord webhook sender; sends nothing unless {@code webhooks} is set up. Any thread. */
    public DiscordWebhook webhook() {
        return webhook;
    }

    /** The PCX service client and its last answer. Any thread. */
    public ServiceClient service() {
        return service;
    }

    /** What the PCX service's answers mean for admins. Any thread. */
    public ServiceNotices serviceNotices() {
        return serviceNotices;
    }

    /** The last error and the error report waiting for its confirm. Any thread. */
    public ErrorReports reports() {
        return reports;
    }

    /** The short player commands registered now. Main thread (the global region on Folia). */
    public ShortCommands shortCommands() {
        return shortCommands;
    }

    /** The values of the plugin's placeholders. Any thread. */
    public Placeholders placeholders() {
        return placeholders;
    }

    /** The current settings; replaced as a whole on reload. Any thread. */
    public Settings settings() {
        return settings;
    }

    /** The current messages; replaced as a whole on reload. Any thread. */
    public Messages messages() {
        return messages;
    }

    public Platform platform() {
        return platform;
    }

    public Scheduler scheduler() {
        return platform.scheduler();
    }

    public Text text() {
        return platform.text();
    }

    public PluginLog log() {
        return log;
    }

    /**
     * Whether the plugin is shutting down. Work that completes on another thread checks it before
     * scheduling anything, which a disabled plugin may no longer do. Any thread.
     */
    public boolean stopping() {
        return stopping;
    }
}
