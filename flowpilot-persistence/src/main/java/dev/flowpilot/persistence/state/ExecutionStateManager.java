package dev.flowpilot.persistence.state;

import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.AuditEventRepository.AuditEventRecord;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository.TaskRecord;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Orchestrates validated {@link TaskStatus} lifecycle transitions, atomic task-state and audit-event
 * persistence, and checkpoint reconstruction from persisted task records (DOC-202, DOC-302, TASK-023).
 */
public class ExecutionStateManager {

    /**
     * Audit event type emitted for every persisted task lifecycle state transition.
     */
    public static final String EVENT_TYPE_TRANSITION = "TASK_STATE_TRANSITION";

    private final TransactionManager transactionManager;
    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final TaskStateMachineValidator validator;
    private final Clock clock;

    /**
     * Creates an {@link ExecutionStateManager} using the default {@link TaskStateMachineValidator}
     * and UTC system clock. All supplied components must share the same {@code transactionManager}.
     *
     * @param transactionManager      shared SQLite transaction coordinator
     * @param taskExecutionRepository task execution persistence port
     * @param auditEventRepository    audit event persistence port
     */
    public ExecutionStateManager(
            TransactionManager transactionManager,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository
    ) {
        this(transactionManager, taskExecutionRepository, auditEventRepository,
                new TaskStateMachineValidator(), Clock.systemUTC());
    }

    /**
     * Full dependency-injection constructor enabling explicit validator and clock injection.
     *
     * @param transactionManager      shared SQLite transaction coordinator
     * @param taskExecutionRepository task execution persistence port
     * @param auditEventRepository    audit event persistence port
     * @param validator               DOC-302 state transition validator
     * @param clock                   timestamp source for transition timestamps
     */
    public ExecutionStateManager(
            TransactionManager transactionManager,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            TaskStateMachineValidator validator,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Validates and atomically persists a {@link TaskStatus} transition along with its structured
     * {@value #EVENT_TYPE_TRANSITION} audit event using the configured {@link Clock}.
     *
     * @param runId    workflow run identifier
     * @param taskId   target task identifier
     * @param toStatus target task status
     * @param reason   non-blank transition reason recorded in the audit payload
     * @return persisted updated {@link TaskRecord}
     */
    public TaskRecord transitionTask(RunId runId, TaskId taskId, TaskStatus toStatus, String reason) {
        return transitionTask(runId, taskId, toStatus, reason, clock.instant());
    }

    /**
     * Validates and atomically persists a {@link TaskStatus} transition with an explicit timestamp.
     *
     * @param runId     workflow run identifier
     * @param taskId    target task identifier
     * @param toStatus  target task status
     * @param reason    non-blank transition reason recorded in the audit payload
     * @param timestamp transition timestamp persisted identically to task state and audit event
     * @return persisted updated {@link TaskRecord}
     */
    public TaskRecord transitionTask(
            RunId runId,
            TaskId taskId,
            TaskStatus toStatus,
            String reason,
            Instant timestamp
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(toStatus, "toStatus must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        if (reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
        Objects.requireNonNull(timestamp, "timestamp must not be null");

        return transactionManager.inTransaction(ignored -> {
            TaskRecord current = taskExecutionRepository.findTaskExecution(runId, taskId)
                    .orElseThrow(() -> new FlowpilotException(
                            "TASK_EXECUTION_NOT_FOUND",
                            "Task execution not found for run " + runId.value() + ", task " + taskId.value()));

            validator.validateTransition(current.status(), toStatus);

            TaskRecord updated = new TaskRecord(
                    current.runId(),
                    current.taskId(),
                    current.phase(),
                    toStatus,
                    current.attemptCount(),
                    current.maxRetries(),
                    current.lastError(),
                    timestamp);

            taskExecutionRepository.saveTaskExecution(updated);

            String payloadJson = buildTransitionPayload(
                    runId, taskId, current.status(), toStatus, reason, timestamp);
            auditEventRepository.append(AuditEventRecord.of(
                    runId,
                    Optional.of(taskId),
                    EVENT_TYPE_TRANSITION,
                    payloadJson,
                    timestamp));

            return updated;
        });
    }

    /**
     * Reconstructs the latest persisted task-state checkpoint for {@code runId} from
     * {@code task_executions} records in deterministic {@link TaskId} order.
     *
     * @param runId workflow run identifier
     * @return immutable checkpoint snapshot, or empty if no task execution records exist for the run
     */
    public Optional<WorkflowCheckpoint> loadLatestCheckpoint(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        List<TaskRecord> records = taskExecutionRepository.findTaskExecutionsByRun(runId);
        if (records.isEmpty()) {
            return Optional.empty();
        }
        List<TaskRecord> ordered = records.stream()
                .sorted(Comparator.comparing(record -> record.taskId().value()))
                .toList();
        Instant latestUpdatedAt = ordered.stream()
                .map(TaskRecord::updatedAt)
                .max(Comparator.naturalOrder())
                .orElseThrow();
        return Optional.of(new WorkflowCheckpoint(runId, ordered, latestUpdatedAt));
    }

    private static String buildTransitionPayload(
            RunId runId,
            TaskId taskId,
            TaskStatus fromStatus,
            TaskStatus toStatus,
            String reason,
            Instant timestamp
    ) {
        StringBuilder sb = new StringBuilder("{");
        appendField(sb, "runId", runId.value(), true);
        appendField(sb, "taskId", taskId.value(), false);
        appendField(sb, "fromStatus", fromStatus.name(), false);
        appendField(sb, "toStatus", toStatus.name(), false);
        appendField(sb, "reason", reason, false);
        appendField(sb, "timestamp", timestamp.toString(), false);
        sb.append('}');
        return sb.toString();
    }

    private static void appendField(StringBuilder sb, String key, String value, boolean first) {
        if (!first) {
            sb.append(',');
        }
        appendJsonString(sb, key);
        sb.append(':');
        appendJsonString(sb, value);
    }

    private static void appendJsonString(StringBuilder sb, String raw) {
        sb.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        sb.append('"');
    }

    /**
     * Immutable checkpoint snapshot reconstructed from persisted {@code task_executions} rows
     * without requiring an undocumented database table (DOC-205, TASK-023).
     *
     * @param runId          workflow run identifier
     * @param taskStates     deterministically ordered list of latest persisted task states
     * @param checkpointedAt latest {@code updatedAt} timestamp observed across {@code taskStates}
     */
    public record WorkflowCheckpoint(
            RunId runId,
            List<TaskRecord> taskStates,
            Instant checkpointedAt
    ) {
        public WorkflowCheckpoint {
            Objects.requireNonNull(runId, "runId must not be null");
            taskStates = List.copyOf(Objects.requireNonNull(taskStates, "taskStates must not be null"));
            if (taskStates.isEmpty()) {
                throw new IllegalArgumentException("taskStates must not be empty");
            }
            Objects.requireNonNull(checkpointedAt, "checkpointedAt must not be null");
        }

        /**
         * Returns the checkpointed state record for {@code taskId}, if present in this snapshot.
         *
         * @param taskId target task identifier
         * @return matching task state record, or empty if absent
         */
        public Optional<TaskRecord> stateOf(TaskId taskId) {
            Objects.requireNonNull(taskId, "taskId must not be null");
            return taskStates.stream()
                    .filter(record -> record.taskId().equals(taskId))
                    .findFirst();
        }
    }
}
