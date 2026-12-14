package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable request parameters for resuming a persisted workflow run from its latest SQLite checkpoint
 * (DOC-301, DOC-303, TASK-045).
 */
public record WorkflowResumeRequest(
        RunId runId,
        WorkflowDefinition workflow,
        TaskGraph taskGraph,
        Path workspaceRoot,
        String ownerId,
        Duration leaseTtl,
        boolean forceClaim,
        Map<String, Object> runtimeVariables,
        List<ExecutionEventListener> listeners
) {

    public WorkflowResumeRequest {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(taskGraph, "taskGraph must not be null");
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        if (ownerId == null || ownerId.isBlank()) {
            throw new IllegalArgumentException("ownerId must not be null or blank");
        }
        Objects.requireNonNull(leaseTtl, "leaseTtl must not be null");
        if (leaseTtl.isZero() || leaseTtl.isNegative()) {
            throw new IllegalArgumentException("leaseTtl must be positive: " + leaseTtl);
        }
        runtimeVariables = Map.copyOf(Objects.requireNonNull(runtimeVariables, "runtimeVariables must not be null"));
        listeners = List.copyOf(Objects.requireNonNull(listeners, "listeners must not be null"));
    }

    public static WorkflowResumeRequest of(
            RunId runId,
            WorkflowDefinition workflow,
            TaskGraph taskGraph,
            Path workspaceRoot,
            String ownerId
    ) {
        return new WorkflowResumeRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                WorkflowRunRequest.DEFAULT_LEASE_TTL,
                false,
                Map.of(),
                List.of()
        );
    }

    public WorkflowResumeRequest withForceClaim(boolean claim) {
        return new WorkflowResumeRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                leaseTtl,
                claim,
                runtimeVariables,
                listeners
        );
    }

    public WorkflowResumeRequest withListeners(List<ExecutionEventListener> customListeners) {
        return new WorkflowResumeRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                leaseTtl,
                forceClaim,
                runtimeVariables,
                customListeners
        );
    }
}
