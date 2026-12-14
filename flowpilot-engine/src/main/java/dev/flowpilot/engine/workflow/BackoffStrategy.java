package dev.flowpilot.engine.workflow;

/**
 * Retry delay calculation strategies configured in {@code retry_policy.backoff_strategy} (DOC-310, TASK-041).
 */
public enum BackoffStrategy {
    NONE,
    FIXED,
    LINEAR,
    EXPONENTIAL
}
