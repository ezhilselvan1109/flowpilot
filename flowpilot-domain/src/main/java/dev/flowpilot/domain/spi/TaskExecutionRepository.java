package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistence port interface for task execution state, idempotent execution attempts, independent
 * verification reports, and approval records mapped to DOC-205 tables.
 */
public interface TaskExecutionRepository {

    /**
     * Inserts or updates a task execution state row for a run.
     *
     * @param taskExecution task execution snapshot
     */
    void saveTaskExecution(TaskRecord taskExecution);

    /**
     * Finds a single task execution state within a workflow run.
     *
     * @param runId  workflow run identifier
     * @param taskId task identifier
     * @return matching task execution state, or empty if not registered
     */
    Optional<TaskRecord> findTaskExecution(RunId runId, TaskId taskId);

    /**
     * Lists all task execution states registered for a workflow run.
     *
     * @param runId workflow run identifier
     * @return list of task execution snapshots (never {@code null})
     */
    List<TaskRecord> findTaskExecutionsByRun(RunId runId);

    /**
     * Persists a new execution attempt enforcing {@code idempotencyKey} uniqueness.
     *
     * @param attempt attempt metadata to persist
     * @throws dev.flowpilot.domain.exception.DuplicateSubmissionException if {@code idempotencyKey} already exists
     */
    void registerAttempt(AttemptRecord attempt);

    /**
     * Updates an attempt with its terminal {@link AgentOutcome} and completion timestamp.
     *
     * @param attemptId  unique attempt identifier
     * @param outcome    sealed agent outcome
     * @param finishedAt completion timestamp
     */
    void completeAttempt(String attemptId, AgentOutcome outcome, Instant finishedAt);

    /**
     * Lists all attempts recorded for a task within a run ordered by attempt number.
     *
     * @param runId  workflow run identifier
     * @param taskId task identifier
     * @return ordered list of attempt snapshots (never {@code null})
     */
    List<AttemptRecord> findAttempts(RunId runId, TaskId taskId);

    /**
     * Persists an independent verification report associated with a specific attempt.
     *
     * @param reportId  unique report identifier
     * @param attemptId associated execution attempt identifier
     * @param report    domain verification report
     */
    void saveVerificationReport(String reportId, String attemptId, VerificationReport report);

    /**
     * Lists verification reports recorded for a task within a workflow run.
     *
     * @param runId  workflow run identifier
     * @param taskId task identifier
     * @return list of verification reports (never {@code null})
     */
    List<VerificationReport> findVerificationReports(RunId runId, TaskId taskId);

    /**
     * Persists an explicit or automatic approval decision record.
     *
     * @param approval approval decision snapshot
     */
    void saveApprovalDecision(ApprovalRecord approval);

    /**
     * Lists all approval records captured during a workflow run.
     *
     * @param runId workflow run identifier
     * @return list of approval records (never {@code null})
     */
    List<ApprovalRecord> findApprovalsByRun(RunId runId);

    /**
     * Minimal persistence projection matching {@code task_executions} in DOC-205.
     *
     * @param runId        workflow run identifier
     * @param taskId       task identifier
     * @param phase        task phase label
     * @param status       current lifecycle {@link TaskStatus}
     * @param attemptCount total attempts recorded ({@code >= 0})
     * @param maxRetries   configured retry allowance ({@code >= 0})
     * @param lastError    optional last diagnostic error message
     * @param updatedAt    last update timestamp
     */
    record TaskRecord(
            RunId runId,
            TaskId taskId,
            String phase,
            TaskStatus status,
            int attemptCount,
            int maxRetries,
            Optional<String> lastError,
            Instant updatedAt
    ) {
        public TaskRecord {
            Objects.requireNonNull(runId, "runId must not be null");
            Objects.requireNonNull(taskId, "taskId must not be null");
            phase = SpiValidation.requireNonBlank(phase, "phase");
            Objects.requireNonNull(status, "status must not be null");
            SpiValidation.requireNonNegative(attemptCount, "attemptCount");
            SpiValidation.requireNonNegative(maxRetries, "maxRetries");
            Objects.requireNonNull(lastError, "lastError must not be null");
            Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        }
    }

    /**
     * Minimal persistence projection matching {@code execution_attempts} in DOC-205.
     *
     * @param attemptId      unique attempt identifier
     * @param runId          workflow run identifier
     * @param taskId         task identifier
     * @param attemptNumber  1-based attempt number ({@code >= 1})
     * @param idempotencyKey unique key ({@code <runId>:<taskId>:<attemptNumber>})
     * @param adapterId      selected adapter identifier
     * @param promptHash     SHA-256 digest of the rendered prompt
     * @param promptPreview  optional truncated preview of the prompt
     * @param agentStatus    optional terminal outcome classification
     * @param tokenTotal     total tokens reported for the attempt ({@code >= 0})
     * @param startedAt      attempt start timestamp
     * @param finishedAt     optional attempt completion timestamp
     */
    record AttemptRecord(
            String attemptId,
            RunId runId,
            TaskId taskId,
            int attemptNumber,
            String idempotencyKey,
            String adapterId,
            String promptHash,
            Optional<String> promptPreview,
            Optional<String> agentStatus,
            int tokenTotal,
            Instant startedAt,
            Optional<Instant> finishedAt
    ) {
        public AttemptRecord {
            attemptId = SpiValidation.requireNonBlank(attemptId, "attemptId");
            Objects.requireNonNull(runId, "runId must not be null");
            Objects.requireNonNull(taskId, "taskId must not be null");
            SpiValidation.requirePositive(attemptNumber, "attemptNumber");
            idempotencyKey = SpiValidation.requireNonBlank(idempotencyKey, "idempotencyKey");
            adapterId = SpiValidation.requireNonBlank(adapterId, "adapterId");
            promptHash = SpiValidation.requireNonBlank(promptHash, "promptHash");
            Objects.requireNonNull(promptPreview, "promptPreview must not be null");
            Objects.requireNonNull(agentStatus, "agentStatus must not be null");
            SpiValidation.requireNonNegative(tokenTotal, "tokenTotal");
            Objects.requireNonNull(startedAt, "startedAt must not be null");
            Objects.requireNonNull(finishedAt, "finishedAt must not be null");
        }
    }

    /**
     * Minimal persistence projection matching {@code approval_records} in DOC-205.
     *
     * @param approvalId unique approval identifier
     * @param runId      workflow run identifier
     * @param taskId     task identifier
     * @param decision   approval decision label (e.g., {@code APPROVED}, {@code REJECTED})
     * @param decidedBy  actor or policy that rendered the decision
     * @param comment    optional operator comment or prompt modification rationale
     * @param decidedAt  decision timestamp
     */
    record ApprovalRecord(
            String approvalId,
            RunId runId,
            TaskId taskId,
            String decision,
            String decidedBy,
            Optional<String> comment,
            Instant decidedAt
    ) {
        public ApprovalRecord {
            approvalId = SpiValidation.requireNonBlank(approvalId, "approvalId");
            Objects.requireNonNull(runId, "runId must not be null");
            Objects.requireNonNull(taskId, "taskId must not be null");
            decision = SpiValidation.requireNonBlank(decision, "decision");
            decidedBy = SpiValidation.requireNonBlank(decidedBy, "decidedBy");
            Objects.requireNonNull(comment, "comment must not be null");
            Objects.requireNonNull(decidedAt, "decidedAt must not be null");
        }
    }
}
