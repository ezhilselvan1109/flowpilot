package dev.flowpilot.domain.model;

/**
 * Lifecycle states of a FLOWPILOT task execution as specified in DOC-302.
 */
public enum TaskStatus {
    /**
     * Task is registered, and one or more upstream dependencies remain incomplete.
     */
    PENDING,

    /**
     * All upstream dependencies are satisfied and the task is eligible for execution.
     */
    READY,

    /**
     * Task is waiting for an explicit human approval decision.
     */
    WAITING_FOR_APPROVAL,

    /**
     * Attempt idempotency lock is persisted and prompt is dispatched to an agent adapter.
     */
    SUBMITTED,

    /**
     * AI coding agent is actively executing the task.
     */
    RUNNING,

    /**
     * Verification engine is running independent checks on agent outputs.
     */
    VERIFYING,

    /**
     * Terminal success state reached strictly after independent verification passes.
     */
    COMPLETED,

    /**
     * Task execution, agent invocation, or verification failed.
     */
    FAILED,

    /**
     * Failed task scheduled for another attempt after backoff and failure context enrichment.
     */
    RETRYING,

    /**
     * Task execution halted pending human diagnosis and remediation.
     */
    PAUSED_FOR_INTERVENTION,

    /**
     * Task execution temporarily paused by operator request.
     */
    PAUSED,

    /**
     * Terminal halted state triggered by operator stop command.
     */
    STOPPED,

    /**
     * Terminal state indicating the task was bypassed via an explicit skip condition.
     */
    SKIPPED;

    /**
     * Returns whether this status is a terminal lifecycle state that cannot automatically resume.
     *
     * @return {@code true} for {@link #COMPLETED}, {@link #STOPPED}, or {@link #SKIPPED}
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == STOPPED || this == SKIPPED;
    }
}
