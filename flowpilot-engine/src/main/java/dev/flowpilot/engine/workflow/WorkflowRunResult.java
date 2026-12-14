package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable summary returned after a workflow execution run completes, pauses, stops, or fails.
 */
public record WorkflowRunResult(
        RunId runId,
        String finalStatus,
        List<TaskExecutionRepository.TaskRecord> taskRecords,
        int completedCount,
        int skippedCount,
        int failedCount,
        Optional<TaskId> haltedTaskId,
        Optional<String> failureReason,
        Instant startedAt,
        Instant finishedAt
) {

    public WorkflowRunResult {
        Objects.requireNonNull(runId, "runId must not be null");
        if (finalStatus == null || finalStatus.isBlank()) {
            throw new IllegalArgumentException("finalStatus must not be null or blank");
        }
        taskRecords = List.copyOf(Objects.requireNonNull(taskRecords, "taskRecords must not be null"));
        haltedTaskId = Objects.requireNonNull(haltedTaskId, "haltedTaskId must not be null");
        failureReason = Objects.requireNonNull(failureReason, "failureReason must not be null");
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        Objects.requireNonNull(finishedAt, "finishedAt must not be null");
    }
}
