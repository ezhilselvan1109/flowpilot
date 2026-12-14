package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.sqlite.SQLiteErrorCode;

/**
 * SQLite JDBC implementation of {@link TaskExecutionRepository} covering {@code task_executions},
 * {@code execution_attempts}, {@code verification_reports}, and {@code approval_records} (DOC-205, TASK-022).
 */
public class SqliteTaskExecutionRepository implements TaskExecutionRepository {

    private final TransactionManager transactionManager;

    public SqliteTaskExecutionRepository(SqliteConnectionManager connectionManager) {
        this(new TransactionManager(connectionManager));
    }

    public SqliteTaskExecutionRepository(TransactionManager transactionManager) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
    }

    @Override
    public void saveTaskExecution(TaskRecord taskExecution) {
        Objects.requireNonNull(taskExecution, "taskExecution must not be null");
        String sql = """
                INSERT INTO task_executions (
                    run_id, task_id, phase, status, attempt_count, max_retries, last_error, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(run_id, task_id) DO UPDATE SET
                    phase = excluded.phase,
                    status = excluded.status,
                    attempt_count = excluded.attempt_count,
                    max_retries = excluded.max_retries,
                    last_error = excluded.last_error,
                    updated_at = excluded.updated_at""";
        transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, taskExecution.runId().value());
                stmt.setString(2, taskExecution.taskId().value());
                stmt.setString(3, taskExecution.phase());
                stmt.setString(4, taskExecution.status().name());
                stmt.setInt(5, taskExecution.attemptCount());
                stmt.setInt(6, taskExecution.maxRetries());
                PersistenceJson.setNullableString(stmt, 7, taskExecution.lastError().orElse(null));
                stmt.setString(8, PersistenceJson.formatInstant(taskExecution.updatedAt()));
                stmt.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public Optional<TaskRecord> findTaskExecution(RunId runId, TaskId taskId) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        String sql = """
                SELECT run_id, task_id, phase, status, attempt_count, max_retries, last_error, updated_at
                FROM task_executions
                WHERE run_id = ? AND task_id = ?""";
        return transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                stmt.setString(2, taskId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    return rs.next() ? Optional.of(mapTaskRecord(rs)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public List<TaskRecord> findTaskExecutionsByRun(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        String sql = """
                SELECT run_id, task_id, phase, status, attempt_count, max_retries, last_error, updated_at
                FROM task_executions
                WHERE run_id = ?
                ORDER BY task_id ASC""";
        return transactionManager.withConnection(connection -> {
            List<TaskRecord> results = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        results.add(mapTaskRecord(rs));
                    }
                }
            }
            return List.copyOf(results);
        });
    }

    @Override
    public void registerAttempt(AttemptRecord attempt) {
        Objects.requireNonNull(attempt, "attempt must not be null");
        String sql = """
                INSERT INTO execution_attempts (
                    attempt_id, run_id, task_id, attempt_number, idempotency_key, adapter_id,
                    prompt_hash, prompt_preview, agent_status, token_total, started_at, finished_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
        try {
            transactionManager.withConnection(connection -> {
                try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                    stmt.setString(1, attempt.attemptId());
                    stmt.setString(2, attempt.runId().value());
                    stmt.setString(3, attempt.taskId().value());
                    stmt.setInt(4, attempt.attemptNumber());
                    stmt.setString(5, attempt.idempotencyKey());
                    stmt.setString(6, attempt.adapterId());
                    stmt.setString(7, attempt.promptHash());
                    PersistenceJson.setNullableString(stmt, 8, attempt.promptPreview().orElse(null));
                    PersistenceJson.setNullableString(stmt, 9, attempt.agentStatus().orElse(null));
                    stmt.setInt(10, attempt.tokenTotal());
                    stmt.setString(11, PersistenceJson.formatInstant(attempt.startedAt()));
                    PersistenceJson.setNullableString(stmt, 12, attempt.finishedAt().map(PersistenceJson::formatInstant).orElse(null));
                    stmt.executeUpdate();
                    return null;
                }
            });
        } catch (FlowpilotException ex) {
            if (isUniqueConstraintOnIdempotencyKey(ex.getCause())) {
                throw new DuplicateSubmissionException(
                        "Duplicate submission blocked for idempotencyKey: " + attempt.idempotencyKey(),
                        ex);
            }
            throw ex;
        }
    }

    @Override
    public void completeAttempt(String attemptId, AgentOutcome outcome, Instant finishedAt) {
        if (attemptId == null || attemptId.isBlank()) {
            throw new IllegalArgumentException("attemptId must not be blank");
        }
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(finishedAt, "finishedAt must not be null");

        String agentStatus = switch (outcome) {
            case AgentOutcome.Success ignored -> "SUCCESS";
            case AgentOutcome.Failure ignored -> "FAILURE";
            case AgentOutcome.Cancelled ignored -> "CANCELLED";
        };
        Integer tokenTotal = (outcome instanceof AgentOutcome.Success success)
                ? success.usage().totalTokens()
                : null;

        String sql = tokenTotal != null
                ? "UPDATE execution_attempts SET agent_status = ?, token_total = ?, finished_at = ? WHERE attempt_id = ?"
                : "UPDATE execution_attempts SET agent_status = ?, finished_at = ? WHERE attempt_id = ?";

        int updated = transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, agentStatus);
                if (tokenTotal != null) {
                    stmt.setInt(2, tokenTotal);
                    stmt.setString(3, PersistenceJson.formatInstant(finishedAt));
                    stmt.setString(4, attemptId);
                } else {
                    stmt.setString(2, PersistenceJson.formatInstant(finishedAt));
                    stmt.setString(3, attemptId);
                }
                return stmt.executeUpdate();
            }
        });
        if (updated == 0) {
            throw new FlowpilotException("ATTEMPT_NOT_FOUND", "Execution attempt not found: " + attemptId);
        }
    }

    @Override
    public List<AttemptRecord> findAttempts(RunId runId, TaskId taskId) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        String sql = """
                SELECT attempt_id, run_id, task_id, attempt_number, idempotency_key, adapter_id,
                       prompt_hash, prompt_preview, agent_status, token_total, started_at, finished_at
                FROM execution_attempts
                WHERE run_id = ? AND task_id = ?
                ORDER BY attempt_number ASC, started_at ASC""";
        return transactionManager.withConnection(connection -> {
            List<AttemptRecord> results = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                stmt.setString(2, taskId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        results.add(mapAttemptRecord(rs));
                    }
                }
            }
            return List.copyOf(results);
        });
    }

    @Override
    public void saveVerificationReport(String reportId, String attemptId, VerificationReport report) {
        if (reportId == null || reportId.isBlank()) {
            throw new IllegalArgumentException("reportId must not be blank");
        }
        if (attemptId == null || attemptId.isBlank()) {
            throw new IllegalArgumentException("attemptId must not be blank");
        }
        Objects.requireNonNull(report, "report must not be null");

        long passedChecks = report.checks().stream().filter(CheckResult::passed).count();
        String summary = (report.passed() ? "PASSED" : "FAILED")
                + ": " + passedChecks + "/" + report.checks().size() + " checks passed";
        String detailsJson = PersistenceJson.serializeCheckResults(report.checks());

        String sql = """
                INSERT INTO verification_reports (
                    report_id, attempt_id, passed, summary, details_json, verified_at
                ) VALUES (?, ?, ?, ?, ?, ?)""";
        transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, reportId);
                stmt.setString(2, attemptId);
                stmt.setInt(3, report.passed() ? 1 : 0);
                stmt.setString(4, summary);
                stmt.setString(5, detailsJson);
                stmt.setString(6, PersistenceJson.formatInstant(report.verifiedAt()));
                stmt.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public List<VerificationReport> findVerificationReports(RunId runId, TaskId taskId) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        String sql = """
                SELECT ea.task_id, ea.attempt_number, vr.passed, vr.details_json, vr.verified_at
                FROM verification_reports vr
                INNER JOIN execution_attempts ea ON ea.attempt_id = vr.attempt_id
                WHERE ea.run_id = ? AND ea.task_id = ?
                ORDER BY ea.attempt_number ASC, vr.verified_at ASC""";
        return transactionManager.withConnection(connection -> {
            List<VerificationReport> reports = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                stmt.setString(2, taskId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        reports.add(new VerificationReport(
                                new TaskId(rs.getString("task_id")),
                                rs.getInt("attempt_number"),
                                rs.getInt("passed") == 1,
                                PersistenceJson.parseCheckResults(rs.getString("details_json")),
                                PersistenceJson.parseInstant(rs.getString("verified_at"))));
                    }
                }
            }
            return List.copyOf(reports);
        });
    }

    @Override
    public void saveApprovalDecision(ApprovalRecord approval) {
        Objects.requireNonNull(approval, "approval must not be null");
        String sql = """
                INSERT INTO approval_records (
                    approval_id, run_id, task_id, decision, decided_by, comment, decided_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?)""";
        transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, approval.approvalId());
                stmt.setString(2, approval.runId().value());
                stmt.setString(3, approval.taskId().value());
                stmt.setString(4, approval.decision());
                stmt.setString(5, approval.decidedBy());
                PersistenceJson.setNullableString(stmt, 6, approval.comment().orElse(null));
                stmt.setString(7, PersistenceJson.formatInstant(approval.decidedAt()));
                stmt.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public List<ApprovalRecord> findApprovalsByRun(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        String sql = """
                SELECT approval_id, run_id, task_id, decision, decided_by, comment, decided_at
                FROM approval_records
                WHERE run_id = ?
                ORDER BY decided_at ASC, rowid ASC""";
        return transactionManager.withConnection(connection -> {
            List<ApprovalRecord> results = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        results.add(new ApprovalRecord(
                                rs.getString("approval_id"),
                                new RunId(rs.getString("run_id")),
                                new TaskId(rs.getString("task_id")),
                                rs.getString("decision"),
                                rs.getString("decided_by"),
                                Optional.ofNullable(rs.getString("comment")),
                                PersistenceJson.parseInstant(rs.getString("decided_at"))));
                    }
                }
            }
            return List.copyOf(results);
        });
    }

    private static TaskRecord mapTaskRecord(ResultSet rs) throws SQLException {
        return new TaskRecord(
                new RunId(rs.getString("run_id")),
                new TaskId(rs.getString("task_id")),
                rs.getString("phase"),
                TaskStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"),
                rs.getInt("max_retries"),
                Optional.ofNullable(rs.getString("last_error")),
                PersistenceJson.parseInstant(rs.getString("updated_at")));
    }

    private static AttemptRecord mapAttemptRecord(ResultSet rs) throws SQLException {
        return new AttemptRecord(
                rs.getString("attempt_id"),
                new RunId(rs.getString("run_id")),
                new TaskId(rs.getString("task_id")),
                rs.getInt("attempt_number"),
                rs.getString("idempotency_key"),
                rs.getString("adapter_id"),
                rs.getString("prompt_hash"),
                Optional.ofNullable(rs.getString("prompt_preview")),
                Optional.ofNullable(rs.getString("agent_status")),
                rs.getInt("token_total"),
                PersistenceJson.parseInstant(rs.getString("started_at")),
                Optional.ofNullable(rs.getString("finished_at")).map(PersistenceJson::parseInstant));
    }

    private static boolean isUniqueConstraintOnIdempotencyKey(Throwable cause) {
        if (!(cause instanceof SQLException sqlEx)) {
            return false;
        }
        int code = sqlEx.getErrorCode();
        String message = sqlEx.getMessage() == null ? "" : sqlEx.getMessage();
        return (code == SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE.code
                || code == SQLiteErrorCode.SQLITE_CONSTRAINT.code)
                && message.contains("idempotency_key");
    }
}
