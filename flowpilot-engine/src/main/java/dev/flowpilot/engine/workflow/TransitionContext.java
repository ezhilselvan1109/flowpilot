package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only runtime snapshot passed into {@link TransitionEvaluator} when evaluating
 * {@code skip_if}, {@code on_success}, {@code on_failure}, and {@code on_timeout} rules.
 */
public record TransitionContext(
        Path workspaceRoot,
        Map<String, Object> runtimeVariables,
        Map<TaskId, TaskStatus> taskStatuses
) {

    public TransitionContext {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        runtimeVariables = Map.copyOf(Objects.requireNonNull(runtimeVariables, "runtimeVariables must not be null"));
        taskStatuses = Map.copyOf(Objects.requireNonNull(taskStatuses, "taskStatuses must not be null"));
    }
}
