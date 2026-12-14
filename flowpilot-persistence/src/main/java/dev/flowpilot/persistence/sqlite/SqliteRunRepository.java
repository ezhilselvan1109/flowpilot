package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.spi.RunRepository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * SQLite JDBC implementation of {@link RunRepository} backed by the {@code workflow_runs} table
 * specified in DOC-205 (TASK-022).
 */
public class SqliteRunRepository implements RunRepository {

    private final TransactionManager transactionManager;

    public SqliteRunRepository(SqliteConnectionManager connectionManager) {
        this(new TransactionManager(connectionManager));
    }

    public SqliteRunRepository(TransactionManager transactionManager) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
    }

    @Override
    public void save(RunRecord run) {
        Objects.requireNonNull(run, "run must not be null");
        String sql = """
                INSERT INTO workflow_runs (
                    run_id, project_id, workflow_id, execution_mode, status,
                    current_task_id, lease_owner, lease_expires_at, started_at, updated_at, completed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
        transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, run.runId().value());
                stmt.setString(2, run.projectId());
                stmt.setString(3, run.workflowId());
                stmt.setString(4, run.executionMode().name());
                stmt.setString(5, run.status());
                PersistenceJson.setNullableString(stmt, 6, run.currentTaskId().map(TaskId::value).orElse(null));
                PersistenceJson.setNullableString(stmt, 7, run.leaseOwner().orElse(null));
                PersistenceJson.setNullableString(stmt, 8, run.leaseExpiresAt().map(PersistenceJson::formatInstant).orElse(null));
                stmt.setString(9, PersistenceJson.formatInstant(run.startedAt()));
                stmt.setString(10, PersistenceJson.formatInstant(run.updatedAt()));
                PersistenceJson.setNullableString(stmt, 11, run.completedAt().map(PersistenceJson::formatInstant).orElse(null));
                stmt.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public Optional<RunRecord> findById(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        String sql = """
                SELECT run_id, project_id, workflow_id, execution_mode, status,
                       current_task_id, lease_owner, lease_expires_at, started_at, updated_at, completed_at
                FROM workflow_runs
                WHERE run_id = ?""";
        return transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    return rs.next() ? Optional.of(mapRunRecord(rs)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public Optional<RunRecord> findLatest() {
        String sql = """
                SELECT run_id, project_id, workflow_id, execution_mode, status,
                       current_task_id, lease_owner, lease_expires_at, started_at, updated_at, completed_at
                FROM workflow_runs
                ORDER BY updated_at DESC, started_at DESC, rowid DESC
                LIMIT 1""";
        return transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql);
                    ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRunRecord(rs)) : Optional.empty();
            }
        });
    }

    @Override
    public List<RunRecord> findAll() {
        String sql = """
                SELECT run_id, project_id, workflow_id, execution_mode, status,
                       current_task_id, lease_owner, lease_expires_at, started_at, updated_at, completed_at
                FROM workflow_runs
                ORDER BY started_at DESC, rowid DESC""";
        return transactionManager.withConnection(connection -> {
            List<RunRecord> results = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql);
                    ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRunRecord(rs));
                }
            }
            return List.copyOf(results);
        });
    }

    @Override
    public void updateStatus(
            RunId runId,
            String status,
            Optional<TaskId> currentTaskId,
            Instant updatedAt,
            Optional<Instant> completedAt
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("status must not be blank");
        }
        Objects.requireNonNull(currentTaskId, "currentTaskId must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        Objects.requireNonNull(completedAt, "completedAt must not be null");

        String sql = """
                UPDATE workflow_runs
                SET status = ?, current_task_id = ?, updated_at = ?, completed_at = ?
                WHERE run_id = ?""";
        int updated = transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, status);
                PersistenceJson.setNullableString(stmt, 2, currentTaskId.map(TaskId::value).orElse(null));
                stmt.setString(3, PersistenceJson.formatInstant(updatedAt));
                PersistenceJson.setNullableString(stmt, 4, completedAt.map(PersistenceJson::formatInstant).orElse(null));
                stmt.setString(5, runId.value());
                return stmt.executeUpdate();
            }
        });
        if (updated == 0) {
            throw new FlowpilotException("RUN_NOT_FOUND", "Workflow run not found: " + runId.value());
        }
    }

    @Override
    public boolean tryAcquireLease(
            RunId runId,
            String leaseOwner,
            Instant now,
            Instant expiresAt,
            boolean forceClaim
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        if (leaseOwner == null || leaseOwner.isBlank()) {
            throw new IllegalArgumentException("leaseOwner must not be blank");
        }
        Objects.requireNonNull(now, "now must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");

        String sql = forceClaim
                ? """
                    UPDATE workflow_runs
                    SET lease_owner = ?, lease_expires_at = ?, updated_at = ?
                    WHERE run_id = ?
                      AND (lease_owner IS NULL
                           OR lease_owner = ?
                           OR lease_expires_at IS NULL
                           OR lease_expires_at <= ?)"""
                : """
                    UPDATE workflow_runs
                    SET lease_owner = ?, lease_expires_at = ?, updated_at = ?
                    WHERE run_id = ?
                      AND (lease_owner IS NULL
                           OR lease_owner = ?
                           OR (lease_expires_at IS NOT NULL AND lease_expires_at <= ?))""";

        return transactionManager.inTransaction(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                String formattedNow = PersistenceJson.formatInstant(now);
                stmt.setString(1, leaseOwner);
                stmt.setString(2, PersistenceJson.formatInstant(expiresAt));
                stmt.setString(3, formattedNow);
                stmt.setString(4, runId.value());
                stmt.setString(5, leaseOwner);
                stmt.setString(6, formattedNow);
                return stmt.executeUpdate() == 1;
            }
        });
    }

    @Override
    public void releaseLease(RunId runId, String leaseOwner) {
        Objects.requireNonNull(runId, "runId must not be null");
        if (leaseOwner == null || leaseOwner.isBlank()) {
            throw new IllegalArgumentException("leaseOwner must not be blank");
        }
        String sql = """
                UPDATE workflow_runs
                SET lease_owner = NULL, lease_expires_at = NULL, updated_at = ?
                WHERE run_id = ? AND lease_owner = ?""";
        transactionManager.inTransactionVoid(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, PersistenceJson.formatInstant(Instant.now()));
                stmt.setString(2, runId.value());
                stmt.setString(3, leaseOwner);
                stmt.executeUpdate();
            }
        });
    }

    private static RunRecord mapRunRecord(ResultSet rs) throws SQLException {
        Optional<TaskId> currentTask = Optional.ofNullable(rs.getString("current_task_id")).map(TaskId::new);
        Optional<String> owner = Optional.ofNullable(rs.getString("lease_owner"));
        Optional<Instant> expiresAt = Optional.ofNullable(rs.getString("lease_expires_at"))
                .map(PersistenceJson::parseInstant);
        Optional<Instant> completedAt = Optional.ofNullable(rs.getString("completed_at"))
                .map(PersistenceJson::parseInstant);

        return new RunRecord(
                new RunId(rs.getString("run_id")),
                rs.getString("project_id"),
                rs.getString("workflow_id"),
                ExecutionMode.valueOf(rs.getString("execution_mode")),
                rs.getString("status"),
                currentTask,
                owner,
                expiresAt,
                PersistenceJson.parseInstant(rs.getString("started_at")),
                PersistenceJson.parseInstant(rs.getString("updated_at")),
                completedAt);
    }
}
