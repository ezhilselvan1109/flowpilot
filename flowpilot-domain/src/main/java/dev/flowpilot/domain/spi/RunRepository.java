package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistence port interface for workflow run metadata and active run lease coordination
 * backed by the {@code workflow_runs} schema in DOC-205.
 *
 * <p>Design note: Because a top-level {@code WorkflowRun} domain aggregate is not part of
 * {@code DOC-203}/{@code TASK-012}, {@link RunRecord} serves as the minimal persistence projection
 * bridging {@code workflow_runs} without introducing vendor types or expanding domain scope.
 */
public interface RunRepository {

    /**
     * Persists a newly created workflow run.
     *
     * @param run run snapshot to insert
     */
    void save(RunRecord run);

    /**
     * Loads a workflow run by identifier.
     *
     * @param runId run identifier
     * @return matching run snapshot, or empty if none exists
     */
    Optional<RunRecord> findById(RunId runId);

    /**
     * Loads the most recently started or updated workflow run.
     *
     * @return latest run snapshot, or empty if no runs exist
     */
    Optional<RunRecord> findLatest();

    /**
     * Lists all persisted workflow runs ordered by start time descending.
     *
     * @return immutable or unmodifiable list of runs (never {@code null})
     */
    List<RunRecord> findAll();

    /**
     * Updates the persisted status, active task pointer, and timestamps for an existing run.
     *
     * @param runId         target run identifier
     * @param status        new workflow run status label
     * @param currentTaskId currently executing task identifier, or empty if none
     * @param updatedAt     update timestamp
     * @param completedAt   completion timestamp when terminal, or empty otherwise
     */
    void updateStatus(
            RunId runId,
            String status,
            Optional<TaskId> currentTaskId,
            Instant updatedAt,
            Optional<Instant> completedAt
    );

    /**
     * Atomically attempts to acquire, renew, or recover an active lease lock for {@code runId}.
     *
     * <p>When {@code forceClaim} is {@code false}, acquisition succeeds only when the run is unleased,
     * already owned by {@code leaseOwner}, or has a recorded expiration at or before {@code now}.
     * When {@code forceClaim} is {@code true}, stale leases with missing expiration metadata
     * ({@code lease_expires_at IS NULL}) may also be recovered, while unexpired leases held by another
     * owner remain strictly protected.
     *
     * @param runId      target run identifier
     * @param leaseOwner identifier of the CLI or engine process requesting the lease
     * @param now        current timestamp used for expiry evaluation
     * @param expiresAt  new lease expiration timestamp
     * @param forceClaim whether stale leases without expiry metadata may also be recovered
     * @return {@code true} if the lease was acquired, renewed, or recovered; {@code false} if missing or protected by another active lease
     */
    boolean tryAcquireLease(RunId runId, String leaseOwner, Instant now, Instant expiresAt, boolean forceClaim);

    /**
     * Releases the lease lock held by {@code leaseOwner} on {@code runId}.
     *
     * @param runId      target run identifier
     * @param leaseOwner identifier of the releasing owner
     */
    void releaseLease(RunId runId, String leaseOwner);

    /**
     * Minimal persistence projection matching {@code workflow_runs} columns in DOC-205.
     *
     * @param runId          workflow run identifier
     * @param projectId      project identifier
     * @param workflowId     workflow definition identifier
     * @param executionMode  configured execution mode
     * @param status         run lifecycle status
     * @param currentTaskId  optional active task identifier
     * @param leaseOwner     optional active lease owner
     * @param leaseExpiresAt optional lease expiry timestamp
     * @param startedAt      run start timestamp
     * @param updatedAt      last modification timestamp
     * @param completedAt    optional completion timestamp
     */
    record RunRecord(
            RunId runId,
            String projectId,
            String workflowId,
            ExecutionMode executionMode,
            String status,
            Optional<TaskId> currentTaskId,
            Optional<String> leaseOwner,
            Optional<Instant> leaseExpiresAt,
            Instant startedAt,
            Instant updatedAt,
            Optional<Instant> completedAt
    ) {
        public RunRecord {
            Objects.requireNonNull(runId, "runId must not be null");
            projectId = SpiValidation.requireNonBlank(projectId, "projectId");
            workflowId = SpiValidation.requireNonBlank(workflowId, "workflowId");
            Objects.requireNonNull(executionMode, "executionMode must not be null");
            status = SpiValidation.requireNonBlank(status, "status");
            Objects.requireNonNull(currentTaskId, "currentTaskId must not be null");
            Objects.requireNonNull(leaseOwner, "leaseOwner must not be null");
            Objects.requireNonNull(leaseExpiresAt, "leaseExpiresAt must not be null");
            Objects.requireNonNull(startedAt, "startedAt must not be null");
            Objects.requireNonNull(updatedAt, "updatedAt must not be null");
            Objects.requireNonNull(completedAt, "completedAt must not be null");
        }
    }
}
