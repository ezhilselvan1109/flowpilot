package dev.flowpilot.reporting;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.security.SecurityPolicyEnforcer;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Aggregates workflow run metrics, task attempt histories, token usage, verification results, and
 * redacted failure summaries from SQLite repositories into Markdown and machine-readable JSON
 * reports with boundary-validated file export (FR-026, TASK-084, ADR-010, ADR-012).
 */
public class ReportGenerator {

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private final RunRepository runRepository;
    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final SecretRedactor secretRedactor;
    private final Clock clock;

    /**
     * Supported output formats for generated execution reports.
     */
    public enum ReportFormat {
        MARKDOWN,
        JSON;

        public static ReportFormat parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return MARKDOWN;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "markdown", "md" -> MARKDOWN;
                case "json" -> JSON;
                default -> throw new ConfigurationException(
                        "Unsupported report format '" + raw + "'. Expected 'markdown' or 'json'.");
            };
        }
    }

    /**
     * Complete aggregated metrics and task details for a persisted workflow run.
     */
    public record RunReportSummary(
            String runId,
            String projectId,
            String workflowId,
            String executionMode,
            String status,
            Optional<String> currentTaskId,
            Instant startedAt,
            Instant updatedAt,
            Optional<Instant> completedAt,
            long durationMillis,
            int totalTasks,
            int completedTasks,
            int failedTasks,
            int skippedTasks,
            int pausedOrOtherTasks,
            int totalAttempts,
            int totalRetries,
            long totalTokens,
            List<TaskReportItem> tasks,
            List<String> failureSummaries,
            Instant generatedAt
    ) {
    }

    /**
     * Task-level report rollup including retries, tokens, redacted errors, attempts, and verification results.
     */
    public record TaskReportItem(
            String taskId,
            String phase,
            String status,
            int attemptCount,
            int retryCount,
            int maxRetries,
            long tokenTotal,
            Optional<String> lastError,
            List<AttemptReportItem> attempts,
            List<VerificationReportItem> verifications
    ) {
    }

    public record AttemptReportItem(
            int attemptNumber,
            String adapterId,
            Optional<String> agentStatus,
            int tokenTotal,
            Instant startedAt,
            Optional<Instant> finishedAt
    ) {
    }

    public record VerificationReportItem(
            int attemptNumber,
            boolean passed,
            List<String> failedChecks,
            Instant verifiedAt
    ) {
    }

    public ReportGenerator(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository
    ) {
        this(runRepository, taskExecutionRepository, auditEventRepository, new SecretRedactor(), Clock.systemUTC());
    }

    public ReportGenerator(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository must not be null");
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Queries persisted run, task, attempt, and verification tables and computes deterministic metrics.
     */
    public RunReportSummary aggregate(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        RunRepository.RunRecord run = runRepository.findById(runId)
                .orElseThrow(() -> new ConfigurationException("Run not found: " + runId.value()));

        List<TaskExecutionRepository.TaskRecord> taskRecords = taskExecutionRepository
                .findTaskExecutionsByRun(runId)
                .stream()
                .sorted(Comparator.comparing(TaskExecutionRepository.TaskRecord::phase)
                        .thenComparing(t -> t.taskId().value()))
                .toList();

        int completedCount = 0;
        int failedCount = 0;
        int skippedCount = 0;
        int otherCount = 0;
        int totalAttempts = 0;
        int totalRetries = 0;
        long totalTokens = 0L;

        Set<String> failureSummaries = new LinkedHashSet<>();
        List<TaskReportItem> taskItems = new ArrayList<>(taskRecords.size());

        for (TaskExecutionRepository.TaskRecord taskRecord : taskRecords) {
            TaskStatus status = taskRecord.status();
            if (status == TaskStatus.COMPLETED) {
                completedCount++;
            } else if (status == TaskStatus.FAILED) {
                failedCount++;
            } else if (status == TaskStatus.SKIPPED) {
                skippedCount++;
            } else {
                otherCount++;
            }

            List<TaskExecutionRepository.AttemptRecord> attemptRecords =
                    taskExecutionRepository.findAttempts(runId, taskRecord.taskId());
            long taskTokens = 0L;
            List<AttemptReportItem> attemptItems = new ArrayList<>(attemptRecords.size());
            for (TaskExecutionRepository.AttemptRecord attempt : attemptRecords) {
                taskTokens += attempt.tokenTotal();
                attemptItems.add(new AttemptReportItem(
                        attempt.attemptNumber(),
                        attempt.adapterId(),
                        attempt.agentStatus().map(secretRedactor::redact),
                        attempt.tokenTotal(),
                        attempt.startedAt(),
                        attempt.finishedAt()
                ));
            }

            List<VerificationReport> verReports =
                    taskExecutionRepository.findVerificationReports(runId, taskRecord.taskId());
            List<VerificationReportItem> verItems = new ArrayList<>(verReports.size());
            for (VerificationReport report : verReports) {
                List<String> failedCheckMsgs = new ArrayList<>();
                for (CheckResult check : report.checks()) {
                    if (!check.passed()) {
                        String redactedDetail = secretRedactor.redact(check.checkName())
                                + ": " + secretRedactor.redact(check.details());
                        failedCheckMsgs.add(redactedDetail);
                    }
                }
                verItems.add(new VerificationReportItem(
                        report.attemptNumber(),
                        report.passed(),
                        List.copyOf(failedCheckMsgs),
                        report.verifiedAt()
                ));
            }

            int effectiveAttempts = Math.max(taskRecord.attemptCount(), attemptRecords.size());
            int taskRetries = Math.max(0, effectiveAttempts - 1);
            totalAttempts += effectiveAttempts;
            totalRetries += taskRetries;
            totalTokens += taskTokens;

            Optional<String> redactedLastError = taskRecord.lastError()
                    .map(secretRedactor::redact)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty());
            redactedLastError.ifPresent(err ->
                    failureSummaries.add(taskRecord.taskId().value() + " [" + status + "]: " + err));

            if (!verItems.isEmpty() && !verItems.getLast().passed() && !verItems.getLast().failedChecks().isEmpty()) {
                failureSummaries.add(taskRecord.taskId().value() + " verification failure: "
                        + String.join("; ", verItems.getLast().failedChecks()));
            }

            taskItems.add(new TaskReportItem(
                    taskRecord.taskId().value(),
                    taskRecord.phase(),
                    status.name(),
                    effectiveAttempts,
                    taskRetries,
                    taskRecord.maxRetries(),
                    taskTokens,
                    redactedLastError,
                    List.copyOf(attemptItems),
                    List.copyOf(verItems)
            ));
        }

        // Also capture any redacted failure audit trail notes not already covered if failed/intervened
        for (AuditEventRepository.AuditEventRecord audit : auditEventRepository.findByRunId(runId)) {
            if ("RUN_FAILED".equals(audit.eventType())) {
                String safePayload = secretRedactor.redact(audit.payloadJson());
                failureSummaries.add("Run failure audit: " + safePayload);
            }
        }

        Instant endInstant = run.completedAt().orElse(run.updatedAt());
        long durationMillis = Math.max(0L, Duration.between(run.startedAt(), endInstant).toMillis());

        return new RunReportSummary(
                run.runId().value(),
                run.projectId(),
                run.workflowId(),
                run.executionMode().name(),
                run.status(),
                run.currentTaskId().map(id -> id.value()),
                run.startedAt(),
                run.updatedAt(),
                run.completedAt(),
                durationMillis,
                taskRecords.size(),
                completedCount,
                failedCount,
                skippedCount,
                otherCount,
                totalAttempts,
                totalRetries,
                totalTokens,
                List.copyOf(taskItems),
                List.copyOf(failureSummaries),
                clock.instant()
        );
    }

    /**
     * Generates a formatted execution report for {@code runId} in {@code format}.
     */
    public String generateReport(RunId runId, ReportFormat format) {
        Objects.requireNonNull(format, "format must not be null");
        RunReportSummary summary = aggregate(runId);
        return switch (format) {
            case MARKDOWN -> renderMarkdown(summary);
            case JSON -> renderJson(summary);
        };
    }

    /**
     * Renders a clean, structured, redacted Markdown report from {@code summary}.
     */
    public String renderMarkdown(RunReportSummary summary) {
        Objects.requireNonNull(summary, "summary must not be null");
        StringBuilder md = new StringBuilder();
        md.append("# FLOWPILOT Execution Report: ").append(summary.runId()).append("\n\n");
        md.append("## Run Summary\n\n");
        md.append("| Field | Value |\n");
        md.append("|---|---|\n");
        md.append("| Run ID | `").append(summary.runId()).append("` |\n");
        md.append("| Project | `").append(secretRedactor.redact(summary.projectId())).append("` |\n");
        md.append("| Workflow | `").append(secretRedactor.redact(summary.workflowId())).append("` |\n");
        md.append("| Mode | `").append(summary.executionMode()).append("` |\n");
        md.append("| Status | `").append(summary.status()).append("` |\n");
        md.append("| Started At | `").append(summary.startedAt()).append("` |\n");
        md.append("| Completed At | `")
                .append(summary.completedAt().map(Instant::toString).orElse("-")).append("` |\n");
        md.append("| Duration | ").append(summary.durationMillis()).append(" ms |\n\n");

        md.append("## Metrics\n\n");
        md.append("- **Total Tasks:** ").append(summary.totalTasks()).append('\n');
        md.append("- **Completed:** ").append(summary.completedTasks()).append('\n');
        md.append("- **Failed:** ").append(summary.failedTasks()).append('\n');
        md.append("- **Skipped:** ").append(summary.skippedTasks()).append('\n');
        md.append("- **Other / Paused:** ").append(summary.pausedOrOtherTasks()).append('\n');
        md.append("- **Total Attempts:** ").append(summary.totalAttempts()).append('\n');
        md.append("- **Total Retries:** ").append(summary.totalRetries()).append('\n');
        md.append("- **Total Tokens:** ").append(summary.totalTokens()).append("\n\n");

        md.append("## Task Breakdown\n\n");
        if (summary.tasks().isEmpty()) {
            md.append("_No task execution records recorded._\n\n");
        } else {
            md.append("| Task | Phase | Status | Attempts | Retries | Tokens | Verification | Last Error |\n");
            md.append("|---|---|---|---|---|---|---|---|\n");
            for (TaskReportItem task : summary.tasks()) {
                String verifyLabel = task.verifications().isEmpty()
                        ? "-"
                        : (task.verifications().getLast().passed() ? "PASS" : "FAIL");
                String errorCell = task.lastError()
                        .map(s -> sanitizeMarkdownCell(secretRedactor.redact(s)))
                        .orElse("-");
                md.append("| ").append(task.taskId())
                        .append(" | ").append(task.phase())
                        .append(" | ").append(task.status())
                        .append(" | ").append(task.attemptCount())
                        .append(" | ").append(task.retryCount())
                        .append(" | ").append(task.tokenTotal())
                        .append(" | ").append(verifyLabel)
                        .append(" | ").append(errorCell)
                        .append(" |\n");
            }
            md.append('\n');
        }

        if (!summary.failureSummaries().isEmpty()) {
            md.append("## Failure & Intervention Summaries (Redacted)\n\n");
            for (String item : summary.failureSummaries()) {
                md.append("- ").append(secretRedactor.redact(item).replace('\n', ' ')).append('\n');
            }
            md.append('\n');
        }
        return md.toString();
    }

    /**
     * Renders valid, deterministic, secret-redacted JSON matching the aggregated report metrics.
     */
    public String renderJson(RunReportSummary summary) {
        Objects.requireNonNull(summary, "summary must not be null");
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("runId", summary.runId());
        root.put("projectId", secretRedactor.redact(summary.projectId()));
        root.put("workflowId", secretRedactor.redact(summary.workflowId()));
        root.put("executionMode", summary.executionMode());
        root.put("status", summary.status());
        root.put("currentTaskId", summary.currentTaskId().orElse(null));
        root.put("startedAt", summary.startedAt().toString());
        root.put("updatedAt", summary.updatedAt().toString());
        root.put("completedAt", summary.completedAt().map(Instant::toString).orElse(null));
        root.put("durationMillis", summary.durationMillis());
        root.put("generatedAt", summary.generatedAt().toString());

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalTasks", summary.totalTasks());
        metrics.put("completedTasks", summary.completedTasks());
        metrics.put("failedTasks", summary.failedTasks());
        metrics.put("skippedTasks", summary.skippedTasks());
        metrics.put("pausedOrOtherTasks", summary.pausedOrOtherTasks());
        metrics.put("totalAttempts", summary.totalAttempts());
        metrics.put("totalRetries", summary.totalRetries());
        metrics.put("totalTokens", summary.totalTokens());
        root.put("metrics", metrics);

        List<Map<String, Object>> taskNodes = new ArrayList<>(summary.tasks().size());
        for (TaskReportItem task : summary.tasks()) {
            Map<String, Object> tNode = new LinkedHashMap<>();
            tNode.put("taskId", task.taskId());
            tNode.put("phase", task.phase());
            tNode.put("status", task.status());
            tNode.put("attemptCount", task.attemptCount());
            tNode.put("retryCount", task.retryCount());
            tNode.put("maxRetries", task.maxRetries());
            tNode.put("tokenTotal", task.tokenTotal());
            tNode.put("lastError", task.lastError().map(secretRedactor::redact).orElse(null));

            List<Map<String, Object>> attemptNodes = new ArrayList<>(task.attempts().size());
            for (AttemptReportItem attempt : task.attempts()) {
                Map<String, Object> aNode = new LinkedHashMap<>();
                aNode.put("attemptNumber", attempt.attemptNumber());
                aNode.put("adapterId", attempt.adapterId());
                aNode.put("agentStatus", attempt.agentStatus().orElse(null));
                aNode.put("tokenTotal", attempt.tokenTotal());
                aNode.put("startedAt", attempt.startedAt().toString());
                aNode.put("finishedAt", attempt.finishedAt().map(Instant::toString).orElse(null));
                attemptNodes.add(aNode);
            }
            tNode.put("attempts", attemptNodes);

            List<Map<String, Object>> verificationNodes = new ArrayList<>(task.verifications().size());
            for (VerificationReportItem ver : task.verifications()) {
                Map<String, Object> vNode = new LinkedHashMap<>();
                vNode.put("attemptNumber", ver.attemptNumber());
                vNode.put("passed", ver.passed());
                vNode.put("failedChecks", ver.failedChecks());
                vNode.put("verifiedAt", ver.verifiedAt().toString());
                verificationNodes.add(vNode);
            }
            tNode.put("verifications", verificationNodes);
            taskNodes.add(tNode);
        }
        root.put("tasks", taskNodes);
        root.put("failureSummaries", summary.failureSummaries().stream().map(secretRedactor::redact).toList());

        try {
            return JSON_MAPPER.writeValueAsString(root);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed serializing run report JSON", ex);
        }
    }

    /**
     * Validates an output file path against workspace containment rules while optionally allowing
     * explicitly authorized external paths via {@link SecurityPolicyEnforcer}.
     */
    public Path validateOutputPath(ProjectConfig config, Path requestedOut, boolean allowExplicitExternal) {
        Objects.requireNonNull(config, "config must not be null");
        SecurityPolicyEnforcer enforcer = SecurityPolicyEnforcer.fromProjectConfig(config, secretRedactor);
        return enforcer.enforceOutputPath(requestedOut, allowExplicitExternal);
    }

    /**
     * Generates and writes a report file safely to a security-validated destination path.
     */
    public Path writeReportFile(
            ProjectConfig config,
            RunId runId,
            ReportFormat format,
            Path requestedOut,
            boolean allowExplicitExternal
    ) throws IOException {
        Path safeTarget = validateOutputPath(config, requestedOut, allowExplicitExternal);
        String rendered = generateReport(runId, format);
        Path parent = safeTarget.getParent();
        if (parent != null && !Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(parent);
        }
        Files.writeString(safeTarget, rendered, StandardCharsets.UTF_8);
        return safeTarget;
    }

    private static String sanitizeMarkdownCell(String value) {
        return value.replace("|", "\\|").replace("\r", "").replace("\n", " ");
    }
}
