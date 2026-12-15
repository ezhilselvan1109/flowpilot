package dev.flowpilot.domain.model;

import java.util.Objects;

/**
 * Immutable outcome of an individual verification check included in a {@link VerificationReport}.
 *
 * @param checkName      unique name or label of the verification check
 * @param passed         whether the check succeeded
 * @param details        diagnostic message, output snippet, or failure detail
 * @param durationMillis execution duration in milliseconds ({@code >= 0})
 */
public record CheckResult(
        String checkName,
        boolean passed,
        String details,
        long durationMillis
) {

    /**
     * Validates check name, non-null details, and non-negative duration.
     */
    public CheckResult {
        checkName = Validation.requireNonBlank(checkName, "checkName");
        Objects.requireNonNull(details, "details must not be null");
        if (durationMillis < 0) {
            throw new IllegalArgumentException("durationMillis must not be negative: " + durationMillis);
        }
    }

    /**
     * Creates a check result with zero duration.
     *
     * @param checkName check name
     * @param passed    check result
     * @param details   diagnostic details
     */
    public CheckResult(String checkName, boolean passed, String details) {
        this(checkName, passed, details, 0L);
    }

    /**
     * Creates a passing check result.
     */
    public static CheckResult pass(String checkName, String details) {
        return new CheckResult(checkName, true, details, 0L);
    }

    /**
     * Creates a failing check result.
     */
    public static CheckResult fail(String checkName, String details) {
        return new CheckResult(checkName, false, details, 0L);
    }
}
