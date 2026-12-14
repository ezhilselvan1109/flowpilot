package dev.flowpilot.engine.workflow;

/**
 * Immutable workflow completion invariants parsed from {@code completion_conditions} (DOC-310, TASK-041).
 */
public record CompletionConditions(
        boolean requireAllTasksCompletedOrSkipped,
        boolean requireIndependentVerificationPass,
        boolean forbidDirectRunningToCompleted,
        boolean requireAuditApprovalRecord
) {
}
