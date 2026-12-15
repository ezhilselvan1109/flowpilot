package dev.flowpilot.server.dto;

import java.util.List;
import java.util.Objects;

/**
 * Immutable JSON-serializable DTOs matching {@code docs/09-release/dashboard-openapi-contract.yaml}
 * and {@code DOC-207} strictly ({@code additionalProperties: false} conventions).
 */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    public record ProjectSummary(
            String projectId,
            String projectName,
            String version,
            String defaultWorkflow,
            String executionMode,
            String preferredAdapter,
            String latestRunId,
            String latestRunStatus,
            int totalTasks,
            int completedTasks,
            int pendingTasks,
            int runningTasks,
            int failedTasks,
            double completionPercentage
    ) {
    }

    public record WorkspacePathsDto(
            String docsDir,
            String tasksDir,
            String workflowsDir,
            String skillsDir,
            String rulesDir,
            String templatesDir,
            String databaseFile,
            String logsDir
    ) {
    }

    public record ProjectDetail(
            ProjectSummary summary,
            String language,
            String javaVersion,
            String buildTool,
            WorkspacePathsDto paths,
            List<String> fallbackAdapters,
            boolean allowExperimentalAdapters,
            boolean sandboxEnabled,
            int maxPromptTokens,
            int taskTimeoutSeconds,
            int maxRetries,
            List<String> activeRules,
            boolean requireIndependentVerification,
            List<String> commandAllowlistPrefixes,
            List<String> commandDenylistPatterns
    ) {
        public ProjectDetail {
            Objects.requireNonNull(summary, "summary must not be null");
            Objects.requireNonNull(paths, "paths must not be null");
            fallbackAdapters = List.copyOf(Objects.requireNonNull(fallbackAdapters, "fallbackAdapters must not be null"));
            activeRules = List.copyOf(Objects.requireNonNull(activeRules, "activeRules must not be null"));
            commandAllowlistPrefixes = List.copyOf(
                    Objects.requireNonNull(commandAllowlistPrefixes, "commandAllowlistPrefixes must not be null"));
            commandDenylistPatterns = List.copyOf(
                    Objects.requireNonNull(commandDenylistPatterns, "commandDenylistPatterns must not be null"));
        }
    }

    public record UpdateProjectSettingsRequest(
            String defaultWorkflow,
            String executionMode,
            String preferredAdapter,
            List<String> fallbackAdapters,
            Boolean allowExperimentalAdapters,
            Boolean sandboxEnabled,
            Integer maxPromptTokens,
            Integer taskTimeoutSeconds,
            Integer maxRetries,
            Boolean requireIndependentVerification,
            List<String> commandAllowlistPrefixes,
            List<String> commandDenylistPatterns
    ) {
    }

    public record TaskSummary(
            String taskId,
            String title,
            String phase,
            String priority,
            String executionMode,
            String status,
            List<String> dependencies,
            boolean eligible,
            int attemptCount,
            int maxRetries,
            String lastError,
            String updatedAt
    ) {
        public TaskSummary {
            dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies must not be null"));
        }
    }

    public record CheckResultDto(
            String checkName,
            boolean passed,
            String details,
            long durationMillis
    ) {
    }

    public record VerificationReportDto(
            String taskId,
            int attemptNumber,
            boolean passed,
            List<CheckResultDto> checks,
            String verifiedAt
    ) {
        public VerificationReportDto {
            checks = List.copyOf(Objects.requireNonNull(checks, "checks must not be null"));
        }
    }

    public record TaskDetail(
            TaskSummary summary,
            String objective,
            int timeoutSeconds,
            List<String> expectedFiles,
            List<String> acceptanceCriteria,
            List<String> verificationCommands,
            List<String> dependents,
            List<AttemptSummary> attempts,
            List<VerificationReportDto> verificationReports
    ) {
        public TaskDetail {
            Objects.requireNonNull(summary, "summary must not be null");
            expectedFiles = List.copyOf(Objects.requireNonNull(expectedFiles, "expectedFiles must not be null"));
            acceptanceCriteria = List.copyOf(
                    Objects.requireNonNull(acceptanceCriteria, "acceptanceCriteria must not be null"));
            verificationCommands = List.copyOf(
                    Objects.requireNonNull(verificationCommands, "verificationCommands must not be null"));
            dependents = List.copyOf(Objects.requireNonNull(dependents, "dependents must not be null"));
            attempts = List.copyOf(Objects.requireNonNull(attempts, "attempts must not be null"));
            verificationReports = List.copyOf(
                    Objects.requireNonNull(verificationReports, "verificationReports must not be null"));
        }
    }

    public record WorkflowSummary(
            String workflowId,
            String workflowName,
            String relativePath,
            String version,
            String description,
            String approvalMode,
            int maxRetries,
            int defaultTaskTimeoutSeconds
    ) {
    }

    public record WorkflowCatalog(
            String projectId,
            List<WorkflowSummary> workflows,
            TaskDag baselineDag
    ) {
        public WorkflowCatalog {
            workflows = List.copyOf(Objects.requireNonNull(workflows, "workflows must not be null"));
            Objects.requireNonNull(baselineDag, "baselineDag must not be null");
        }
    }

    public record RunSummary(
            String runId,
            String projectId,
            String workflowId,
            String executionMode,
            String status,
            String currentTaskId,
            String leaseOwner,
            String leaseExpiresAt,
            String startedAt,
            String updatedAt,
            String completedAt,
            int totalTasks,
            int completedTasks,
            int failedTasks,
            int skippedTasks,
            int pausedOrWaitingTasks
    ) {
    }

    public record AttemptSummary(
            String attemptId,
            int attemptNumber,
            String adapterId,
            String promptHash,
            String promptPreview,
            String agentStatus,
            int tokenTotal,
            String startedAt,
            String finishedAt
    ) {
    }

    public record TaskStatusSnapshot(
            String taskId,
            String phase,
            String status,
            int attemptCount,
            int maxRetries,
            String lastError,
            String updatedAt,
            List<AttemptSummary> attempts
    ) {
        public TaskStatusSnapshot {
            attempts = List.copyOf(Objects.requireNonNull(attempts, "attempts must not be null"));
        }
    }

    public record ApprovalDecisionDto(
            String approvalId,
            String taskId,
            String decision,
            String decidedBy,
            String comment,
            String decidedAt
    ) {
    }

    public record AuditEventDto(
            Long eventId,
            String taskId,
            String eventType,
            String payloadJson,
            String createdAt
    ) {
    }

    public record RunDetail(
            RunSummary run,
            List<TaskStatusSnapshot> tasks,
            List<VerificationReportDto> verificationReports,
            List<ApprovalDecisionDto> approvals,
            List<AuditEventDto> auditEvents,
            long totalTokens,
            String snapshotAt
    ) {
        public RunDetail {
            Objects.requireNonNull(run, "run must not be null");
            tasks = List.copyOf(Objects.requireNonNull(tasks, "tasks must not be null"));
            verificationReports = List.copyOf(
                    Objects.requireNonNull(verificationReports, "verificationReports must not be null"));
            approvals = List.copyOf(Objects.requireNonNull(approvals, "approvals must not be null"));
            auditEvents = List.copyOf(Objects.requireNonNull(auditEvents, "auditEvents must not be null"));
        }
    }

    public record TaskDagNode(
            String taskId,
            String title,
            String phase,
            String priority,
            String executionMode,
            String status,
            boolean eligible,
            int attemptCount,
            int maxRetries,
            String lastError,
            List<String> dependencies,
            List<String> dependents
    ) {
        public TaskDagNode {
            dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies must not be null"));
            dependents = List.copyOf(Objects.requireNonNull(dependents, "dependents must not be null"));
        }
    }

    public record TaskDagEdge(
            String fromTaskId,
            String toTaskId
    ) {
    }

    public record TaskDag(
            String runId,
            List<String> topologicalOrder,
            String nextEligibleTaskId,
            List<TaskDagNode> nodes,
            List<TaskDagEdge> edges,
            String snapshotAt
    ) {
        public TaskDag {
            topologicalOrder = List.copyOf(
                    Objects.requireNonNull(topologicalOrder, "topologicalOrder must not be null"));
            nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes must not be null"));
            edges = List.copyOf(Objects.requireNonNull(edges, "edges must not be null"));
        }
    }

    public record ExecutionLogEntry(
            long sequence,
            String source,
            String level,
            String taskId,
            String eventType,
            String message,
            String timestamp
    ) {
    }

    public record ExecutionLogsPage(
            String executionId,
            List<ExecutionLogEntry> entries,
            long nextSequence
    ) {
        public ExecutionLogsPage {
            entries = List.copyOf(Objects.requireNonNull(entries, "entries must not be null"));
        }
    }

    public record StartExecutionRequest(
            String projectId,
            String workflowPath,
            String executionMode,
            String adapterId,
            String fromTaskId,
            String ownerId,
            Boolean nonInteractive
    ) {
    }

    public record ResumeRequest(
            String ownerId,
            Boolean forceClaim,
            Boolean resetRetries,
            String remediationNote
    ) {
    }

    public record ControlActionResult(
            String runId,
            String action,
            boolean accepted,
            String resultingStatus,
            String message,
            String executedAt
    ) {
    }

    public record PendingApprovalItem(
            String approvalId,
            String executionId,
            String projectId,
            String taskId,
            String taskTitle,
            String phase,
            String executionMode,
            String reason,
            String requestedAction,
            String promptPreview,
            String requestedAt
    ) {
    }

    public record ApprovalQueue(
            List<PendingApprovalItem> pendingApprovals,
            List<ApprovalDecisionDto> history
    ) {
        public ApprovalQueue {
            pendingApprovals = List.copyOf(
                    Objects.requireNonNull(pendingApprovals, "pendingApprovals must not be null"));
            history = List.copyOf(Objects.requireNonNull(history, "history must not be null"));
        }
    }

    public record ApprovalDecisionInput(
            String decidedBy,
            String comment
    ) {
    }

    public record ApprovalActionResult(
            String approvalId,
            String runId,
            String taskId,
            String decision,
            String decidedBy,
            String comment,
            String decidedAt
    ) {
    }

    public record AdapterCapabilitiesDto(
            boolean supportsStreaming,
            boolean supportsCancellation,
            boolean supportsSandbox,
            boolean supportsSessionResume,
            int maxPromptChars
    ) {
    }

    public record AgentAdapterStatus(
            String adapterId,
            String adapterType,
            boolean experimental,
            boolean enabled,
            boolean healthy,
            String healthSummary,
            AdapterCapabilitiesDto capabilities,
            String lastRunId,
            String lastTaskId,
            String lastAgentStatus,
            String lastFinishedAt
    ) {
    }

    public record DashboardSseEvent(
            String eventId,
            String eventType,
            String projectId,
            String runId,
            String taskId,
            String fromStatus,
            String toStatus,
            String message,
            String occurredAt
    ) {
    }

    public record ErrorResponse(
            String errorCode,
            String message,
            String path,
            List<String> details,
            String timestamp
    ) {
        public ErrorResponse {
            details = details == null ? List.of() : List.copyOf(details);
        }
    }
}
