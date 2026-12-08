package sh.pcx.xhomes.common.storage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import sh.pcx.xhomes.common.model.HomeNames;

/**
 * Versioned database schema. The version is kept in {@code <prefix>schema_version}; each
 * {@link Step} brings the schema from {@code version - 1} to {@code version} and records it.
 * Exists so a schema change ships as one new step instead of ad-hoc "does this column exist"
 * checks.
 *
 * <p>Every step must be re-runnable: MySQL commits DDL implicitly, so a step that dies half-way
 * must be able to start over ({@code CREATE TABLE IF NOT EXISTS}, and so on). Re-runnable steps
 * also let two servers that start together on one empty database both migrate it: the second to
 * record a version takes it as done.
 *
 * <p>Called on the storage thread.
 */
public final class Migrations {

    /** The body of a step: plain DDL, or code that moves data. */
    @FunctionalInterface
    public interface Body {
        void apply(Connection connection, SqlDialect dialect, String prefix) throws SQLException;
    }

    /**
     * One schema version.
     *
     * @param version     the version this step creates; steps are numbered 1, 2, 3, ...
     * @param description what it changes, for the startup log
     */
    public record Step(int version, String description, Body body) {

        /** A step that only runs DDL statements. */
        public static Step ddl(int version, String description, Ddl ddl) {
            return new Step(version, description, (connection, dialect, prefix) -> {
                try (Statement statement = connection.createStatement()) {
                    for (String sql : ddl.statements(dialect, prefix)) {
                        statement.execute(sql);
                    }
                }
            });
        }
    }

    /** The DDL statements of a {@link Step#ddl} step for a dialect and table prefix. */
    @FunctionalInterface
    public interface Ddl {
        List<String> statements(SqlDialect dialect, String prefix);
    }

    /** The schema this build reads and writes, oldest step first. */
    public static final List<Step> STEPS = List.of(
            // Later changes are steps 2, 3, ...; a step that has shipped is never edited.
            Step.ddl(1, "homes table", (dialect, prefix) -> List.of(
                    // The key is (uuid, name): one home of a name per player, and every query
                    // starts from the player, so no further index is needed.
                    "CREATE TABLE IF NOT EXISTS " + prefix + "homes ("
                            + "uuid VARCHAR(36) NOT NULL, "
                            + "name VARCHAR(" + HomeNames.MAX_LENGTH + ") NOT NULL, "
                            + "world VARCHAR(255) NOT NULL, "
                            + "x DOUBLE NOT NULL, "
                            + "y DOUBLE NOT NULL, "
                            + "z DOUBLE NOT NULL, "
                            + "yaw DOUBLE NOT NULL, "
                            + "pitch DOUBLE NOT NULL, "
                            + "created_at BIGINT NOT NULL, "
                            + "updated_at BIGINT NOT NULL, "
                            + "PRIMARY KEY (uuid, name)"
                            + ")" + dialect.tableOptions()))
    );

    /** The schema version this build reads and writes. */
    public static final int CURRENT_VERSION = STEPS.size();

    private Migrations() {
    }

    /** What {@link #migrate} did, for the startup log. */
    public record Result(int fromVersion, int toVersion) {

        public boolean changed() {
            return fromVersion != toVersion;
        }
    }

    /** The version recorded in the database; 0 for a database without the plugin's tables. */
    public static int currentVersion(Connection connection, String prefix) throws SQLException {
        String versionTable = prefix + "schema_version";
        if (!tableExists(connection, versionTable)) {
            return 0;
        }
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT MAX(version) FROM " + versionTable)) {
            if (rows.next()) {
                int version = rows.getInt(1);
                return rows.wasNull() ? 0 : version;
            }
        }
        return 0;
    }

    /** {@link #migrate(Connection, SqlDialect, String, List, long)} with {@link #STEPS}. */
    public static Result migrate(Connection connection, SqlDialect dialect, String prefix, long now)
            throws SQLException {
        return migrate(connection, dialect, prefix, STEPS, now);
    }

    /**
     * Applies every step above the database's version, in order.
     *
     * @param now epoch milliseconds recorded as the time each step was applied
     * @throws SQLException on failure (steps already applied stay applied), or if the database
     *                      was written by a newer version of the plugin
     */
    public static Result migrate(Connection connection, SqlDialect dialect, String prefix, List<Step> steps,
                                 long now) throws SQLException {
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).version() != i + 1) {
                throw new IllegalStateException("schema step " + (i + 1) + " is numbered " + steps.get(i).version());
            }
        }
        int target = steps.size();
        String versionTable = prefix + "schema_version";
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS " + versionTable + " ("
                    + "version INTEGER NOT NULL PRIMARY KEY, "
                    + "applied_at BIGINT NOT NULL)" + dialect.tableOptions());
        }
        int from = currentVersion(connection, prefix);
        if (from > target) {
            throw new SQLException("The database schema version " + from + " is newer than this version of "
                    + "the plugin understands (" + target + "); update the plugin");
        }
        for (Step step : steps.subList(from, target)) {
            try {
                apply(connection, dialect, prefix, versionTable, step, now);
            } catch (SQLException e) {
                // Two servers starting on one empty database both run the step; the one that
                // records it second fails on the duplicate version. The step is done either way.
                if (currentVersion(connection, prefix) >= step.version()) {
                    continue;
                }
                throw e;
            }
        }
        return new Result(from, target);
    }

    private static void apply(Connection connection, SqlDialect dialect, String prefix, String versionTable,
                              Step step, long now) throws SQLException {
        if (dialect == SqlDialect.MYSQL) {
            // DDL commits on its own in MySQL; the step is written to be re-runnable instead.
            step.body().apply(connection, dialect, prefix);
            record(connection, versionTable, step.version(), now);
            return;
        }
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            step.body().apply(connection, dialect, prefix);
            record(connection, versionTable, step.version(), now);
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private static void record(Connection connection, String versionTable, int version, long now)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO " + versionTable + " (version, applied_at) VALUES (?, ?)")) {
            insert.setInt(1, version);
            insert.setLong(2, now);
            insert.executeUpdate();
        }
    }

    /** Portable existence probe; table names here never come from user input unvalidated. */
    static boolean tableExists(Connection connection, String table) {
        try (Statement statement = connection.createStatement()) {
            statement.executeQuery("SELECT 1 FROM " + table + " WHERE 1 = 0").close();
            return true;
        } catch (SQLException e) {
            return false;
        }
    }
}
