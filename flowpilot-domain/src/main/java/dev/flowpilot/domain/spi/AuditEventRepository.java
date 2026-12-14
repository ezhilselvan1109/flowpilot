package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistence port interface for append-only structured audit events backed by the
 * {@code audit_events} schema in DOC-205.
 */
public interface AuditEventRepository {

    /**
     * Appends an immutable audit event entry.
     *
     * @param event redacted audit event record to persist
     */
    void append(AuditEventRecord event);

    /**
     * Lists all audit events recorded for {@code runId} in chronological order.
     *
     * @param runId workflow run identifier
     * @return chronological list of audit events (never {@code null})
     */
    List<AuditEventRecord> findByRunId(RunId runId);

    /**
     * Lists audit events associated with a specific task inside {@code runId}.
     *
     * @param runId  workflow run identifier
     * @param taskId task identifier
     * @return chronological list of task audit events (never {@code null})
     */
    List<AuditEventRecord> findByRunIdAndTaskId(RunId runId, TaskId taskId);

    /**
     * Minimal persistence projection matching {@code audit_events} columns in DOC-205.
     *
     * @param eventId     optional database-assigned sequence ID before insert
     * @param runId       workflow run identifier
     * @param taskId      optional related task identifier
     * @param eventType   machine-readable event type name
     * @param payloadJson redacted JSON payload string
     * @param createdAt   event creation timestamp
     */
    record AuditEventRecord(
            Optional<Long> eventId,
            RunId runId,
            Optional<TaskId> taskId,
            String eventType,
            String payloadJson,
            Instant createdAt
    ) {
        public AuditEventRecord {
            Objects.requireNonNull(eventId, "eventId must not be null");
            Objects.requireNonNull(runId, "runId must not be null");
            Objects.requireNonNull(taskId, "taskId must not be null");
            eventType = SpiValidation.requireNonBlank(eventType, "eventType");
            payloadJson = SpiValidation.requireNonBlank(payloadJson, "payloadJson");
            Objects.requireNonNull(createdAt, "createdAt must not be null");
        }

        /**
         * Creates a new unpersisted audit event without a database sequence identifier.
         *
         * @param runId       workflow run identifier
         * @param taskId      optional related task identifier
         * @param eventType   event type name
         * @param payloadJson redacted JSON payload string
         * @param createdAt   event timestamp
         * @return new {@link AuditEventRecord} with empty {@code eventId}
         */
        public static AuditEventRecord of(
                RunId runId,
                Optional<TaskId> taskId,
                String eventType,
                String payloadJson,
                Instant createdAt
        ) {
            return new AuditEventRecord(Optional.empty(), runId, taskId, eventType, payloadJson, createdAt);
        }
    }
}
