package dev.flowpilot.engine.recovery;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.VerificationReport;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * UI-agnostic event emitted whenever a task enters {@code PAUSED_FOR_INTERVENTION} so CLI or future
 * Dashboard observers can surface structured remediation guidance (ADR-012, TASK-074).
 */
public record InterventionRequiredEvent(
        TaskId taskId,
        RunId runId,
        FailureCategory failureCategory,
        String failureReason,
        int attemptCount,
        int maxRetries,
        Optional<VerificationReport> lastVerificationReport,
        String redactedDiagnostics,
        String recommendedRemediation,
        Instant occurredAt
) {

    public InterventionRequiredEvent {
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(failureCategory, "failureCategory must not be null");
        if (failureReason == null || failureReason.isBlank()) {
            throw new IllegalArgumentException("failureReason must not be null or blank");
        }
        if (attemptCount < 0) {
            throw new IllegalArgumentException("attemptCount must not be negative");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must not be negative");
        }
        lastVerificationReport = Objects.requireNonNull(
                lastVerificationReport, "lastVerificationReport must not be null");
        Objects.requireNonNull(redactedDiagnostics, "redactedDiagnostics must not be null");
        Objects.requireNonNull(recommendedRemediation, "recommendedRemediation must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }

    public static InterventionRequiredEvent fromSummary(RemediationSummary summary) {
        Objects.requireNonNull(summary, "summary must not be null");
        return new InterventionRequiredEvent(
                summary.taskId(),
                summary.runId(),
                summary.failureCategory(),
                summary.failureReason(),
                summary.attemptCount(),
                summary.maxRetries(),
                summary.lastVerificationReport(),
                summary.redactedDiagnostics(),
                summary.recommendedRemediation(),
                summary.recordedAt()
        );
    }
}
