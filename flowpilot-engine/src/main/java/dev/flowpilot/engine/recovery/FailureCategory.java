package dev.flowpilot.engine.recovery;

/**
 * Failure classifications evaluated by {@link RetryAndRecoveryEngine} to decide whether a failed
 * task attempt is eligible for automatic retry or must escalate immediately to human intervention
 * (DOC-303, TASK-073).
 */
public enum FailureCategory {
    RETRYABLE_VERIFICATION(true),
    RETRYABLE_EXECUTION(true),
    TIMEOUT(true),
    SECURITY_VIOLATION(false),
    MISSING_BINARY(false),
    INVALID_CONFIGURATION(false),
    CANCELLED(false),
    NON_RETRYABLE_POLICY_MATCH(false);

    private final boolean retryableByDefault;

    FailureCategory(boolean retryableByDefault) {
        this.retryableByDefault = retryableByDefault;
    }

    public boolean isRetryableByDefault() {
        return retryableByDefault;
    }
}
