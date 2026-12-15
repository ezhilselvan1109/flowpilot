package dev.flowpilot.engine.api;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.workflow.ApprovalManager;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowResumeRequest;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * UI-agnostic read and control facade designed for future REST/WebSocket Dashboard integration
 * without coupling core orchestration logic to HTTP or UI frameworks (ADR-012, TASK-103).
 *
 * <p>Read methods query {@link RunRepository}, {@link TaskExecutionRepository}, and
 * {@link AuditEventRepository} directly and return immutable, secret-redacted DTO snapshots.
 * Control methods delegate state transitions and approvals to {@link WorkflowEngine} and
 * {@link ApprovalManager} without duplicating engine lifecycle rules.
 */
public class WorkflowDashboardFacade {

    private final RunRepository runRepository;
    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final WorkflowEngine workflowEngine;
    private final ApprovalManager approvalManager;
    private final Function<RunRepository.RunRecord, TaskGraph> taskGraphResolver;
    private final Function<RunRepository.RunRecord, Optional<ResumeTarget>> resumeTargetResolver;
    private final SecretRedactor secretRedactor;
    private final Clock clock;

    /**
     * Convenience constructor deriving {@link ApprovalManager} from {@link DefaultWorkflowEngine}.
     */
    public WorkflowDashboardFacade(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            DefaultWorkflowEngine workflowEngine,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                workflowEngine,
                workflowEngine.approvalManager(),
                run -> TaskGraph.empty(),
                run -> Optional.empty(),
                secretRedactor,
                clock
        );
    }

    /**
     * Full dependency-injection constructor supporting optional workspace {@link TaskGraph} and
     * resume workflow resolution for future {@code flowpilot-server} adapters.
     */
    public WorkflowDashboardFacade(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            WorkflowEngine workflowEngine,
            ApprovalManager approvalManager,
            Function<RunRepository.RunRecord, TaskGraph> taskGraphResolver,
            Function<RunRepository.RunRecord, Optional<ResumeTarget>> resumeTargetResolver,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository must not be null");
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.workflowEngine = Objects.requireNonNull(workflowEngine, "workflowEngine must not be null");
        this.approvalManager = Objects.requireNonNull(approvalManager, "approvalManager must not be null");
        this.taskGraphResolver = Objects.requireNonNull(taskGraphResolver, "taskGraphResolver must not be null");
        this.resumeTargetResolver = Objects.requireNonNull(
                resumeTargetResolver, "resumeTargetResolver must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Lists all persisted workflow runs as immutable, secret-redacted snapshots.
     *
     * @return immutable list of run summaries ordered by persistence repository order
     */
    public List<RunSummaryDto> listRuns() {
        List<RunRepository.RunRecord> runs = runRepository.findAll();
        List<RunSummaryDto> result = new ArrayList<>(runs.size());
        for (RunRepository.RunRecord run : runs) {
            List<TaskExecutionRepository.TaskRecord> taskRecords =
                    taskExecutionRepository.findTaskExecutionsByRun(run.runId());
            result.add(toRunSummaryDto(run, taskRecords));
        }
        return List.copyOf(result);
    }

    /**
     * Loads complete run details, task attempts, approval records, and redacted audit events for {@code runId}.
     *
     * @param runId target workflow run identifier
     * @return immutable, secret-redacted run detail snapshot
     * @throws ConfigurationException if {@code runId} is missing or unknown
     */
    public RunDetailDto getRunDetails(RunId runId) {
        RunRepository.RunRecord run = requireExistingRun(runId);
        List<TaskExecutionRepository.TaskRecord> taskRecords = taskExecutionRepository.findTaskExecutionsByRun(runId);
        RunSummaryDto summary = toRunSummaryDto(run, taskRecords);

        List<TaskExecutionRepository.TaskRecord> sortedTasks = taskRecords.stream()
                .sorted(Comparator.comparing(TaskExecutionRepository.TaskRecord::phase)
                        .thenComparing(t -> t.taskId().value()))
                .toList();

        long totalTokens = 0L;
        List<TaskStatusDto> taskDtos = new ArrayList<>(sortedTasks.size());
        for (TaskExecutionRepository.TaskRecord rec : sortedTasks) {
            List<TaskExecutionRepository.AttemptRecord> attempts =
                    taskExecutionRepository.findAttempts(runId, rec.taskId());
            List<AttemptSummaryDto> attemptDtos = new ArrayList<>(attempts.size());
            for (TaskExecutionRepository.AttemptRecord att : attempts) {
                totalTokens += Math.max(0, att.tokenTotal());
                attemptDtos.add(new AttemptSummaryDto(
                        att.attemptId(),
                        att.attemptNumber(),
                        redact(att.adapterId()),
                        redact(att.promptHash()),
                        att.promptPreview().map(this::redact).orElse(null),
                        att.agentStatus().map(this::redact).orElse(null),
                        att.tokenTotal(),
                        att.startedAt().toString(),
                        att.finishedAt().map(Instant::toString).orElse(null)
                ));
            }
            taskDtos.add(new TaskStatusDto(
                    rec.taskId().value(),
                    redact(rec.phase()),
                    rec.status().name(),
                    rec.attemptCount(),
                    rec.maxRetries(),
                    rec.lastError().map(this::redact).orElse(null),
                    rec.updatedAt().toString(),
                    attemptDtos
            ));
        }

        List<ApprovalDecisionDto> approvals = taskExecutionRepository.findApprovalsByRun(runId).stream()
                .map(a -> new ApprovalDecisionDto(
                        a.approvalId(),
                        a.taskId().value(),
                        redact(a.decision()),
                        redact(a.decidedBy()),
                        a.comment().map(this::redact).orElse(null),
                        a.decidedAt().toString()))
                .toList();

        List<AuditEventDto> audits = auditEventRepository.findByRunId(runId).stream()
                .map(e -> new AuditEventDto(
                        e.eventId().orElse(null),
                        e.taskId().map(TaskId::value).orElse(null),
                        redact(e.eventType()),
                        redact(e.payloadJson()),
                        e.createdAt().toString()))
                .toList();

        return new RunDetailDto(
                summary,
                taskDtos,
                approvals,
                audits,
                totalTokens,
                clock.instant().toString()
        );
    }

    /**
     * Builds an immutable DAG topology and runtime task-state projection for {@code runId}.
     *
     * @param runId target workflow run identifier
     * @return immutable redacted DAG snapshot
     */
    public TaskDagDto getTaskDag(RunId runId) {
        RunRepository.RunRecord run = requireExistingRun(runId);
        TaskGraph resolvedGraph = Optional.ofNullable(taskGraphResolver.apply(run)).orElse(TaskGraph.empty());
        return buildTaskDagDto(run, resolvedGraph);
    }

    /**
     * Builds an immutable DAG topology and runtime task-state projection using an explicit {@link TaskGraph}.
     *
     * @param runId     target workflow run identifier
     * @param taskGraph resolved task DAG for the workspace
     * @return immutable redacted DAG snapshot
     */
    public TaskDagDto getTaskDag(RunId runId, TaskGraph taskGraph) {
        Objects.requireNonNull(taskGraph, "taskGraph must not be null");
        RunRepository.RunRecord run = requireExistingRun(runId);
        return buildTaskDagDto(run, taskGraph);
    }

    /**
     * Records an explicit approval decision (approve) for {@code taskId} inside {@code runId}.
     */
    public ApprovalActionResultDto submitApproval(
            RunId runId,
            TaskId taskId,
            String decidedBy,
            String comment
    ) {
        return submitApproval(runId, taskId, true, decidedBy, comment);
    }

    /**
     * Records an explicit operator approval or rejection decision for {@code taskId} inside {@code runId}.
     *
     * @param runId     target workflow run identifier
     * @param taskId    target task identifier registered for the run
     * @param approved  {@code true} to pre-approve, {@code false} to record rejection
     * @param decidedBy operator identity
     * @param comment   rationale note (redacted before persistence and snapshot return)
     * @return immutable approval decision outcome
     */
    public ApprovalActionResultDto submitApproval(
            RunId runId,
            TaskId taskId,
            boolean approved,
            String decidedBy,
            String comment
    ) {
        RunRepository.RunRecord run = requireExistingRun(runId);
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (decidedBy == null || decidedBy.isBlank()) {
            throw new ConfigurationException("decidedBy must not be blank");
        }
        if ("COMPLETED".equals(run.status()) || "STOPPED".equals(run.status())) {
            throw new IllegalStateTransitionException(
                    TaskStatus.STOPPED,
                    TaskStatus.READY,
                    "Cannot submit approval for terminal workflow run " + runId.value()
                            + " (status=" + run.status() + ")");
        }

        Optional<TaskExecutionRepository.TaskRecord> taskRecord =
                taskExecutionRepository.findTaskExecution(runId, taskId);
        if (taskRecord.isEmpty()) {
            throw new ConfigurationException(
                    "Task " + taskId.value() + " is not registered in workflow run " + runId.value());
        }

        String safeActor = redact(decidedBy.trim());
        String safeComment = (comment == null || comment.isBlank())
                ? (approved ? "Approved via dashboard facade" : "Rejected via dashboard facade")
                : redact(comment.trim());

        TaskExecutionRepository.ApprovalRecord persisted;
        if (approved) {
            persisted = approvalManager.recordExplicitApproval(runId, taskId, safeActor, safeComment);
        } else {
            Instant now = clock.instant();
            persisted = new TaskExecutionRepository.ApprovalRecord(
                    "apr-" + UUID.randomUUID(),
                    runId,
                    taskId,
                    "REJECTED",
                    safeActor,
                    Optional.of(safeComment),
                    now
            );
            taskExecutionRepository.saveApprovalDecision(persisted);
            auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                    runId,
                    Optional.of(taskId),
                    "TASK_APPROVAL_REJECTED",
                    "{\"decision\":\"REJECTED\",\"decidedBy\":\"" + escapeJson(safeActor) + "\"}",
                    now
            ));
        }

        return new ApprovalActionResultDto(
                persisted.approvalId(),
                runId.value(),
                taskId.value(),
                persisted.decision(),
                redact(persisted.decidedBy()),
                persisted.comment().map(this::redact).orElse(null),
                persisted.decidedAt().toString()
        );
    }

    /**
     * Requests a safe-boundary pause for an active workflow run via {@link WorkflowEngine#pause(RunId)}.
     *
     * @param runId target workflow run identifier
     * @return immutable pause action confirmation
     * @throws ConfigurationException        if {@code runId} does not exist
     * @throws IllegalStateTransitionException if the run is not in a pausable state
     */
    public ControlActionResultDto pause(RunId runId) {
        RunRepository.RunRecord existing = requireExistingRun(runId);
        boolean paused = workflowEngine.pause(runId);
        if (!paused) {
            throw new IllegalStateTransitionException(
                    TaskStatus.COMPLETED,
                    TaskStatus.PAUSED,
                    "Run " + runId.value() + " cannot be paused from status " + existing.status());
        }
        RunRepository.RunRecord updated = runRepository.findById(runId).orElse(existing);
        return new ControlActionResultDto(
                runId.value(),
                "PAUSE",
                true,
                updated.status(),
                "Pause applied for workflow run " + runId.value(),
                clock.instant().toString()
        );
    }

    /**
     * Resumes a paused, interrupted, or intervened workflow run using an explicit {@link WorkflowResumeRequest}.
     */
    public ControlActionResultDto resume(WorkflowResumeRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        requireExistingRun(request.runId());
        WorkflowRunResult result = workflowEngine.resume(request);
        String msg = result.failureReason().map(this::redact)
                .orElse("Resumed workflow run finished with status " + result.finalStatus());
        return new ControlActionResultDto(
                result.runId().value(),
                "RESUME",
                true,
                result.finalStatus(),
                msg,
                result.finishedAt().toString()
        );
    }

    /**
     * Resumes a paused, interrupted, or intervened workflow run resolving workflow/task graph
     * from the configured {@code resumeTargetResolver}.
     */
    public ControlActionResultDto resume(
            RunId runId,
            String ownerId,
            boolean forceClaim,
            boolean resetRetries,
            String remediationNote
    ) {
        RunRepository.RunRecord run = requireExistingRun(runId);
        if (ownerId == null || ownerId.isBlank()) {
            throw new ConfigurationException("ownerId must not be blank");
        }
        ResumeTarget target = resumeTargetResolver.apply(run)
                .orElseThrow(() -> new ConfigurationException(
                        "Cannot resume run " + runId.value() + ": no workflow/workspace target resolver configured"));

        WorkflowResumeRequest request = WorkflowResumeRequest.of(
                        runId,
                        target.workflow(),
                        target.taskGraph(),
                        target.workspaceRoot(),
                        ownerId.trim())
                .withForceClaim(forceClaim)
                .withResetRetries(resetRetries);
        if (remediationNote != null && !remediationNote.isBlank()) {
            request = request.withRemediationNote(redact(remediationNote.trim()));
        }
        return resume(request);
    }

    private TaskDagDto buildTaskDagDto(RunRepository.RunRecord run, TaskGraph taskGraph) {
        RunId runId = run.runId();
        List<TaskExecutionRepository.TaskRecord> persisted = taskExecutionRepository.findTaskExecutionsByRun(runId);
        Map<TaskId, TaskExecutionRepository.TaskRecord> recordById = new LinkedHashMap<>();
        for (TaskExecutionRepository.TaskRecord rec : persisted) {
            recordById.put(rec.taskId(), rec);
        }

        List<TaskDagNodeDto> nodes = new ArrayList<>();
        List<TaskDagEdgeDto> edges = new ArrayList<>();
        List<String> topoOrder = new ArrayList<>();

        if (!taskGraph.isEmpty()) {
            for (TaskDefinition task : taskGraph.orderedTasks()) {
                TaskId id = task.id();
                topoOrder.add(id.value());
                TaskExecutionRepository.TaskRecord rec = recordById.remove(id);
                String status = rec != null ? rec.status().name() : TaskStatus.PENDING.name();
                int attemptCount = rec != null ? rec.attemptCount() : 0;
                int maxRetries = rec != null ? rec.maxRetries() : task.maxRetries();
                String lastError = rec != null ? rec.lastError().map(this::redact).orElse(null) : null;

                List<String> deps = taskGraph.dependenciesOf(id).stream().map(TaskId::value).toList();
                List<String> dependents = taskGraph.dependentsOf(id).stream().map(TaskId::value).toList();
                for (String dep : deps) {
                    edges.add(new TaskDagEdgeDto(dep, id.value()));
                }
                nodes.add(new TaskDagNodeDto(
                        id.value(),
                        redact(task.title()),
                        redact(task.phase()),
                        task.priority().name(),
                        task.executionMode().name(),
                        status,
                        attemptCount,
                        maxRetries,
                        lastError,
                        deps,
                        dependents
                ));
            }
        }

        // Include any persisted tasks not present in the resolved TaskGraph safely.
        for (TaskExecutionRepository.TaskRecord orphan : recordById.values()) {
            topoOrder.add(orphan.taskId().value());
            nodes.add(new TaskDagNodeDto(
                    orphan.taskId().value(),
                    orphan.taskId().value(),
                    redact(orphan.phase()),
                    "MEDIUM",
                    run.executionMode().name(),
                    orphan.status().name(),
                    orphan.attemptCount(),
                    orphan.maxRetries(),
                    orphan.lastError().map(this::redact).orElse(null),
                    List.of(),
                    List.of()
            ));
        }

        return new TaskDagDto(
                runId.value(),
                topoOrder,
                nodes,
                edges,
                clock.instant().toString()
        );
    }

    private RunRepository.RunRecord requireExistingRun(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        return runRepository.findById(runId)
                .orElseThrow(() -> new ConfigurationException("Workflow run not found: " + runId.value()));
    }

    private RunSummaryDto toRunSummaryDto(
            RunRepository.RunRecord run,
            List<TaskExecutionRepository.TaskRecord> taskRecords
    ) {
        int completed = 0;
        int failed = 0;
        int skipped = 0;
        int pausedOrWaiting = 0;
        for (TaskExecutionRepository.TaskRecord rec : taskRecords) {
            switch (rec.status()) {
                case COMPLETED -> completed++;
                case FAILED -> failed++;
                case SKIPPED -> skipped++;
                case PAUSED, PAUSED_FOR_INTERVENTION, WAITING_FOR_APPROVAL -> pausedOrWaiting++;
                default -> { }
            }
        }
        return new RunSummaryDto(
                run.runId().value(),
                redact(run.projectId()),
                redact(run.workflowId()),
                run.executionMode().name(),
                run.status(),
                run.currentTaskId().map(TaskId::value).orElse(null),
                run.leaseOwner().map(this::redact).orElse(null),
                run.leaseExpiresAt().map(Instant::toString).orElse(null),
                run.startedAt().toString(),
                run.updatedAt().toString(),
                run.completedAt().map(Instant::toString).orElse(null),
                taskRecords.size(),
                completed,
                failed,
                skipped,
                pausedOrWaiting
        );
    }

    private String redact(String raw) {
        return raw == null ? null : secretRedactor.redact(raw);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * Resolved workspace target needed when invoking {@link #resume(RunId, String, boolean, boolean, String)}.
     */
    public record ResumeTarget(
            WorkflowDefinition workflow,
            TaskGraph taskGraph,
            Path workspaceRoot
    ) {
        public ResumeTarget {
            Objects.requireNonNull(workflow, "workflow must not be null");
            Objects.requireNonNull(taskGraph, "taskGraph must not be null");
            Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        }
    }

    /**
     * Immutable summary DTO for a workflow run.
     */
    public record RunSummaryDto(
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

    /**
     * Immutable full detail snapshot for a workflow run.
     */
    public record RunDetailDto(
            RunSummaryDto run,
            List<TaskStatusDto> tasks,
            List<ApprovalDecisionDto> approvals,
            List<AuditEventDto> auditEvents,
            long totalTokens,
            String snapshotAt
    ) {
        public RunDetailDto {
            Objects.requireNonNull(run, "run must not be null");
            tasks = List.copyOf(Objects.requireNonNull(tasks, "tasks must not be null"));
            approvals = List.copyOf(Objects.requireNonNull(approvals, "approvals must not be null"));
            auditEvents = List.copyOf(Objects.requireNonNull(auditEvents, "auditEvents must not be null"));
        }
    }

    /**
     * Immutable task status snapshot with nested attempt history.
     */
    public record TaskStatusDto(
            String taskId,
            String phase,
            String status,
            int attemptCount,
            int maxRetries,
            String lastError,
            String updatedAt,
            List<AttemptSummaryDto> attempts
    ) {
        public TaskStatusDto {
            attempts = List.copyOf(Objects.requireNonNull(attempts, "attempts must not be null"));
        }
    }

    /**
     * Immutable execution attempt snapshot.
     */
    public record AttemptSummaryDto(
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

    /**
     * Immutable approval record snapshot.
     */
    public record ApprovalDecisionDto(
            String approvalId,
            String taskId,
            String decision,
            String decidedBy,
            String comment,
            String decidedAt
    ) {
    }

    /**
     * Immutable audit event snapshot.
     */
    public record AuditEventDto(
            Long eventId,
            String taskId,
            String eventType,
            String payloadJson,
            String createdAt
    ) {
    }

    /**
     * Immutable DAG projection combining topology and runtime execution state.
     */
    public record TaskDagDto(
            String runId,
            List<String> topologicalOrder,
            List<TaskDagNodeDto> nodes,
            List<TaskDagEdgeDto> edges,
            String snapshotAt
    ) {
        public TaskDagDto {
            topologicalOrder = List.copyOf(Objects.requireNonNull(topologicalOrder, "topologicalOrder must not be null"));
            nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes must not be null"));
            edges = List.copyOf(Objects.requireNonNull(edges, "edges must not be null"));
        }
    }

    /**
     * Immutable DAG node combining static task metadata and persisted execution state.
     */
    public record TaskDagNodeDto(
            String taskId,
            String title,
            String phase,
            String priority,
            String executionMode,
            String status,
            int attemptCount,
            int maxRetries,
            String lastError,
            List<String> dependencies,
            List<String> dependents
    ) {
        public TaskDagNodeDto {
            dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies must not be null"));
            dependents = List.copyOf(Objects.requireNonNull(dependents, "dependents must not be null"));
        }
    }

    /**
     * Immutable directed dependency edge ({@code fromTaskId -> toTaskId}).
     */
    public record TaskDagEdgeDto(
            String fromTaskId,
            String toTaskId
    ) {
    }

    /**
     * Immutable approval command outcome returned by {@link #submitApproval}.
     */
    public record ApprovalActionResultDto(
            String approvalId,
            String runId,
            String taskId,
            String decision,
            String decidedBy,
            String comment,
            String decidedAt
    ) {
    }

    /**
     * Immutable workflow run control confirmation returned by {@link #pause} and {@link #resume}.
     */
    public record ControlActionResultDto(
            String runId,
            String action,
            boolean accepted,
            String resultingStatus,
            String message,
            String executedAt
    ) {
    }
}
