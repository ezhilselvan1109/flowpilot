package dev.flowpilot.engine.workflow;

/**
 * Workflow-level approval policy modes configured in {@code approval_policy.mode} (DOC-310, TASK-041).
 */
public enum ApprovalMode {
    MANUAL,
    AUTOMATIC,
    HYBRID,
    RESPECT_TASK_EXECUTION_MODE
}
