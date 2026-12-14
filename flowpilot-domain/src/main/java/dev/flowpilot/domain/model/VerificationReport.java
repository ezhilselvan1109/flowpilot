package dev.flowpilot.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Immutable aggregate report produced by independent task verification (DOC-203, DOC-303).
 *
 * @param taskId        verified task identifier
 * @param attemptNumber 1-based execution attempt number
 * @param passed        overall verification status; cannot be {@code true} if any check failed
 * @param checks        immutable list of individual check results
 * @param verifiedAt    timestamp when verification finished
 */
public record VerificationReport(
        TaskId taskId,
        int attemptNumber,
        boolean passed,
        List<CheckResult> checks,
        Instant verifiedAt
) {

    /**
     * Enforces report invariants, defensive copying of checks, and zero-trust consistency.
     */
    public VerificationReport {
        Objects.requireNonNull(taskId, "taskId must not be null");
        Validation.requirePositive(attemptNumber, "attemptNumber");
        checks = List.copyOf(Objects.requireNonNull(checks, "checks must not be null"));
        Objects.requireNonNull(verifiedAt, "verifiedAt must not be null");
        if (passed && checks.stream().anyMatch(check -> !check.passed())) {
            throw new IllegalArgumentException(
                    "VerificationReport cannot be marked passed when one or more checks failed");
        }
    }

    /**
     * Builds a {@link VerificationReport} computing {@code passed} automatically from non-empty checks.
     *
     * @param taskId        task identifier
     * @param attemptNumber attempt number ({@code >= 1})
     * @param checks        list of check results
     * @param verifiedAt    completion timestamp
     * @return verified report marked passed only when at least one check ran and all checks passed
     */
    public static VerificationReport fromChecks(
            TaskId taskId,
            int attemptNumber,
            List<CheckResult> checks,
            Instant verifiedAt
    ) {
        Objects.requireNonNull(checks, "checks must not be null");
        List<CheckResult> copied = List.copyOf(checks);
        boolean allPassed = !copied.isEmpty() && copied.stream().allMatch(CheckResult::passed);
        return new VerificationReport(taskId, attemptNumber, allPassed, copied, verifiedAt);
    }
}
