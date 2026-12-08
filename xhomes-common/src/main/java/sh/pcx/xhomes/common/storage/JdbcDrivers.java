package sh.pcx.xhomes.common.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Picks the JDBC driver the server provides. The plugin ships none: HikariCP is shaded and
 * relocated, and Spigot, Paper and Folia put mysql-connector-j and sqlite-jdbc on their own class
 * path. Naming the driver class, after checking it can be loaded, makes the relocated pool use
 * that driver instead of searching {@code DriverManager}, which only sees drivers visible to the
 * caller's class loader.
 */
public final class JdbcDrivers {

    /** A driver class and the URL scheme it accepts. */
    public record Driver(String className, String urlPrefix) {
    }

    // Plain literals on purpose: a jar that shades and relocates a driver has these constants
    // rewritten along with the classes.
    /** In order of preference: MySQL Connector/J 8+, MariaDB Connector/J, Connector/J 5. */
    public static final List<Driver> MYSQL = List.of(
            new Driver("com.mysql.cj.jdbc.Driver", "jdbc:mysql://"),
            new Driver("org.mariadb.jdbc.Driver", "jdbc:mariadb://"),
            new Driver("com.mysql.jdbc.Driver", "jdbc:mysql://"));

    public static final List<Driver> SQLITE = List.of(new Driver("org.sqlite.JDBC", "jdbc:sqlite:"));

    private JdbcDrivers() {
    }

    /**
     * The first of {@code candidates} that one of the server's class loaders can load: the
     * plugin's own (which delegates to the server's libraries), then the thread's context loader.
     */
    public static Optional<Driver> find(List<Driver> candidates) {
        return find(candidates, serverLoaders());
    }

    static Optional<Driver> find(List<Driver> candidates, List<ClassLoader> loaders) {
        return find(candidates, name -> loaders.stream().anyMatch(loader -> loads(name, loader)));
    }

    /** The first of {@code candidates} whose class {@code loadable} accepts. */
    static Optional<Driver> find(List<Driver> candidates, Predicate<String> loadable) {
        return candidates.stream().filter(candidate -> loadable.test(candidate.className())).findFirst();
    }

    /** The console message for a server with none of {@link #MYSQL}: what was looked for, what to do. */
    public static String mysqlMissing() {
        return "No MySQL or MariaDB JDBC driver on this server (looked for " + names(MYSQL) + "). Spigot, "
                + "Paper and Folia include one; on another server add mysql-connector-j or mariadb-java-client "
                + "to its class path, or set storage.type to \"sqlite\" in config.yml.";
    }

    /** The console message for a server without {@link #SQLITE}. */
    public static String sqliteMissing() {
        return "No SQLite JDBC driver on this server (looked for " + names(SQLITE) + "). Spigot, Paper and "
                + "Folia include one; on another server add sqlite-jdbc to its class path, or use MySQL or "
                + "MariaDB (storage.type \"mysql\" in config.yml).";
    }

    private static String names(List<Driver> candidates) {
        // Distinct: CraftBukkit rewrites the string com.mysql.jdbc.Driver in plugin classes to
        // com.mysql.cj.jdbc.Driver, so on Spigot the last candidate repeats the first.
        return String.join(", ", candidates.stream().map(Driver::className).distinct().toList());
    }

    static boolean loads(String className, ClassLoader loader) {
        try {
            Class<?> type = Class.forName(className, false, loader);
            return java.sql.Driver.class.isAssignableFrom(type);
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static List<ClassLoader> serverLoaders() {
        List<ClassLoader> loaders = new ArrayList<>(2);
        loaders.add(JdbcDrivers.class.getClassLoader());
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (context != null && context != loaders.get(0)) {
            loaders.add(context);
        }
        return loaders;
    }
}
