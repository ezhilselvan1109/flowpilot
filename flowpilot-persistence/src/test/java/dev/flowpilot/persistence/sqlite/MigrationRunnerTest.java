package dev.flowpilot.persistence.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.FlowpilotException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MigrationRunnerTest {

    @Test
    void migrateShouldCreateDatabaseAllSevenTablesIndexesAndPragmas(@TempDir Path tempDir) throws Exception {
        Path dbPath = tempDir.resolve(".flowpilot").resolve("state.db");
        SqliteConnectionManager connectionManager = SqliteConnectionManager.forWorkspace(tempDir);
        MigrationRunner runner = new MigrationRunner(connectionManager);

        List<String> firstRun = runner.migrate();

        assertThat(Files.exists(dbPath)).isTrue();
        assertThat(firstRun).containsExactly("V001");
        assertThat(runner.getAppliedVersions()).containsExactly("V001");

        try (Connection connection = connectionManager.openConnection();
                Statement stmt = connection.createStatement()) {
            assertThat(querySingleString(stmt, "PRAGMA journal_mode;")).isEqualToIgnoringCase("wal");
            assertThat(querySingleInt(stmt, "PRAGMA foreign_keys;")).isEqualTo(1);
            assertThat(querySingleInt(stmt, "PRAGMA busy_timeout;")).isEqualTo(5000);

            Set<String> tables = loadSqliteObjects(connection, "table");
            assertThat(tables).contains(
                    "schema_migrations",
                    "workflow_runs",
                    "task_executions",
                    "execution_attempts",
                    "verification_reports",
                    "approval_records",
                    "audit_events");

            Set<String> indexes = loadSqliteObjects(connection, "index");
            assertThat(indexes).contains("idx_task_exec_status", "idx_audit_run");

            assertThatThrownBy(() -> {
                try (PreparedStatement insertOrphanTask = connection.prepareStatement(
                        "INSERT INTO task_executions (run_id, task_id, phase, status, attempt_count, max_retries, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                    insertOrphanTask.setString(1, "missing-run");
                    insertOrphanTask.setString(2, "TASK-021");
                    insertOrphanTask.setString(3, "PHASE-02");
                    insertOrphanTask.setString(4, "PENDING");
                    insertOrphanTask.setInt(5, 0);
                    insertOrphanTask.setInt(6, 2);
                    insertOrphanTask.setString(7, Instant.now().toString());
                    insertOrphanTask.executeUpdate();
                }
            }).isInstanceOf(SQLException.class);
        }
    }

    @Test
    void repeatedMigrationExecutionShouldBeIdempotentAndTrackTimestamp(@TempDir Path tempDir) throws Exception {
        SqliteConnectionManager connectionManager = new SqliteConnectionManager(tempDir.resolve("idempotent.db"));
        MigrationRunner runner = new MigrationRunner(connectionManager);

        assertThat(runner.getAppliedVersions()).isEmpty();
        assertThat(runner.migrate()).containsExactly("V001");
        assertThat(runner.migrate()).isEmpty();
        assertThat(runner.migrate()).isEmpty();
        assertThat(runner.getAppliedVersions()).containsExactly("V001");

        try (Connection connection = connectionManager.openConnection();
                PreparedStatement stmt = connection.prepareStatement(
                        "SELECT version, applied_at FROM schema_migrations WHERE version = ?")) {
            stmt.setString(1, "V001");
            try (ResultSet rs = stmt.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("version")).isEqualTo("V001");
                assertThat(Instant.parse(rs.getString("applied_at"))).isNotNull();
            }
        }
    }

    @Test
    void migrationsShouldRunInDeterministicNumericOrder(@TempDir Path tempDir) {
        SqliteConnectionManager connectionManager = new SqliteConnectionManager(tempDir.resolve("ordered.db"));
        MigrationRunner.SqlMigration v10 = new MigrationRunner.SqlMigration(
                "V010", "ten", "INSERT INTO ordering_log (seq_version) VALUES ('V010');");
        MigrationRunner.SqlMigration v1 = new MigrationRunner.SqlMigration(
                "V001", "create", "CREATE TABLE ordering_log (seq_version TEXT NOT NULL);");
        MigrationRunner.SqlMigration v2 = new MigrationRunner.SqlMigration(
                "V002", "two", "INSERT INTO ordering_log (seq_version) VALUES ('V002');");

        MigrationRunner runner = new MigrationRunner(connectionManager, List.of(v10, v2, v1));
        List<String> applied = runner.migrate();

        assertThat(applied).containsExactly("V001", "V002", "V010");
        assertThat(runner.getAppliedVersions()).containsExactly("V001", "V002", "V010");
    }

    @Test
    void failedMigrationShouldRollBackEntireTransactionWithoutPartialSchemaOrTracking(@TempDir Path tempDir)
            throws Exception {
        SqliteConnectionManager connectionManager = new SqliteConnectionManager(tempDir.resolve("rollback.db"));
        MigrationRunner baseRunner = new MigrationRunner(connectionManager);
        assertThat(baseRunner.migrate()).containsExactly("V001");

        MigrationRunner.SqlMigration failingV2 = new MigrationRunner.SqlMigration(
                "V002",
                "broken migration",
                """
                        CREATE TABLE partial_should_rollback (id TEXT PRIMARY KEY);
                        THIS IS INVALID SQL SYNTAX;
                        """);
        MigrationRunner failingRunner = new MigrationRunner(connectionManager, List.of(failingV2));

        assertThatThrownBy(failingRunner::migrate)
                .isInstanceOf(FlowpilotException.class)
                .hasMessageContaining("V002")
                .hasCauseInstanceOf(SQLException.class);

        assertThat(failingRunner.getAppliedVersions()).containsExactly("V001");

        try (Connection connection = connectionManager.openConnection()) {
            Set<String> tables = loadSqliteObjects(connection, "table");
            assertThat(tables).doesNotContain("partial_should_rollback");
            assertThat(tables).contains("workflow_runs", "schema_migrations");
        }
    }

    @Test
    void independentTemporaryDatabasesShouldRemainIsolatedAndReleaseConnections(@TempDir Path tempDir)
            throws Exception {
        Path dbOne = tempDir.resolve("one").resolve("state.db");
        Path dbTwo = tempDir.resolve("two").resolve("state.db");

        MigrationRunner runnerOne = new MigrationRunner(new SqliteConnectionManager(dbOne));
        SqliteConnectionManager managerTwo = new SqliteConnectionManager(dbTwo);
        MigrationRunner runnerTwo = new MigrationRunner(managerTwo);

        assertThat(runnerOne.migrate()).containsExactly("V001");
        assertThat(Files.exists(dbOne)).isTrue();
        assertThat(Files.exists(dbTwo)).isFalse();
        assertThat(runnerTwo.getAppliedVersions()).isEmpty();

        assertThat(runnerTwo.migrate()).containsExactly("V001");
        assertThat(Files.exists(dbTwo)).isTrue();

        try (Connection conn = managerTwo.openConnection()) {
            assertThat(conn.isClosed()).isFalse();
        }
        assertThat(MigrationRunner.splitSqlStatements(
                "-- header comment\nCREATE TABLE a (x TEXT DEFAULT 'a;b'); /* block */ CREATE TABLE b (y INTEGER);"))
                .hasSize(2);
    }

    private static String querySingleString(Statement stmt, String sql) throws SQLException {
        try (ResultSet rs = stmt.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            return rs.getString(1);
        }
    }

    private static int querySingleInt(Statement stmt, String sql) throws SQLException {
        try (ResultSet rs = stmt.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            return rs.getInt(1);
        }
    }

    private static Set<String> loadSqliteObjects(Connection connection, String objectType) throws SQLException {
        Set<String> names = new HashSet<>();
        String sql = "SELECT name FROM sqlite_master WHERE type = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, objectType);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString("name"));
                }
            }
        }
        return names;
    }
}
