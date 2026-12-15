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
 * Immutable request parameters for resuming a persisted workflow run from its latest SQLite checkpoint
 * (DOC-301, DOC-303, TASK-045, TASK-074).
 */
public record WorkflowResumeRequest(
        RunId runId,
        WorkflowDefinition workflow,
        TaskGraph taskGraph,
        Path workspaceRoot,
        String ownerId,
        Duration leaseTtl,
        boolean forceClaim,
        boolean resetRetries,
        Optional<String> remediationNote,
        Map<String, Object> runtimeVariables,
        List<ExecutionEventListener> listeners,
        List<InterventionListener> interventionListeners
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
        remediationNote = Objects.requireNonNull(remediationNote, "remediationNote must not be null");
        runtimeVariables = Map.copyOf(Objects.requireNonNull(runtimeVariables, "runtimeVariables must not be null"));
        listeners = List.copyOf(Objects.requireNonNull(listeners, "listeners must not be null"));
        interventionListeners = List.copyOf(
                Objects.requireNonNull(interventionListeners, "interventionListeners must not be null"));
    }

    public WorkflowResumeRequest(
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
        this(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                leaseTtl,
                forceClaim,
                false,
                Optional.empty(),
                runtimeVariables,
                listeners,
                List.of()
        );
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
                false,
                Optional.empty(),
                Map.of(),
                List.of(),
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
                resetRetries,
                remediationNote,
                runtimeVariables,
                listeners,
                interventionListeners
        );
    }

    public WorkflowResumeRequest withResetRetries(boolean reset) {
        return new WorkflowResumeRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                leaseTtl,
                forceClaim,
                reset,
                remediationNote,
                runtimeVariables,
                listeners,
                interventionListeners
        );
    }

    public WorkflowResumeRequest withRemediationNote(String note) {
        return new WorkflowResumeRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                leaseTtl,
                forceClaim,
                resetRetries,
                Optional.ofNullable(note).filter(s -> !s.isBlank()),
                runtimeVariables,
                listeners,
                interventionListeners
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
                resetRetries,
                remediationNote,
                runtimeVariables,
                customListeners,
                interventionListeners
        );
    }

    public WorkflowResumeRequest withInterventionListeners(List<InterventionListener> extraListeners) {
        return new WorkflowResumeRequest(
                runId,
                workflow,
                taskGraph,
                workspaceRoot,
                ownerId,
                leaseTtl,
                forceClaim,
                resetRetries,
                remediationNote,
                runtimeVariables,
                listeners,
                extraListeners
        );
    }
}
