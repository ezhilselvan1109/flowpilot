package dev.flowpilot.domain.spi;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable health-check diagnostic snapshot reported by an {@link AgentAdapter} (DOC-401).
 *
 * @param healthy   {@code true} when the adapter is ready to accept execution requests
 * @param summary   non-blank human-readable diagnostic summary
 * @param checkedAt UTC timestamp when the health check ran
 */
public record HealthStatus(
        boolean healthy,
        String summary,
        Instant checkedAt
) {

    /**
     * Validates non-blank diagnostic summary and non-null timestamp.
     */
    public HealthStatus {
        Objects.requireNonNull(summary, "summary must not be null");
        if (summary.isBlank()) {
            throw new IllegalArgumentException("summary must not be blank");
        }
        Objects.requireNonNull(checkedAt, "checkedAt must not be null");
    }

    /**
     * Creates a health snapshot stamped with {@link Instant#now()}.
     *
     * @param healthy whether the adapter is healthy
     * @param summary non-blank diagnostic summary
     */
    public HealthStatus(boolean healthy, String summary) {
        this(healthy, summary, Instant.now());
    }

    /**
     * Creates a healthy diagnostic snapshot.
     *
     * @param summary non-blank diagnostic summary
     * @return healthy {@link HealthStatus}
     */
    public static HealthStatus healthy(String summary) {
        return new HealthStatus(true, summary);
    }

    /**
     * Creates an unhealthy diagnostic snapshot.
     *
     * @param summary non-blank failure reason
     * @return unhealthy {@link HealthStatus}
     */
    public static HealthStatus unhealthy(String summary) {
        return new HealthStatus(false, summary);
    }
}
