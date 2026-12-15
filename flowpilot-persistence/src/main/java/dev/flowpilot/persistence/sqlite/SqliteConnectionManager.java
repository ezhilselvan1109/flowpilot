package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.exception.FlowpilotException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/**
 * Reusable SQLite JDBC connection factory configuring WAL durability, foreign-key enforcement,
 * and busy timeout settings in accordance with DOC-205 and ADR-003 (TASK-021).
 */
public class SqliteConnectionManager {

    /**
     * Default SQLite busy-wait timeout in milliseconds specified by DOC-205.
     */
    public static final int DEFAULT_BUSY_TIMEOUT_MILLIS = 5000;

    private final Path databasePath;
    private final int busyTimeoutMillis;

    /**
     * Creates a connection manager targeting {@code databasePath} with {@link #DEFAULT_BUSY_TIMEOUT_MILLIS}.
     *
     * @param databasePath path to the SQLite database file (relative or absolute)
     */
    public SqliteConnectionManager(Path databasePath) {
        this(databasePath, DEFAULT_BUSY_TIMEOUT_MILLIS);
    }

    /**
     * Creates a connection manager targeting {@code databasePath} with an explicit busy timeout.
     *
     * @param databasePath      path to the SQLite database file
     * @param busyTimeoutMillis SQLite busy timeout in milliseconds ({@code >= 0})
     */
    public SqliteConnectionManager(Path databasePath, int busyTimeoutMillis) {
        Objects.requireNonNull(databasePath, "databasePath must not be null");
        if (busyTimeoutMillis < 0) {
            throw new IllegalArgumentException("busyTimeoutMillis must not be negative: " + busyTimeoutMillis);
        }
        this.databasePath = databasePath.toAbsolutePath().normalize();
        this.busyTimeoutMillis = busyTimeoutMillis;
    }

    /**
     * Creates a connection manager for the canonical workspace state database
     * ({@code <workspaceRoot>/.flowpilot/state.db}).
     *
     * @param workspaceRoot workspace root directory
     * @return configured connection manager
     */
    public static SqliteConnectionManager forWorkspace(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return new SqliteConnectionManager(workspaceRoot.resolve(".flowpilot").resolve("state.db"));
    }

    /**
     * Returns the normalized target SQLite database path.
     *
     * @return normalized database path
     */
    public Path getDatabasePath() {
        return databasePath;
    }

    /**
     * Opens a new SQLite JDBC connection and applies mandatory runtime PRAGMAs consistently.
     *
     * @return configured SQLite {@link Connection} owned by the caller
     * @throws FlowpilotException if parent directory creation, JDBC connection, or PRAGMA setup fails
     */
    public Connection openConnection() {
        ensureParentDirectory();
        Connection connection = null;
        try {
            connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
            applySessionPragmas(connection);
            return connection;
        } catch (SQLException ex) {
            closeQuietly(connection, ex);
            throw new FlowpilotException(
                    "SQLITE_CONNECTION_ERROR",
                    "Failed to open or configure SQLite connection for " + databasePath,
                    ex);
        }
    }

    private void ensureParentDirectory() {
        Path parent = databasePath.getParent();
        if (parent == null) {
            return;
        }
        try {
            Files.createDirectories(parent);
        } catch (IOException ex) {
            throw new FlowpilotException(
                    "SQLITE_CONNECTION_ERROR",
                    "Failed to create SQLite parent directory: " + parent,
                    ex);
        }
    }

    private void applySessionPragmas(Connection connection) throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("PRAGMA busy_timeout = " + busyTimeoutMillis + ";");
            stmt.execute("PRAGMA journal_mode = WAL;");
            stmt.execute("PRAGMA synchronous = NORMAL;");
            stmt.execute("PRAGMA foreign_keys = ON;");
        }
    }

    private static void closeQuietly(Connection connection, Exception root) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException closeEx) {
            root.addSuppressed(closeEx);
        }
    }
}
