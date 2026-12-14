package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable timeout configuration parsed from {@code timeout_policy} (DOC-310, TASK-041, TASK-043).
 */
public record TimeoutPolicy(
        int defaultTaskTimeoutSeconds,
        int verificationTimeoutSeconds,
        Optional<Integer> maxTotalRunSeconds,
        int gracefulCancelSeconds,
        TimeoutAction onTimeout
) {

    public TimeoutPolicy {
        if (defaultTaskTimeoutSeconds <= 0) {
            throw new ConfigurationException(
                    "timeout_policy.default_task_timeout_seconds must be > 0, got: " + defaultTaskTimeoutSeconds);
        }
        if (verificationTimeoutSeconds <= 0) {
            throw new ConfigurationException(
                    "timeout_policy.verification_timeout_seconds must be > 0, got: " + verificationTimeoutSeconds);
        }
        maxTotalRunSeconds = Objects.requireNonNull(maxTotalRunSeconds, "maxTotalRunSeconds must not be null");
        maxTotalRunSeconds.ifPresent(total -> {
            if (total <= 0) {
                throw new ConfigurationException("timeout_policy.max_total_run_seconds must be > 0, got: " + total);
            }
        });
        if (gracefulCancelSeconds < 0) {
            throw new ConfigurationException(
                    "timeout_policy.graceful_cancel_seconds must be >= 0, got: " + gracefulCancelSeconds);
        }
        Objects.requireNonNull(onTimeout, "timeout_policy.on_timeout must not be null");
    }
}
