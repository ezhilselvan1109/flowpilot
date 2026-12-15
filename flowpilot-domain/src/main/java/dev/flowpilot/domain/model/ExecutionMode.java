package dev.flowpilot.domain.model;

/**
 * Execution mode controlling whether task approval gates require manual confirmation
 * or automatic progression.
 */
public enum ExecutionMode {
    /**
     * Every task execution requires explicit human approval before submission.
     */
    MANUAL,

    /**
     * Eligible tasks proceed automatically without pausing at approval gates.
     */
    AUTOMATIC,

    /**
     * Tasks may proceed automatically unless configured rules or risk thresholds require approval.
     */
    HYBRID
}
