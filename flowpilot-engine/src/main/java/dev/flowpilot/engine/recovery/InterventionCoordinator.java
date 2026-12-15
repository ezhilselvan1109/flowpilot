package dev.flowpilot.engine.recovery;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Coordinates escalation to {@link TaskStatus#PAUSED_FOR_INTERVENTION}, durable persistence of
 * structured {@link RemediationSummary} records, defensive emission of {@link InterventionRequiredEvent},
 * and operator remediation resume back to {@link TaskStatus#READY} with optional retry-budget reset
 * while strictly preserving all historical attempts and verification reports (DOC-302, DOC-303, TASK-074).
 */
public class InterventionCoordinator {

    public static final String EVENT_INTERVENTION_REQUIRED = "INTERVENTION_REQUIRED";
    public static final String EVENT_INTERVENTION_RESUMED = "INTERVENTION_RESUMED";

    private static final Logger log = LoggerFactory.getLogger(InterventionCoordinator.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final ExecutionStateManager stateManager;
    private final SecretRedactor secretRedactor;
    private final List<InterventionListener> listeners;
    private final Clock clock;

    public InterventionCoordinator(
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            Clock clock
    ) {
        this(
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                new SecretRedactor(),
                List.of(),
                clock
        );
    }

    public InterventionCoordinator(
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            SecretRedactor secretRedactor,
            List<InterventionListener> listeners,
            Clock clock
    ) {
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.stateManager = Objects.requireNonNull(stateManager, "stateManager must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.listeners = List.copyOf(Objects.requireNonNull(listeners, "listeners must not be null"));
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Transitions {@code taskId} to {@link TaskStatus#PAUSED_FOR_INTERVENTION} (if currently {@code FAILED}
     * or {@code WAITING_FOR_APPROVAL}, or records remediation if already {@code PAUSED_FOR_INTERVENTION}),
     * persists a structured {@link RemediationSummary} in {@code audit_events}, and emits
     * {@link InterventionRequiredEvent}.
     */
    public RemediationSummary escalateToIntervention(
            RunId runId,
            TaskId taskId,
            FailureCategory failureCategory,
            String failureReason,
            Optional<VerificationReport> lastVerificationReport,
            List<InterventionListener> extraListeners
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(failureCategory, "failureCategory must not be null");
        Objects.requireNonNull(lastVerificationReport, "lastVerificationReport must not be null");
        Objects.requireNonNull(extraListeners, "extraListeners must not be null");

        Instant now = clock.instant();
        String safeReason = sanitizeNonBlank(failureReason, "Manual operator intervention required");

        TaskExecutionRepository.TaskRecord taskRecord = taskExecutionRepository.findTaskExecution(runId, taskId)
                .orElseThrow(() -> new ConfigurationException(
                        "Task execution record not found for run=" + runId.value() + " task=" + taskId.value()));

        if (taskRecord.status() != TaskStatus.PAUSED_FOR_INTERVENTION) {
            stateManager.transitionTask(runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION, safeReason, now);
            taskRecord = taskExecutionRepository.findTaskExecution(runId, taskId).orElse(taskRecord);
        }

        Optional<VerificationReport> resolvedReport = lastVerificationReport.isPresent()
                ? lastVerificationReport
                : findLatestVerificationReport(runId, taskId);

        String redactedDiagnostics = buildRedactedDiagnostics(safeReason, resolvedReport);
        String recommendation = recommendRemediation(failureCategory, resolvedReport);

        RemediationSummary summary = new RemediationSummary(
                taskId,
                runId,
                failureCategory,
                safeReason,
                taskRecord.attemptCount(),
                taskRecord.maxRetries(),
                resolvedReport,
                redactedDiagnostics,
                recommendation,
                now
        );

        String payloadJson = serializeSummaryJson(summary);
        auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                runId, Optional.of(taskId), EVENT_INTERVENTION_REQUIRED, payloadJson, now));

        emitEvent(InterventionRequiredEvent.fromSummary(summary), extraListeners);
        return summary;
    }

    /**
     * Resets an intervened task cleanly from {@link TaskStatus#PAUSED_FOR_INTERVENTION} back to
     * {@link TaskStatus#READY} for resumed execution and independent re-verification.
     *
     * <p>All prior rows in {@code execution_attempts} and {@code verification_reports} are preserved.
     * When {@code resetRetries} is {@code true}, {@code task_executions.max_retries} is updated to
     * {@code existingAttemptCount + baseMaxRetries} so a fresh retry budget applies while monotonic
     * attempt numbers continue preventing duplicate idempotency keys.
     */
    public TaskExecutionRepository.TaskRecord prepareForRemediationResume(
            RunId runId,
            TaskId taskId,
            boolean resetRetries,
            int baseMaxRetries,
            String operatorNote
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (baseMaxRetries < 0) {
            throw new IllegalArgumentException("baseMaxRetries must not be negative");
        }

        TaskExecutionRepository.TaskRecord current = taskExecutionRepository.findTaskExecution(runId, taskId)
                .orElseThrow(() -> new ConfigurationException(
                        "Cannot resume missing task execution: run=" + runId.value() + " task=" + taskId.value()));

        if (current.status() != TaskStatus.PAUSED_FOR_INTERVENTION) {
            throw new IllegalStateTransitionException(
                    current.status(),
                    TaskStatus.READY,
                    "Expected PAUSED_FOR_INTERVENTION status for remediation resume of "
                            + taskId.value() + ", found " + current.status());
        }

        Instant now = clock.instant();
        if (resetRetries) {
            int replenishedMaxRetries = current.attemptCount() + baseMaxRetries;
            taskExecutionRepository.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                    current.runId(),
                    current.taskId(),
                    current.phase(),
                    current.status(),
                    current.attemptCount(),
                    replenishedMaxRetries,
                    current.lastError(),
                    now
            ));
        }

        String sanitizedNote = sanitizeNonBlank(
                operatorNote,
                resetRetries
                        ? "Operator resumed intervened task with --reset-retries"
                        : "Operator resumed intervened task preserving retry history");
        TaskExecutionRepository.TaskRecord updated = stateManager.transitionTask(
                runId, taskId, TaskStatus.READY, sanitizedNote, now);

        ObjectNode auditJson = OBJECT_MAPPER.createObjectNode();
        auditJson.put("resetRetries", resetRetries);
        auditJson.put("attemptCountPreserved", updated.attemptCount());
        auditJson.put("effectiveMaxRetries", updated.maxRetries());
        auditJson.put("note", sanitizedNote);
        auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                runId, Optional.of(taskId), EVENT_INTERVENTION_RESUMED, auditJson.toString(), now));

        return updated;
    }

    /**
     * Queries the latest persisted {@link RemediationSummary} for {@code (runId, taskId)} from SQLite.
     */
    public Optional<RemediationSummary> findLatestRemediationSummary(RunId runId, TaskId taskId) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");

        List<AuditEventRepository.AuditEventRecord> events = auditEventRepository.findByRunIdAndTaskId(runId, taskId);
        for (int i = events.size() - 1; i >= 0; i--) {
            AuditEventRepository.AuditEventRecord record = events.get(i);
            if (EVENT_INTERVENTION_REQUIRED.equals(record.eventType())) {
                return Optional.of(parseSummaryJson(
                        runId, taskId, record.payloadJson(), record.createdAt()));
            }
        }
        return Optional.empty();
    }

    private Optional<VerificationReport> findLatestVerificationReport(RunId runId, TaskId taskId) {
        List<VerificationReport> reports = taskExecutionRepository.findVerificationReports(runId, taskId);
        return reports.isEmpty() ? Optional.empty() : Optional.of(reports.getLast());
    }

    private String buildRedactedDiagnostics(String safeReason, Optional<VerificationReport> reportOpt) {
        StringBuilder sb = new StringBuilder();
        sb.append("Failure reason: ").append(safeReason);
        reportOpt.ifPresent(report -> {
            sb.append("\nVerification attempt #").append(report.attemptNumber())
                    .append(" passed=").append(report.passed());
            for (CheckResult check : report.checks()) {
                if (!check.passed()) {
                    sb.append("\n- [FAIL] ")
                            .append(secretRedactor.redact(check.checkName()))
                            .append(": ")
                            .append(secretRedactor.redact(check.details()));
                }
            }
        });
        return sb.toString();
    }

    private static String recommendRemediation(
            FailureCategory category, Optional<VerificationReport> reportOpt) {
        return switch (category) {
            case SECURITY_VIOLATION ->
                    "Inspect verification commands or workspace paths violating .flowpilot/rules/security-policy.md, "
                            + "remove unsafe directives, then run resume.";
            case MISSING_BINARY ->
                    "Install the missing verification tool/executable on PATH and re-verify environment tools before resuming.";
            case INVALID_CONFIGURATION ->
                    "Fix malformed workflow, project, or task YAML/path configuration and re-validate before resuming.";
            case TIMEOUT ->
                    "Inspect slow verification or agent steps, optimize or increase timeout limits, then resume.";
            case RETRYABLE_VERIFICATION -> {
                String failingChecks = reportOpt.map(report -> report.checks().stream()
                        .filter(c -> !c.passed())
                        .map(CheckResult::checkName)
                        .distinct()
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("verification checks"))
                        .orElse("verification checks");
                yield "Fix failing workspace outputs or test failures reported in [" + failingChecks
                        + "], then resume (optionally with --reset-retries to replenish retry budget).";
            }
            case CANCELLED -> "Confirm operator stop/cancel reason and re-submit or resume when ready.";
            case RETRYABLE_EXECUTION, NON_RETRYABLE_POLICY_MATCH ->
                    "Review redacted diagnostics, resolve the underlying workspace/tooling error, and resume.";
        };
    }

    private String sanitizeNonBlank(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String redacted = secretRedactor.redact(raw.trim());
        return redacted.isBlank() ? fallback : redacted;
    }

    private String serializeSummaryJson(RemediationSummary summary) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("taskId", summary.taskId().value());
        node.put("runId", summary.runId().value());
        node.put("failureCategory", summary.failureCategory().name());
        node.put("failureReason", summary.failureReason());
        node.put("attemptCount", summary.attemptCount());
        node.put("maxRetries", summary.maxRetries());
        summary.lastVerificationReport().ifPresent(report -> {
            ObjectNode vrNode = node.putObject("lastVerificationReport");
            vrNode.put("attemptNumber", report.attemptNumber());
            vrNode.put("passed", report.passed());
            vrNode.put("verifiedAt", report.verifiedAt().toString());
        });
        node.put("redactedDiagnostics", summary.redactedDiagnostics());
        node.put("recommendedRemediation", summary.recommendedRemediation());
        node.put("recordedAt", summary.recordedAt().toString());
        return node.toString();
    }

    private RemediationSummary parseSummaryJson(
            RunId runId, TaskId taskId, String json, Instant recordedAt) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            FailureCategory category = FailureCategory.valueOf(
                    root.path("failureCategory").asText(FailureCategory.RETRYABLE_EXECUTION.name()));
            String reason = root.path("failureReason").asText("Manual operator intervention required");
            int attemptCount = root.path("attemptCount").asInt(0);
            int maxRetries = root.path("maxRetries").asInt(0);
            String diagnostics = root.path("redactedDiagnostics").asText(reason);
            String remediation = root.path("recommendedRemediation").asText("");
            Instant timestamp = root.hasNonNull("recordedAt")
                    ? Instant.parse(root.get("recordedAt").asText())
                    : recordedAt;
            Optional<VerificationReport> lastReport = findLatestVerificationReport(runId, taskId);
            return new RemediationSummary(
                    taskId,
                    runId,
                    category,
                    reason,
                    attemptCount,
                    maxRetries,
                    lastReport,
                    diagnostics,
                    remediation,
                    timestamp
            );
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            return new RemediationSummary(
                    taskId,
                    runId,
                    FailureCategory.RETRYABLE_EXECUTION,
                    sanitizeNonBlank(json, "Intervention summary unavailable"),
                    0,
                    0,
                    findLatestVerificationReport(runId, taskId),
                    sanitizeNonBlank(json, ""),
                    "",
                    recordedAt
            );
        }
    }

    private void emitEvent(InterventionRequiredEvent event, List<InterventionListener> extraListeners) {
        for (InterventionListener listener : listeners) {
            invokeListenerSafely(listener, event);
        }
        for (InterventionListener listener : extraListeners) {
            invokeListenerSafely(listener, event);
        }
    }

    private static void invokeListenerSafely(
            InterventionListener listener, InterventionRequiredEvent event) {
        try {
            listener.onInterventionRequired(event);
        } catch (RuntimeException ex) {
            log.warn("InterventionListener threw exception for run={} task={}: {}",
                    event.runId().value(), event.taskId().value(), ex.getMessage(), ex);
        }
    }
}
