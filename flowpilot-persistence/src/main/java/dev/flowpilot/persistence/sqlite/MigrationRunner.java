package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.exception.FlowpilotException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Deterministic, transactional SQLite schema migration runner tracking applied versions in
 * {@code schema_migrations} (DOC-205, ADR-003, TASK-021).
 */
public class MigrationRunner {

    private static final String MIGRATION_RESOURCE_DIR = "db/migration";
    private static final String INITIAL_MIGRATION_RESOURCE = "db/migration/V001__initial_schema.sql";
    private static final Pattern FILENAME_PATTERN = Pattern.compile("^V(\\d+)__(.+)\\.sql$");
    private static final Pattern VERSION_PATTERN = Pattern.compile("^V\\d+$");

    private final SqliteConnectionManager connectionManager;
    private final List<SqlMigration> migrations;

    /**
     * Creates a migration runner loading versioned {@code V*__*.sql} migrations from classpath
     * {@code db/migration/}.
     *
     * @param connectionManager configured SQLite connection factory
     */
    public MigrationRunner(SqliteConnectionManager connectionManager) {
        this(connectionManager, discoverClasspathMigrations());
    }

    /**
     * Creates a migration runner executing an explicit list of migrations ordered by numeric version.
     *
     * @param connectionManager configured SQLite connection factory
     * @param migrations        non-empty list of versioned SQL migrations
     */
    public MigrationRunner(SqliteConnectionManager connectionManager, List<SqlMigration> migrations) {
        this.connectionManager = Objects.requireNonNull(connectionManager, "connectionManager must not be null");
        Objects.requireNonNull(migrations, "migrations must not be null");
        if (migrations.isEmpty()) {
            throw new IllegalArgumentException("At least one migration is required");
        }
        this.migrations = validateAndSortMigrations(migrations);
    }

    /**
     * Applies any pending migrations in deterministic numeric version order inside per-migration
     * transactions. Re-running when already up-to-date is a safe no-op.
     *
     * @return immutable list of migration versions applied during this invocation
     * @throws FlowpilotException if any migration statement fails (after rolling back that migration)
     */
    public List<String> migrate() {
        List<String> newlyApplied = new ArrayList<>();
        try (Connection connection = connectionManager.openConnection()) {
            ensureTrackingTable(connection);
            Set<String> alreadyApplied = loadAppliedVersions(connection);

            for (SqlMigration migration : migrations) {
                if (alreadyApplied.contains(migration.version())) {
                    continue;
                }
                applySingleMigration(connection, migration);
                newlyApplied.add(migration.version());
            }
            return List.copyOf(newlyApplied);
        } catch (SQLException ex) {
            throw new FlowpilotException(
                    "SCHEMA_MIGRATION_ERROR",
                    "Database migration failed against " + connectionManager.getDatabasePath(),
                    ex);
        }
    }

