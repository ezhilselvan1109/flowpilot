package dev.flowpilot.engine.workflow;

/**
 * Lifecycle events emitted by {@link WorkflowEngine} during workflow execution (DOC-301, TASK-042).
 */
public enum ExecutionEventType {
    RUN_STARTED,
    RUN_PAUSED,
    RUN_RESUMED,
    RUN_COMPLETED,
    RUN_STOPPED,
    RUN_FAILED,
    TASK_TRANSITIONED,
    TASK_SKIPPED,
    APPROVAL_REQUESTED,
    APPROVAL_DECIDED,
    ATTEMPT_STARTED,
    ATTEMPT_FINISHED,
    VERIFICATION_COMPLETED,
    TASK_TIMED_OUT,
    RETRY_SCHEDULED
}
