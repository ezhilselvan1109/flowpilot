package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable domain event emitted during workflow orchestration for CLI, logging, or future UI observers
 * (ADR-012, TASK-042).
 */
public record ExecutionEvent(
        ExecutionEventType type,
        RunId runId,
        Optional<TaskId> taskId,
        Optional<TaskStatus> fromStatus,
        Optional<TaskStatus> toStatus,
        String message,
        Instant occurredAt
) {

    public ExecutionEvent {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        taskId = Objects.requireNonNull(taskId, "taskId must not be null");
        fromStatus = Objects.requireNonNull(fromStatus, "fromStatus must not be null");
        toStatus = Objects.requireNonNull(toStatus, "toStatus must not be null");
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be null or blank");
        }
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }

    public static ExecutionEvent runEvent(
            ExecutionEventType type, RunId runId, String message, Instant occurredAt) {
        return new ExecutionEvent(
                type, runId, Optional.empty(), Optional.empty(), Optional.empty(), message, occurredAt);
    }

    public static ExecutionEvent taskEvent(
            ExecutionEventType type,
            RunId runId,
            TaskId taskId,
            Optional<TaskStatus> fromStatus,
            Optional<TaskStatus> toStatus,
            String message,
            Instant occurredAt) {
        return new ExecutionEvent(
                type, runId, Optional.of(taskId), fromStatus, toStatus, message, occurredAt);
    }
}