    /**
     * Returns all migration versions currently recorded in {@code schema_migrations} in order.
     *
     * @return immutable list of applied migration versions (empty if schema is uninitialized)
     */
    public List<String> getAppliedVersions() {
        String existsSql = "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'schema_migrations'";
        String querySql = "SELECT version FROM schema_migrations ORDER BY version";
        try (Connection connection = connectionManager.openConnection();
                PreparedStatement existsStmt = connection.prepareStatement(existsSql);
                ResultSet existsRs = existsStmt.executeQuery()) {
            if (!existsRs.next()) {
                return List.of();
            }
            List<String> versions = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(querySql);
                    ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    versions.add(rs.getString("version"));
                }
            }
            return List.copyOf(versions);
        } catch (SQLException ex) {
            throw new FlowpilotException(
                    "SCHEMA_MIGRATION_ERROR",
                    "Failed to query schema_migrations versions",
                    ex);
        }
    }

    private void ensureTrackingTable(Connection connection) throws SQLException {
        String createSql = """
                CREATE TABLE IF NOT EXISTS schema_migrations (
                    version TEXT PRIMARY KEY,
                    applied_at TEXT NOT NULL
                )""";
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(createSql);
        }
    }

    private Set<String> loadAppliedVersions(Connection connection) throws SQLException {
        Set<String> versions = new HashSet<>();
        String querySql = "SELECT version FROM schema_migrations";
        try (PreparedStatement stmt = connection.prepareStatement(querySql);
                ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                versions.add(rs.getString("version"));
            }
        }
        return versions;
    }

    private void applySingleMigration(Connection connection, SqlMigration migration) {
        boolean previousAutoCommit = true;
        try {
            previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);

            List<String> statements = splitSqlStatements(migration.sql());
            for (String sql : statements) {
                try (Statement stmt = connection.createStatement()) {
                    stmt.execute(sql);
                }
            }

            recordAppliedMigration(connection, migration.version());
            connection.commit();
        } catch (SQLException | RuntimeException ex) {
            rollbackQuietly(connection, ex);
            throw new FlowpilotException(
                    "SCHEMA_MIGRATION_ERROR",
                    "Migration " + migration.version() + " (" + migration.description() + ") failed",
                    ex);
        } finally {
            restoreAutoCommitQuietly(connection, previousAutoCommit);
        }
    }

    private void recordAppliedMigration(Connection connection, String version) throws SQLException {
        String insertSql = "INSERT INTO schema_migrations (version, applied_at) VALUES (?, ?)";
        try (PreparedStatement stmt = connection.prepareStatement(insertSql)) {
            stmt.setString(1, version);
            stmt.setString(2, Instant.now().toString());
            stmt.executeUpdate();
        }
    }

    private static void rollbackQuietly(Connection connection, Throwable root) {
        try {
            if (!connection.isClosed()) {
                connection.rollback();
            }
        } catch (SQLException rollbackEx) {
            root.addSuppressed(rollbackEx);
        }
    }

    private static void restoreAutoCommitQuietly(Connection connection, boolean autoCommit) {
        try {
            if (!connection.isClosed() && connection.getAutoCommit() != autoCommit) {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException ignored) {
            // Connection cleanup continues when leaving try-with-resources.
        }
    }

    private static List<SqlMigration> validateAndSortMigrations(List<SqlMigration> rawMigrations) {
        Map<Integer, SqlMigration> byNumber = new HashMap<>();
        for (SqlMigration migration : rawMigrations) {
            Objects.requireNonNull(migration, "migration entry must not be null");
            int number = parseVersionNumber(migration.version());
            if (byNumber.putIfAbsent(number, migration) != null) {
                throw new IllegalArgumentException("Duplicate migration version: " + migration.version());
            }
        }
        return byNumber.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .toList();
    }

    private static int parseVersionNumber(String version) {
        if (!VERSION_PATTERN.matcher(version).matches()) {
            throw new IllegalArgumentException("Invalid migration version: " + version);
        }
        return Integer.parseInt(version.substring(1));
    }

    private static List<SqlMigration> discoverClasspathMigrations() {
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = MigrationRunner.class.getClassLoader();
        }
        Map<String, SqlMigration> found = new HashMap<>();
        try {
            Enumeration<URL> resources = classLoader.getResources(MIGRATION_RESOURCE_DIR);
            while (resources.hasMoreElements()) {
                URL url = resources.nextElement();
                scanMigrationUrl(url, found);
            }
        } catch (IOException ex) {
            throw new FlowpilotException(
                    "SCHEMA_MIGRATION_ERROR",
                    "Failed to scan classpath directory " + MIGRATION_RESOURCE_DIR,
                    ex);
        }
        if (found.isEmpty()) {
            loadFallbackInitialMigration(classLoader, found);
        }
        if (found.isEmpty()) {
            throw new FlowpilotException(
                    "SCHEMA_MIGRATION_ERROR",
                    "No SQL migrations found under classpath " + MIGRATION_RESOURCE_DIR);
        }
        return found.values().stream()
                .sorted(Comparator.comparingInt(m -> parseVersionNumber(m.version())))
                .toList();
    }

    private static void scanMigrationUrl(URL url, Map<String, SqlMigration> target) throws IOException {
        String protocol = url.getProtocol();
        if ("file".equals(protocol)) {
            Path dir = Paths.get(URI.create(url.toString()));
            scanDirectory(dir, target);
            return;
        }
        if ("jar".equals(protocol)) {
            URI uri = URI.create(url.toString());
            try (FileSystem fs = FileSystems.newFileSystem(uri, Map.of())) {
                scanDirectory(fs.getPath("/" + MIGRATION_RESOURCE_DIR), target);
            } catch (java.nio.file.FileSystemAlreadyExistsException ignored) {
                FileSystem existing = FileSystems.getFileSystem(uri);
                scanDirectory(existing.getPath("/" + MIGRATION_RESOURCE_DIR), target);
            }
        }
    }

    private static void scanDirectory(Path directory, Map<String, SqlMigration> target) throws IOException {
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.list(directory)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                String filename = file.getFileName().toString();
                Matcher matcher = FILENAME_PATTERN.matcher(filename);
                if (!matcher.matches()) {
                    continue;
                }
                String version = "V" + matcher.group(1);
                String description = matcher.group(2).replace('_', ' ');
                String sql = Files.readString(file, StandardCharsets.UTF_8);
                target.putIfAbsent(version, new SqlMigration(version, description, sql));
            }
        }
    }

    private static void loadFallbackInitialMigration(ClassLoader classLoader, Map<String, SqlMigration> target) {
        try (InputStream stream = classLoader.getResourceAsStream(INITIAL_MIGRATION_RESOURCE)) {
            if (stream != null) {
                String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                target.put("V001", new SqlMigration("V001", "initial schema", sql));
            }
        } catch (IOException ex) {
            throw new FlowpilotException(
                    "SCHEMA_MIGRATION_ERROR",
                    "Failed to read fallback migration resource " + INITIAL_MIGRATION_RESOURCE,
                    ex);
        }
    }

    /**
     * Splits a multi-statement SQL script on semicolons outside SQL comments and single-quoted literals.
     *
     * @param script raw SQL migration script
     * @return non-empty executable SQL statements
     */
    static List<String> splitSqlStatements(String script) {
        Objects.requireNonNull(script, "script must not be null");
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        int length = script.length();
        for (int i = 0; i < length; i++) {
            char ch = script.charAt(i);
            char next = (i + 1 < length) ? script.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (ch == '\n' || ch == '\r') {
                    inLineComment = false;
                    current.append(ch);
                }
                continue;
            }
            if (inBlockComment) {
                if (ch == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inSingleQuote) {
                current.append(ch);
                if (ch == '\'' && next == '\'') {
                    current.append(next);
                    i++;
                } else if (ch == '\'') {
                    inSingleQuote = false;
                }
                continue;
            }

            if (ch == '-' && next == '-') {
                inLineComment = true;
                i++;
            } else if (ch == '/' && next == '*') {
                inBlockComment = true;
                i++;
            } else if (ch == '\'') {
                inSingleQuote = true;
                current.append(ch);
            } else if (ch == ';') {
                String trimmed = current.toString().trim();
                if (!trimmed.isEmpty()) {
                    statements.add(trimmed);
                }
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        String trailing = current.toString().trim();
        if (!trailing.isEmpty()) {
            statements.add(trailing);
        }
        return List.copyOf(statements);
    }

    /**
     * Immutable versioned SQL migration definition.
     *
     * @param version     version token matching {@code V\d+} (e.g., {@code V001})
     * @param description human-readable migration summary
     * @param sql         executable SQL script body
     */
    public record SqlMigration(String version, String description, String sql) {

        public SqlMigration {
            if (version == null || !VERSION_PATTERN.matcher(version).matches()) {
                throw new IllegalArgumentException("Invalid migration version: " + version);
            }
            Objects.requireNonNull(description, "description must not be null");
            if (description.isBlank()) {
                throw new IllegalArgumentException("description must not be blank");
            }
            Objects.requireNonNull(sql, "sql must not be null");
            if (sql.isBlank()) {
                throw new IllegalArgumentException("sql must not be blank");
            }
        }
    }
}
