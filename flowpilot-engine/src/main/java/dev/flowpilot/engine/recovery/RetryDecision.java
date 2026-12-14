package dev.flowpilot.engine.recovery;

import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable decision emitted by {@link RetryAndRecoveryEngine} determining retry eligibility,
 * failure classification, computed backoff delay, and next DOC-302 lifecycle status (TASK-073).
 */
public record RetryDecision(
        boolean shouldRetry,
        FailureCategory category,
        Duration backoffDelay,
        int attemptCount,
        int maxRetries,
        int nextAttemptNumber,
        TaskStatus targetStatus,
        String reason,
        String sanitizedFailureSummary,
        Optional<VerificationReport> lastVerificationReport
) {

    public RetryDecision {
        Objects.requireNonNull(category, "category must not be null");
        Objects.requireNonNull(backoffDelay, "backoffDelay must not be null");
        if (backoffDelay.isNegative()) {
            throw new IllegalArgumentException("backoffDelay must not be negative: " + backoffDelay);
        }
        if (attemptCount < 1) {
            throw new IllegalArgumentException("attemptCount must be >= 1: " + attemptCount);
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0: " + maxRetries);
        }
        Objects.requireNonNull(targetStatus, "targetStatus must not be null");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be null or blank");
        }
        Objects.requireNonNull(sanitizedFailureSummary, "sanitizedFailureSummary must not be null");
        lastVerificationReport = Objects.requireNonNull(
                lastVerificationReport, "lastVerificationReport must not be null");
    }
}
