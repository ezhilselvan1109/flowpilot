package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Append-only SQLite JDBC implementation of {@link AuditEventRepository} enforcing structural
 * {@link SecretRedactor} sanitization prior to persisting audit payloads (TASK-022).
 */
public class SqliteAuditEventRepository implements AuditEventRepository {

    private final TransactionManager transactionManager;
    private final SecretRedactor secretRedactor;

    public SqliteAuditEventRepository(SqliteConnectionManager connectionManager) {
        this(new TransactionManager(connectionManager), new SecretRedactor());
    }

    public SqliteAuditEventRepository(TransactionManager transactionManager) {
        this(transactionManager, new SecretRedactor());
    }

    public SqliteAuditEventRepository(TransactionManager transactionManager, SecretRedactor secretRedactor) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
    }

    @Override
    public void append(AuditEventRecord event) {
        Objects.requireNonNull(event, "event must not be null");
        String sanitizedPayload = PersistenceJson.redactJsonPayload(event.payloadJson(), secretRedactor);

        String sql = """
                INSERT INTO audit_events (run_id, task_id, event_type, payload_json, created_at)
                VALUES (?, ?, ?, ?, ?)""";
        transactionManager.withConnection(connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, event.runId().value());
                Optional<TaskId> taskId = event.taskId();
                if (taskId.isPresent()) {
                    stmt.setString(2, taskId.get().value());
                } else {
                    stmt.setNull(2, Types.VARCHAR);
                }
                stmt.setString(3, event.eventType());
                stmt.setString(4, sanitizedPayload);
                stmt.setString(5, PersistenceJson.formatInstant(event.createdAt()));
                stmt.executeUpdate();
                return null;
            }
        });
    }

    @Override
    public List<AuditEventRecord> findByRunId(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        String sql = """
                SELECT event_id, run_id, task_id, event_type, payload_json, created_at
                FROM audit_events
                WHERE run_id = ?
                ORDER BY created_at ASC, event_id ASC""";
        return transactionManager.withConnection(connection -> {
            List<AuditEventRecord> events = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        events.add(mapAuditEvent(rs));
                    }
                }
            }
            return List.copyOf(events);
        });
    }

    @Override
    public List<AuditEventRecord> findByRunIdAndTaskId(RunId runId, TaskId taskId) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        String sql = """
                SELECT event_id, run_id, task_id, event_type, payload_json, created_at
                FROM audit_events
                WHERE run_id = ? AND task_id = ?
                ORDER BY created_at ASC, event_id ASC""";
        return transactionManager.withConnection(connection -> {
            List<AuditEventRecord> events = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, runId.value());
                stmt.setString(2, taskId.value());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        events.add(mapAuditEvent(rs));
                    }
                }
            }
            return List.copyOf(events);
        });
    }

    private static AuditEventRecord mapAuditEvent(ResultSet rs) throws SQLException {
        long rawEventId = rs.getLong("event_id");
        Optional<Long> eventId = rs.wasNull() ? Optional.empty() : Optional.of(rawEventId);
        Optional<TaskId> taskId = Optional.ofNullable(rs.getString("task_id")).map(TaskId::new);

        return new AuditEventRecord(
                eventId,
                new RunId(rs.getString("run_id")),
                taskId,
                rs.getString("event_type"),
                rs.getString("payload_json"),
                PersistenceJson.parseInstant(rs.getString("created_at")));
    }
}
