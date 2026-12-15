package dev.flowpilot.engine.recovery;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DagValidationException;
import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.engine.workflow.BackoffStrategy;
import dev.flowpilot.engine.workflow.RetryPolicy;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Classifies task/verification failures, enforces retry budgets and non-retryable rules
 * ({@code SECURITY_VIOLATION}, {@code MISSING_BINARY}, {@code INVALID_CONFIGURATION}), computes
 * capped linear/exponential backoff delays, persists DOC-302 transitions ({@code FAILED -> RETRYING -> RUNNING}
 * or {@code FAILED -> PAUSED_FOR_INTERVENTION}), and records redacted audit events (DOC-303, TASK-073).
 */
public class RetryAndRecoveryEngine {

    public static final Duration DEFAULT_MAX_DELAY_CAP = Duration.ofMinutes(5);
    private static final Logger log = LoggerFactory.getLogger(RetryAndRecoveryEngine.class);

    /**
     * Pluggable sleep abstraction enabling deterministic zero-wait unit tests while supporting
     * real interruption-safe backoff waits in production.
     */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;

        static Sleeper blocking() {
            return duration -> {
                if (duration != null && duration.isPositive()) {
                    Thread.sleep(duration);
                }
            };
        }
    }

    /**
     * Normalized failure signal supplied to {@link RetryAndRecoveryEngine}.
     */
    public record FailureSignal(
            String errorCode,
            String message,
            boolean hintRetryable,
            boolean verificationFailure,
            boolean timedOut,
            boolean cancelled,
            Optional<Throwable> cause,
            Optional<VerificationReport> verificationReport
    ) {
        public FailureSignal {
            Objects.requireNonNull(errorCode, "errorCode must not be null");
            Objects.requireNonNull(message, "message must not be null");
            cause = Objects.requireNonNull(cause, "cause must not be null");
            verificationReport = Objects.requireNonNull(verificationReport, "verificationReport must not be null");
        }

        public static FailureSignal fromVerificationFailure(VerificationReport report) {
            Objects.requireNonNull(report, "report must not be null");
            List<String> failed = report.checks().stream()
                    .filter(c -> !c.passed())
                    .map(c -> c.checkName() + ": " + c.details())
                    .toList();
            String msg = failed.isEmpty()
                    ? "Verification failed"
                    : "Verification failed: " + String.join("; ", failed);
            return new FailureSignal(
                    "VERIFICATION_FAILED", msg, true, true, false, false, Optional.empty(), Optional.of(report));
        }

        public static FailureSignal fromExecutionError(
                String errorCode, String message, boolean retryable, Optional<Throwable> cause) {
            return new FailureSignal(
                    errorCode, message, retryable, false, false, false, cause, Optional.empty());
        }

        public static FailureSignal fromTimeout(String message) {
            return new FailureSignal(
                    "TIMEOUT", message, true, false, true, false, Optional.empty(), Optional.empty());
        }
    }

    private final ExecutionStateManager stateManager;
    private final AuditEventRepository auditEventRepository;
    private final SecretRedactor secretRedactor;
    private final Sleeper sleeper;
    private final Duration maxDelayCap;
    private final Clock clock;

    public RetryAndRecoveryEngine(
            ExecutionStateManager stateManager,
            AuditEventRepository auditEventRepository,
            Clock clock
    ) {
        this(
                stateManager,
                auditEventRepository,
                new SecretRedactor(),
                Sleeper.blocking(),
                DEFAULT_MAX_DELAY_CAP,
                clock
        );
    }

    public RetryAndRecoveryEngine(
            ExecutionStateManager stateManager,
            AuditEventRepository auditEventRepository,
            SecretRedactor secretRedactor,
            Sleeper sleeper,
            Duration maxDelayCap,
            Clock clock
    ) {
        this.stateManager = Objects.requireNonNull(stateManager, "stateManager must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
        this.maxDelayCap = Objects.requireNonNull(maxDelayCap, "maxDelayCap must not be null");
        if (maxDelayCap.isNegative()) {
            throw new IllegalArgumentException("maxDelayCap must not be negative: " + maxDelayCap);
        }
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Classifies the failure deterministically against {@code policy} and {@code effectiveMaxRetries}.
     */
    public FailureCategory classify(FailureSignal signal, RetryPolicy policy) {
        Objects.requireNonNull(signal, "signal must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        if (signal.cause().isPresent()) {
            Throwable err = signal.cause().get();
            if (err instanceof SecurityPolicyException) {
                return FailureCategory.SECURITY_VIOLATION;
            }
            if (err instanceof ConfigurationException || err instanceof DagValidationException) {
                return FailureCategory.INVALID_CONFIGURATION;
            }
        }

        String combinedUpper = (signal.errorCode() + " " + signal.message()).toUpperCase(Locale.ROOT);
        if (signal.verificationReport().isPresent()) {
            StringBuilder checkText = new StringBuilder(combinedUpper);
            for (CheckResult c : signal.verificationReport().get().checks()) {
                if (!c.passed()) {
                    checkText.append(' ').append(c.details().toUpperCase(Locale.ROOT));
                }
            }
            combinedUpper = checkText.toString();
        }

        if (combinedUpper.contains("SECURITY_VIOLATION")
                || combinedUpper.contains("SECURITY_POLICY_VIOLATION")
                || combinedUpper.contains("ESCAPES WORKSPACE ROOT")
                || combinedUpper.contains("SYMLINK ESCAPE")) {
            return FailureCategory.SECURITY_VIOLATION;
        }
        if (combinedUpper.contains("MISSING_BINARY") || combinedUpper.contains("CANNOT RUN PROGRAM")) {
            return FailureCategory.MISSING_BINARY;
        }
        if (combinedUpper.contains("INVALID_CONFIGURATION") || combinedUpper.contains("CONFIGURATION_ERROR")) {
            return FailureCategory.INVALID_CONFIGURATION;
        }
        if (signal.cancelled()) {
            return FailureCategory.CANCELLED;
        }
        if (matchesPolicyNonRetryable(policy, signal.errorCode(), combinedUpper)) {
            return FailureCategory.NON_RETRYABLE_POLICY_MATCH;
        }
        if (signal.timedOut()) {
            return FailureCategory.TIMEOUT;
        }
        if (!signal.hintRetryable()) {
            return FailureCategory.NON_RETRYABLE_POLICY_MATCH;
        }
        return signal.verificationFailure()
                ? FailureCategory.RETRYABLE_VERIFICATION
                : FailureCategory.RETRYABLE_EXECUTION;
    }

    /**
     * Evaluates retry eligibility without mutating database state or sleeping.
     */
    public RetryDecision evaluateRetry(
            FailureSignal signal,
            RetryPolicy policy,
            int attemptCount,
            int effectiveMaxRetries
    ) {
        Objects.requireNonNull(signal, "signal must not be null");
        Objects.requireNonNull(policy, "policy must not be null");
        if (attemptCount < 1) {
            throw new IllegalArgumentException("attemptCount must be >= 1: " + attemptCount);
        }
        if (effectiveMaxRetries < 0) {
            throw new IllegalArgumentException("effectiveMaxRetries must not be negative: " + effectiveMaxRetries);
        }

        FailureCategory category = classify(signal, policy);
        String redactedSummary = secretRedactor.redact(signal.message());
        int retriesUsed = attemptCount - 1;

        if (!category.isRetryableByDefault()) {
            return new RetryDecision(
                    false,
                    category,
                    Duration.ZERO,
                    attemptCount,
                    effectiveMaxRetries,
                    attemptCount,
                    TaskStatus.PAUSED_FOR_INTERVENTION,
                    "Non-retryable failure category " + category + "; escalating to PAUSED_FOR_INTERVENTION",
                    redactedSummary,
                    signal.verificationReport()
            );
        }

        if (retriesUsed >= effectiveMaxRetries) {
            return new RetryDecision(
                    false,
                    category,
                    Duration.ZERO,
                    attemptCount,
                    effectiveMaxRetries,
                    attemptCount,
                    TaskStatus.PAUSED_FOR_INTERVENTION,
                    "Retry budget exhausted (" + retriesUsed + " of " + effectiveMaxRetries
                            + " retries used); escalating to PAUSED_FOR_INTERVENTION",
                    redactedSummary,
                    signal.verificationReport()
            );
        }

        int retryOrdinal = retriesUsed + 1;
        Duration computedDelay = computeCappedDelay(policy, retryOrdinal);
        return new RetryDecision(
                true,
                category,
                computedDelay,
                attemptCount,
                effectiveMaxRetries,
                attemptCount + 1,
                TaskStatus.RETRYING,
                "Scheduling retry " + retryOrdinal + " of " + effectiveMaxRetries
                        + " after " + computedDelay.toMillis() + " ms (" + category + ")",
                redactedSummary,
                signal.verificationReport()
        );
    }

    /**
     * Persists DOC-302 recovery transitions from {@code FAILED} (either {@code FAILED -> RETRYING},
     * sleeping the capped backoff delay, and returning {@code true}, OR {@code FAILED -> PAUSED_FOR_INTERVENTION}
     * and returning {@code false}), recording a redacted audit event in SQLite.
     *
     * @throws InterruptedException if sleeping is interrupted (re-preserving thread interrupt status)
     */
    public RetryDecision applyRecoveryTransition(
            RunId runId,
            TaskId taskId,
            FailureSignal signal,
            RetryPolicy policy,
            int attemptCount,
            int effectiveMaxRetries
    ) throws InterruptedException {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");

        RetryDecision decision = evaluateRetry(signal, policy, attemptCount, effectiveMaxRetries);
        Instant now = clock.instant();

        if (decision.shouldRetry()) {
            stateManager.transitionTask(runId, taskId, TaskStatus.RETRYING, decision.reason(), now);
            recordAudit(runId, taskId, "RETRY_SCHEDULED", decision, now);
            try {
                sleeper.sleep(decision.backoffDelay());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                log.warn("Retry backoff sleep interrupted for run={} task={}", runId.value(), taskId.value());
                throw interrupted;
            }
            return decision;
        }

        stateManager.transitionTask(
                runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION, decision.reason(), now);
        recordAudit(runId, taskId, "RETRY_ESCALATED_TO_INTERVENTION", decision, now);
        return decision;
    }

    /**
     * Computes deterministic capped backoff duration for {@code retryAttempt >= 1}.
     */
    public Duration computeCappedDelay(RetryPolicy policy, int retryAttempt) {
        Objects.requireNonNull(policy, "policy must not be null");
        if (retryAttempt < 1 || policy.initialDelaySeconds() <= 0
                || policy.backoffStrategy() == BackoffStrategy.NONE) {
            return Duration.ZERO;
        }

        long baseMillis = Math.multiplyExact(policy.initialDelaySeconds(), 1000L);
        long rawMillis = switch (policy.backoffStrategy()) {
            case NONE -> 0L;
            case FIXED -> baseMillis;
            case LINEAR -> safeMultiply(baseMillis, retryAttempt);
            case EXPONENTIAL -> {
                double power = Math.pow(policy.backoffMultiplier(), retryAttempt - 1.0);
                double product = baseMillis * power;
                yield (Double.isNaN(product) || Double.isInfinite(product) || product >= Long.MAX_VALUE)
                        ? Long.MAX_VALUE
                        : Math.round(product);
            }
        };

        long capMillis = maxDelayCap.toMillis();
        return Duration.ofMillis(Math.min(rawMillis, capMillis));
    }

    private static long safeMultiply(long base, int factor) {
        try {
            return Math.multiplyExact(base, factor);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    private static boolean matchesPolicyNonRetryable(
            RetryPolicy policy, String errorCode, String combinedUpper) {
        for (String configured : policy.nonRetryableErrors()) {
            String marker = configured.toUpperCase(Locale.ROOT);
            if (errorCode.toUpperCase(Locale.ROOT).equals(marker) || combinedUpper.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private void recordAudit(
            RunId runId, TaskId taskId, String eventType, RetryDecision decision, Instant now) {
        String safeCategory = decision.category().name();
        String safeSummary = secretRedactor.redact(decision.sanitizedFailureSummary())
                .replace("\\", "\\\\")
                .replace("\"", "\\\"");
        String json = "{\"category\":\"" + safeCategory
                + "\",\"attemptCount\":" + decision.attemptCount()
                + ",\"maxRetries\":" + decision.maxRetries()
                + ",\"backoffMillis\":" + decision.backoffDelay().toMillis()
                + ",\"targetStatus\":\"" + decision.targetStatus().name()
                + "\",\"summary\":\"" + safeSummary + "\"}";
        auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                runId, Optional.of(taskId), eventType, json, now));
    }
}
