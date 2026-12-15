package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import java.util.List;
import java.util.Objects;

/**
 * Immutable retry policy configuration parsed from {@code retry_policy} (DOC-310, TASK-041).
 */
public record RetryPolicy(
        int maxRetries,
        BackoffStrategy backoffStrategy,
        int initialDelaySeconds,
        double backoffMultiplier,
        boolean injectVerificationErrors,
        boolean requireApprovalBeforeRetry,
        List<String> nonRetryableErrors
) {

    public RetryPolicy {
        if (maxRetries < 0) {
            throw new ConfigurationException("retry_policy.max_retries must be >= 0, got: " + maxRetries);
        }
        Objects.requireNonNull(backoffStrategy, "retry_policy.backoff_strategy must not be null");
        if (initialDelaySeconds < 0) {
            throw new ConfigurationException(
                    "retry_policy.initial_delay_seconds must be >= 0, got: " + initialDelaySeconds);
        }
        if (Double.isNaN(backoffMultiplier) || Double.isInfinite(backoffMultiplier) || backoffMultiplier < 1.0) {
            throw new ConfigurationException(
                    "retry_policy.backoff_multiplier must be finite and >= 1.0, got: " + backoffMultiplier);
        }
        Objects.requireNonNull(nonRetryableErrors, "retry_policy.non_retryable_errors must not be null");
        nonRetryableErrors = nonRetryableErrors.stream()
                .map(err -> {
                    if (err == null || err.isBlank()) {
                        throw new ConfigurationException("retry_policy.non_retryable_errors entries must not be blank");
                    }
                    return err.trim();
                })
                .toList();
    }
}
