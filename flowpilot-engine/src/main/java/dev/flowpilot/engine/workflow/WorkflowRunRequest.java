package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.engine.recovery.InterventionListener;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable input specification for starting a sequential workflow execution run.
 */
public record WorkflowRunRequest(
        Optional<RunId> runId,
        WorkflowDefinition workflow,
        TaskGraph taskGraph,
        Path workspaceRoot,
        String projectId,
        String ownerId,
        Duration leaseTtl,
        Map<String, Object> runtimeVariables,
        List<ExecutionEventListener> listeners,
        List<InterventionListener> interventionListeners
) {

    public static final Duration DEFAULT_LEASE_TTL = Duration.ofMinutes(10);

    public WorkflowRunRequest(
            Optional<RunId> runId,
            WorkflowDefinition workflow,
            TaskGraph taskGraph,
            Path workspaceRoot,
            String projectId,
            String ownerId,
            Duration leaseTtl,
            Map<String, Object> runtimeVariables,
            List<ExecutionEventListener> listeners
    ) {
        this(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                projectId,
                ownerId,
                leaseTtl,
                runtimeVariables,
                listeners,
                List.of()
        );
    }

    public WorkflowRunRequest {
        runId = Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(taskGraph, "taskGraph must not be null");
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        if (projectId == null || projectId.isBlank()) {
            throw new IllegalArgumentException("projectId must not be null or blank");
        }
        if (ownerId == null || ownerId.isBlank()) {
            throw new IllegalArgumentException("ownerId must not be null or blank");
        }
        Objects.requireNonNull(leaseTtl, "leaseTtl must not be null");
        if (leaseTtl.isZero() || leaseTtl.isNegative()) {
            throw new IllegalArgumentException("leaseTtl must be positive: " + leaseTtl);
        }
        runtimeVariables = Map.copyOf(Objects.requireNonNull(runtimeVariables, "runtimeVariables must not be null"));
        listeners = List.copyOf(Objects.requireNonNull(listeners, "listeners must not be null"));
        interventionListeners = List.copyOf(
                Objects.requireNonNull(interventionListeners, "interventionListeners must not be null"));
    }

    public static WorkflowRunRequest of(
            WorkflowDefinition workflow,
            TaskGraph taskGraph,
            Path workspaceRoot,
            String projectId,
            String ownerId
    ) {
        return new WorkflowRunRequest(
                Optional.empty(),
                workflow,
                taskGraph,
                workspaceRoot,
                projectId,
                ownerId,
                DEFAULT_LEASE_TTL,
                Map.of(),
                List.of(),
                List.of()
        );
    }

    public WorkflowRunRequest withRunId(RunId customRunId) {
        return new WorkflowRunRequest(
                Optional.of(customRunId),
                workflow,
                taskGraph,
                workspaceRoot,
                projectId,
                ownerId,
                leaseTtl,
                runtimeVariables,
                listeners,
                interventionListeners
        );
    }

    public WorkflowRunRequest withListeners(List<ExecutionEventListener> customListeners) {
        return new WorkflowRunRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                projectId,
                ownerId,
                leaseTtl,
                runtimeVariables,
                customListeners,
                interventionListeners
        );
    }

    public WorkflowRunRequest withInterventionListeners(List<InterventionListener> customInterventionListeners) {
        return new WorkflowRunRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                projectId,
                ownerId,
                leaseTtl,
                runtimeVariables,
                listeners,
                customInterventionListeners
        );
    }
}
