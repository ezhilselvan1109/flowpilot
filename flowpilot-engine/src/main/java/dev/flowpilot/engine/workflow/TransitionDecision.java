package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.TaskId;
import java.util.Objects;
import java.util.Optional;

/**
 * Outcome of evaluating workflow or task-level conditional transitions (DOC-301, TASK-043).
 */
public record TransitionDecision(
        Action action,
        Optional<TaskId> targetTaskId,
        String reason
) {

    /**
     * Supported control-flow actions following condition evaluation.
     */
    public enum Action {
        PROCEED,
        SKIP_TASK,
        RETRY_TASK,
        PAUSE_FOR_INTERVENTION,
        SKIP_REMAINING,
        HALT_WORKFLOW,
        JUMP_TO_TASK
    }

    public TransitionDecision {
        Objects.requireNonNull(action, "action must not be null");
        targetTaskId = Objects.requireNonNull(targetTaskId, "targetTaskId must not be null");
        if (action == Action.JUMP_TO_TASK && targetTaskId.isEmpty()) {
            throw new IllegalArgumentException("targetTaskId is required for JUMP_TO_TASK");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be null or blank");
        }
    }

    public static TransitionDecision proceed(String reason) {
        return new TransitionDecision(Action.PROCEED, Optional.empty(), reason);
    }

    public static TransitionDecision skipTask(String reason) {
        return new TransitionDecision(Action.SKIP_TASK, Optional.empty(), reason);
    }

    public static TransitionDecision retryTask(String reason) {
        return new TransitionDecision(Action.RETRY_TASK, Optional.empty(), reason);
    }

    public static TransitionDecision pauseForIntervention(String reason) {
        return new TransitionDecision(Action.PAUSE_FOR_INTERVENTION, Optional.empty(), reason);
    }

    public static TransitionDecision skipRemaining(String reason) {
        return new TransitionDecision(Action.SKIP_REMAINING, Optional.empty(), reason);
    }

    public static TransitionDecision haltWorkflow(String reason) {
        return new TransitionDecision(Action.HALT_WORKFLOW, Optional.empty(), reason);
    }

    public static TransitionDecision jumpToTask(TaskId targetTaskId, String reason) {
        return new TransitionDecision(Action.JUMP_TO_TASK, Optional.of(targetTaskId), reason);
    }
}
