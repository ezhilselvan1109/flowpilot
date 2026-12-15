package dev.flowpilot.engine.workflow;

/**
 * Operator approval actions supported by {@link ApprovalChannel} and {@link ApprovalManager}
 * (DOC-301, DOC-302, TASK-044).
 */
public enum ApprovalAction {
    APPROVE,
    REJECT,
    MODIFY_PROMPT
}
