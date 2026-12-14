package dev.flowpilot.engine.workflow;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable failure-handling policy parsed from {@code failure_handling} (DOC-310, TASK-041).
 */
public record FailureHandlingPolicy(
        Optional<String> onApprovalRejected,
        Optional<String> onVerificationFailure,
        Optional<String> onRetriesExhausted,
        Optional<String> onAdapterUnavailable,
        Optional<String> onSecurityViolation,
        boolean preserveCheckpointOnFailure
) {

    public FailureHandlingPolicy {
        onApprovalRejected = normalizeOptional(onApprovalRejected);
        onVerificationFailure = normalizeOptional(onVerificationFailure);
        onRetriesExhausted = normalizeOptional(onRetriesExhausted);
        onAdapterUnavailable = normalizeOptional(onAdapterUnavailable);
        onSecurityViolation = normalizeOptional(onSecurityViolation);
    }

    private static Optional<String> normalizeOptional(Optional<String> value) {
        Objects.requireNonNull(value, "Failure handling optionals must not be null");
        return value.map(String::trim).filter(s -> !s.isBlank());
    }
}
