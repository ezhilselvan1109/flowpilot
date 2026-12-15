package dev.flowpilot.engine.workflow;

import java.time.Duration;

/**
 * Pluggable wait strategy executed between retry attempts, allowing production runs to honor
 * computed backoff durations while unit tests execute retry backoff logic deterministically without sleeping.
 */
@FunctionalInterface
public interface RetryDelayStrategy {

    /**
     * Waits for the computed retry backoff duration.
     *
     * @param delay non-negative computed backoff duration
     * @throws InterruptedException if waiting is interrupted
     */
    void await(Duration delay) throws InterruptedException;

    /**
     * Computes deterministic backoff delay for a retry attempt number ({@code retryAttempt >= 1}).
     */
    static Duration computeDelay(RetryPolicy policy, int retryAttempt) {
        if (retryAttempt < 1 || policy.initialDelaySeconds() <= 0
                || policy.backoffStrategy() == BackoffStrategy.NONE) {
            return Duration.ZERO;
        }
        long baseMillis = policy.initialDelaySeconds() * 1000L;
        return switch (policy.backoffStrategy()) {
            case NONE -> Duration.ZERO;
            case FIXED -> Duration.ofMillis(baseMillis);
            case LINEAR -> Duration.ofMillis(Math.multiplyExact(baseMillis, retryAttempt));
            case EXPONENTIAL -> {
                double factor = Math.pow(policy.backoffMultiplier(), retryAttempt - 1.0);
                double raw = baseMillis * factor;
                long capped = raw >= Long.MAX_VALUE ? Long.MAX_VALUE : Math.round(raw);
                yield Duration.ofMillis(capped);
            }
        };
    }

    /**
     * Default sleeper using {@link Thread#sleep(Duration)} when {@code delay.isPositive()}.
     */
    static RetryDelayStrategy blockingSleeper() {
        return delay -> {
            if (delay != null && delay.isPositive()) {
                Thread.sleep(delay);
            }
        };
    }
}
