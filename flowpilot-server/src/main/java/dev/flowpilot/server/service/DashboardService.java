package dev.flowpilot.server.service;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.HealthStatus;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.api.WorkflowDashboardFacade;
import dev.flowpilot.engine.workflow.ApprovalManager;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowParser;
import dev.flowpilot.server.config.ProjectRegistry;
import dev.flowpilot.server.config.ProjectRegistry.RegisteredProject;
import dev.flowpilot.server.dto.DashboardDtos.AdapterCapabilitiesDto;
import dev.flowpilot.server.dto.DashboardDtos.AgentAdapterStatus;
import dev.flowpilot.server.dto.DashboardDtos.ApprovalActionResult;
import dev.flowpilot.server.dto.DashboardDtos.ApprovalDecisionDto;
import dev.flowpilot.server.dto.DashboardDtos.ApprovalDecisionInput;
import dev.flowpilot.server.dto.DashboardDtos.ApprovalQueue;
import dev.flowpilot.server.dto.DashboardDtos.AttemptSummary;
import dev.flowpilot.server.dto.DashboardDtos.AuditEventDto;
import dev.flowpilot.server.dto.DashboardDtos.CheckResultDto;
import dev.flowpilot.server.dto.DashboardDtos.ControlActionResult;
import dev.flowpilot.server.dto.DashboardDtos.ExecutionLogEntry;
import dev.flowpilot.server.dto.DashboardDtos.ExecutionLogsPage;
import dev.flowpilot.server.dto.DashboardDtos.PendingApprovalItem;
import dev.flowpilot.server.dto.DashboardDtos.ProjectDetail;
import dev.flowpilot.server.dto.DashboardDtos.ProjectSummary;
import dev.flowpilot.server.dto.DashboardDtos.ResumeRequest;
import dev.flowpilot.server.dto.DashboardDtos.RunDetail;
import dev.flowpilot.server.dto.DashboardDtos.RunSummary;
import dev.flowpilot.server.dto.DashboardDtos.StartExecutionRequest;
import dev.flowpilot.server.dto.DashboardDtos.TaskDag;
import dev.flowpilot.server.dto.DashboardDtos.TaskDagEdge;
import dev.flowpilot.server.dto.DashboardDtos.TaskDagNode;
import dev.flowpilot.server.dto.DashboardDtos.TaskDetail;
import dev.flowpilot.server.dto.DashboardDtos.TaskStatusSnapshot;
import dev.flowpilot.server.dto.DashboardDtos.TaskSummary;
import dev.flowpilot.server.dto.DashboardDtos.UpdateProjectSettingsRequest;
import dev.flowpilot.server.dto.DashboardDtos.VerificationReportDto;
import dev.flowpilot.server.dto.DashboardDtos.WorkflowCatalog;
import dev.flowpilot.server.dto.DashboardDtos.WorkflowSummary;
import dev.flowpilot.server.dto.DashboardDtos.WorkspacePathsDto;
import dev.flowpilot.server.execution.RunExecutionSupervisor;
import dev.flowpilot.server.http.ApiErrorMapper.ResourceNotFoundException;
import dev.flowpilot.server.sse.ExecutionEventHub;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Application orchestration service backing all REST endpoints in {@code DOC-207}.
 *
 * <p>Delegates exclusively to {@link ProjectRegistry}, {@link WorkflowDashboardFacade},
 * {@link TaskManager}, {@link WorkflowParser}, {@link RunExecutionSupervisor}, and SQLite
 * repositories while enforcing secret redaction and preventing absolute path disclosure.
 */
public final class DashboardService {

    private static final Pattern APPROVAL_ID_PATTERN = Pattern.compile("^([A-Za-z0-9._-]+):(TASK-[0-9]{3,})$");
    private static final Pattern TASK_ID_PATTERN = Pattern.compile("^TASK-[0-9]{3,}$");

    private final ProjectRegistry registry;
    private final RunExecutionSupervisor supervisor;
    private final ExecutionEventHub eventHub;
    private final SecretRedactor redactor;
    private final Clock clock;
    private final TaskManager taskManager = new TaskManager();
    private final WorkflowParser workflowParser = new WorkflowParser();

    public DashboardService(
            ProjectRegistry registry,
            RunExecutionSupervisor supervisor,
            ExecutionEventHub eventHub,
            SecretRedactor redactor,
            Clock clock
    ) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.supervisor = Objects.requireNonNull(supervisor, "supervisor must not be null");
        this.eventHub = Objects.requireNonNull(eventHub, "eventHub must not be null");
        this.redactor = Objects.requireNonNull(redactor, "redactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public List<ProjectSummary> listProjects() {
        List<ProjectSummary> out = new ArrayList<>();
        for (RegisteredProject project : registry.listProjects()) {
            out.add(buildProjectSummary(project));
        }
        return List.copyOf(out);
    }

    public ProjectDetail getProjectDetails(String projectId) {
        RegisteredProject project = resolveRegisteredProject(projectId);
        return buildProjectDetail(project);
    }

    public ProjectDetail updateProjectSettings(String projectId, UpdateProjectSettingsRequest req) {
        RegisteredProject project = resolveRegisteredProject(projectId);
        Objects.requireNonNull(req, "request must not be null");

        ExecutionMode mode = null;
        if (req.executionMode() != null) {
            try {
                mode = ExecutionMode.valueOf(req.executionMode().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new ConfigurationException("Invalid executionMode: " + req.executionMode());
            }
        }
        if (req.maxPromptTokens() != null && (req.maxPromptTokens() < 500 || req.maxPromptTokens() > 200_000)) {
            throw new ConfigurationException("maxPromptTokens must be between 500 and 200000");
        }
        if (req.taskTimeoutSeconds() != null && (req.taskTimeoutSeconds() < 5 || req.taskTimeoutSeconds() > 86_400)) {
            throw new ConfigurationException("taskTimeoutSeconds must be between 5 and 86400");
        }
        if (req.maxRetries() != null && (req.maxRetries() < 0 || req.maxRetries() > 10)) {
            throw new ConfigurationException("maxRetries must be between 0 and 10");
        }

        ProjectManager.SettingsPatch patch = new ProjectManager.SettingsPatch(
                req.defaultWorkflow(),
                mode,
                req.preferredAdapter(),
                req.fallbackAdapters(),
                req.allowExperimentalAdapters(),
                req.sandboxEnabled(),
                req.maxPromptTokens(),
                req.taskTimeoutSeconds(),
                req.maxRetries(),
                req.requireIndependentVerification(),
                req.commandAllowlistPrefixes(),
                req.commandDenylistPatterns()
        );
        ProjectConfig updated = project.updateSettings(patch);
        project.auditEventRepository().append(AuditEventRepository.AuditEventRecord.of(
                new RunId("settings-" + project.projectId()),
                Optional.empty(),
                "PROJECT_SETTINGS_UPDATED",
                redactor.redact("{\"projectId\":\"" + escapeJson(project.projectId())
                        + "\",\"executionMode\":\"" + updated.defaults().executionMode().name()
                        + "\",\"preferredAdapter\":\"" + escapeJson(updated.defaults().preferredAdapter()) + "\"}"),
                clock.instant()
        ));
        return buildProjectDetail(project);
    }

    public List<TaskSummary> listTasks(
            String projectId,
            String runIdRaw,
            String phase,
            String statusRaw,
            String priorityRaw,
            String modeRaw,
            String search
    ) {
        RegisteredProject project = resolveRegisteredProject(projectId);
        ProjectConfig config = project.reloadConfig();
        TaskGraph graph = taskManager.loadTaskGraph(config);

        Optional<RunRepository.RunRecord> runScope = resolveOptionalRunScope(project, runIdRaw);
        Map<TaskId, TaskExecutionRepository.TaskRecord> recMap = loadTaskRecordMap(project, runScope);

        TaskStatus statusFilter = parseTaskStatusFilter(statusRaw);
        Priority priorityFilter = parsePriorityFilter(priorityRaw);
        ExecutionMode modeFilter = parseExecutionModeFilter(modeRaw);
        String normalizedSearch = search == null || search.isBlank() ? null : search.trim().toLowerCase(Locale.ROOT);
        if (normalizedSearch != null && normalizedSearch.length() > 200) {
            throw new ConfigurationException("search query parameter must not exceed 200 characters");
        }
        String phaseFilter = phase == null || phase.isBlank() ? null : phase.trim();

        Map<TaskId, TaskStatus> statusLookup = computeStatusLookup(graph, recMap);
        List<TaskSummary> summaries = new ArrayList<>();
        for (TaskDefinition def : graph.orderedTasks()) {
            TaskExecutionRepository.TaskRecord rec = recMap.get(def.id());
            TaskStatus status = statusLookup.getOrDefault(def.id(), TaskStatus.PENDING);
            boolean eligible = isEligible(def, graph, status, statusLookup);

            if (phaseFilter != null && !def.phase().equalsIgnoreCase(phaseFilter)) {
                continue;
            }
            if (statusFilter != null && status != statusFilter) {
                continue;
            }
            if (priorityFilter != null && def.priority() != priorityFilter) {
                continue;
            }
            if (modeFilter != null && def.executionMode() != modeFilter) {
                continue;
            }
            if (normalizedSearch != null) {
                boolean matches = def.id().value().toLowerCase(Locale.ROOT).contains(normalizedSearch)
                        || def.title().toLowerCase(Locale.ROOT).contains(normalizedSearch)
                        || def.objective().toLowerCase(Locale.ROOT).contains(normalizedSearch);
                if (!matches) {
                    continue;
                }
            }

            summaries.add(toTaskSummary(def, graph, rec, status, eligible));
        }
        return List.copyOf(summaries);
    }

    public TaskDetail getTaskDetails(String projectId, String taskIdRaw, String runIdRaw) {
        RegisteredProject project = resolveRegisteredProject(projectId);
        TaskId taskId = parseTaskId(taskIdRaw);
        ProjectConfig config = project.reloadConfig();
        TaskGraph graph = taskManager.loadTaskGraph(config);

        TaskDefinition def = graph.findTask(taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId.value()));

        Optional<RunRepository.RunRecord> runScope = resolveOptionalRunScope(project, runIdRaw);
        Map<TaskId, TaskExecutionRepository.TaskRecord> recMap = loadTaskRecordMap(project, runScope);
        Map<TaskId, TaskStatus> statusLookup = computeStatusLookup(graph, recMap);
        TaskExecutionRepository.TaskRecord rec = recMap.get(taskId);
        TaskStatus status = statusLookup.getOrDefault(taskId, TaskStatus.PENDING);

        List<AttemptSummary> attempts = new ArrayList<>();
        List<VerificationReportDto> reports = new ArrayList<>();
        if (runScope.isPresent()) {
            RunId targetRunId = runScope.get().runId();
            for (TaskExecutionRepository.AttemptRecord att :
                    project.taskExecutionRepository().findAttempts(targetRunId, taskId)) {
                attempts.add(toAttemptSummary(att));
            }
            for (VerificationReport vr :
                    project.taskExecutionRepository().findVerificationReports(targetRunId, taskId)) {
                reports.add(toVerificationReportDto(vr));
            }
        }

        return new TaskDetail(
                toTaskSummary(def, graph, rec, status, isEligible(def, graph, status, statusLookup)),
                redact(def.objective()),
                def.timeoutSeconds(),
                def.expectedFiles(),
                def.acceptanceCriteria().stream().map(this::redact).toList(),
                def.verificationCommands().stream().map(this::redact).toList(),
                graph.dependentsOf(taskId).stream().map(TaskId::value).toList(),
                attempts,
                reports
        );
    }

    public WorkflowCatalog listWorkflows(String projectId) {
        RegisteredProject project = resolveRegisteredProject(projectId);
        ProjectConfig config = project.reloadConfig();
        Path workflowsDir = config.resolvedWorkflowsDir();

        List<WorkflowSummary> workflows = new ArrayList<>();
        if (Files.isDirectory(workflowsDir)) {
            try (var stream = Files.list(workflowsDir)) {
                for (Path file : stream.sorted().toList()) {
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if ((name.endsWith(".yaml") || name.endsWith(".yml")) && Files.isRegularFile(file)) {
                        WorkflowDefinition wf = workflowParser.parse(file);
                        String relPath = config.workspaceRoot().relativize(file.toAbsolutePath().normalize())
                                .toString().replace('\\', '/');
                        workflows.add(new WorkflowSummary(
                                wf.workflowId(),
                                redact(wf.workflowName()),
                                relPath,
                                wf.version().orElse(null),
                                wf.description().map(this::redact).orElse(null),
                                wf.approvalPolicy().mode().name(),
                                wf.retryPolicy().maxRetries(),
                                wf.timeoutPolicy().defaultTaskTimeoutSeconds()
                        ));
                    }
                }
            } catch (IOException ex) {
                throw new ConfigurationException("Failed reading project workflows directory", ex);
            }
        }

        TaskGraph graph = taskManager.loadTaskGraph(config);
        TaskDag baselineDag = buildTaskDag(null, graph, Map.of());
        return new WorkflowCatalog(project.projectId(), workflows, baselineDag);
    }

    public List<RunSummary> listExecutions(String projectIdFilter, String statusFilter, Integer limit) {
        int maxResults = 50;
        if (limit != null) {
            if (limit < 1 || limit > 200) {
                throw new ConfigurationException("limit must be between 1 and 200");
            }
            maxResults = limit;
        }
        List<RegisteredProject> targets;
        if (projectIdFilter != null && !projectIdFilter.isBlank()) {
            targets = List.of(resolveRegisteredProject(projectIdFilter.trim()));
        } else {
            targets = registry.listProjects();
        }

        String normalizedStatus = statusFilter == null || statusFilter.isBlank()
                ? null
                : statusFilter.trim().toUpperCase(Locale.ROOT);

        List<RunSummary> combined = new ArrayList<>();
        for (RegisteredProject project : targets) {
            for (RunRepository.RunRecord run : project.runRepository().findAll()) {
                if (normalizedStatus != null && !run.status().equalsIgnoreCase(normalizedStatus)) {
                    continue;
                }
                List<TaskExecutionRepository.TaskRecord> taskRecords =
                        project.taskExecutionRepository().findTaskExecutionsByRun(run.runId());
                combined.add(toRunSummary(project.projectId(), run, taskRecords));
            }
        }
        combined.sort(Comparator.comparing(RunSummary::startedAt).reversed());
        return combined.size() > maxResults ? List.copyOf(combined.subList(0, maxResults)) : List.copyOf(combined);
    }

    public ControlActionResult startExecution(StartExecutionRequest req) {
        RegisteredProject project = resolveRegisteredProject(req.projectId());
        return supervisor.startExecution(project, req);
    }

    public RunDetail getExecutionDetails(String executionIdRaw) {
        RunId runId = new RunId(executionIdRaw);
        RegisteredProject project = locateProjectForRun(runId);

        WorkflowDashboardFacade facade = createFacade(project);
        WorkflowDashboardFacade.RunDetailDto baseDetail = facade.getRunDetails(runId);
        RunRepository.RunRecord rawRun = project.runRepository().findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId.value()));

        RunSummary runSummary = new RunSummary(
                baseDetail.run().runId(),
                project.projectId(),
                baseDetail.run().workflowId(),
                baseDetail.run().executionMode(),
                baseDetail.run().status(),
                baseDetail.run().currentTaskId(),
                baseDetail.run().leaseOwner(),
                baseDetail.run().leaseExpiresAt(),
                baseDetail.run().startedAt(),
                baseDetail.run().updatedAt(),
                baseDetail.run().completedAt(),
                baseDetail.run().totalTasks(),
                baseDetail.run().completedTasks(),
                baseDetail.run().failedTasks(),
                baseDetail.run().skippedTasks(),
                baseDetail.run().pausedOrWaitingTasks()
        );

        List<TaskStatusSnapshot> taskSnapshots = new ArrayList<>();
        List<VerificationReportDto> verificationReports = new ArrayList<>();
        for (WorkflowDashboardFacade.TaskStatusDto t : baseDetail.tasks()) {
            List<AttemptSummary> attempts = t.attempts().stream()
                    .map(a -> new AttemptSummary(
                            a.attemptId(),
                            a.attemptNumber(),
                            a.adapterId(),
                            a.promptHash(),
                            a.promptPreview(),
                            a.agentStatus(),
                            a.tokenTotal(),
                            a.startedAt(),
                            a.finishedAt()))
                    .toList();
            taskSnapshots.add(new TaskStatusSnapshot(
                    t.taskId(),
                    t.phase(),
                    t.status(),
                    t.attemptCount(),
                    t.maxRetries(),
                    t.lastError(),
                    t.updatedAt(),
                    attempts
            ));
            for (VerificationReport vr :
                    project.taskExecutionRepository().findVerificationReports(runId, new TaskId(t.taskId()))) {
                verificationReports.add(toVerificationReportDto(vr));
            }
        }

        List<ApprovalDecisionDto> approvals = baseDetail.approvals().stream()
                .map(a -> new ApprovalDecisionDto(
                        a.approvalId(), a.taskId(), a.decision(), a.decidedBy(), a.comment(), a.decidedAt()))
                .toList();
        List<AuditEventDto> auditEvents = baseDetail.auditEvents().stream()
                .map(e -> new AuditEventDto(
                        e.eventId(), e.taskId(), e.eventType(), e.payloadJson(), e.createdAt()))
                .toList();

        // Touch rawRun cleanly so unused warning is avoided if needed
        Objects.requireNonNull(rawRun);

        return new RunDetail(
                runSummary,
                taskSnapshots,
                verificationReports,
                approvals,
                auditEvents,
                baseDetail.totalTokens(),
                baseDetail.snapshotAt()
        );
    }

    public TaskDag getExecutionDag(String executionIdRaw) {
        RunId runId = new RunId(executionIdRaw);
        RegisteredProject project = locateProjectForRun(runId);
        ProjectConfig config = project.reloadConfig();
        TaskGraph graph = taskManager.loadTaskGraph(config);
        List<TaskExecutionRepository.TaskRecord> records =
                project.taskExecutionRepository().findTaskExecutionsByRun(runId);
        Map<TaskId, TaskExecutionRepository.TaskRecord> recMap = new LinkedHashMap<>();
        for (TaskExecutionRepository.TaskRecord r : records) {
            recMap.put(r.taskId(), r);
        }
        return buildTaskDag(runId.value(), graph, recMap);
    }

    public ExecutionLogsPage getExecutionLogs(String executionIdRaw, Long afterSequence, Integer limit) {
        RunId runId = new RunId(executionIdRaw);
        RegisteredProject project = locateProjectForRun(runId);
        int maxEntries = 200;
        if (limit != null) {
            if (limit < 1 || limit > 1000) {
                throw new ConfigurationException("limit must be between 1 and 1000");
            }
            maxEntries = limit;
        }
        long threshold = 0L;
        if (afterSequence != null) {
            if (afterSequence < 0L) {
                throw new ConfigurationException("afterSequence must be >= 0");
            }
            threshold = afterSequence;
        }

        List<ExecutionLogEntry> entries = new ArrayList<>();
        long maxSeq = threshold;

        // Combine persisted SQLite audit events + live SSE ring-buffer entries deterministically
        List<AuditEventRepository.AuditEventRecord> audits = project.auditEventRepository().findByRunId(runId);
        long syntheticAuditSeq = 0L;
        for (AuditEventRepository.AuditEventRecord audit : audits) {
            long seq = audit.eventId().orElse(++syntheticAuditSeq);
            if (seq > threshold) {
                entries.add(new ExecutionLogEntry(
                        seq,
                        "AUDIT_EVENT",
                        "INFO",
                        audit.taskId().map(TaskId::value).orElse(null),
                        redact(audit.eventType()),
                        redact(audit.payloadJson()),
                        audit.createdAt().toString()
                ));
                maxSeq = Math.max(maxSeq, seq);
            }
        }

        for (ExecutionEventHub.StoredEvent stored :
                eventHub.recentEventsForExecution(runId.value(), threshold, maxEntries)) {
            long seq = stored.sequence() + 1_000_000L;
            if (seq > threshold) {
                String source = "LOG_LINE".equals(stored.event().eventType())
                        ? "WORKER_LOG"
                        : "EXECUTION_EVENT";
                String level = stored.event().eventType().contains("FAIL")
                        || stored.event().eventType().contains("TIMED_OUT") ? "ERROR" : "INFO";
                entries.add(new ExecutionLogEntry(
                        seq,
                        source,
                        level,
                        stored.event().taskId(),
                        stored.event().eventType(),
                        redact(stored.event().message()),
                        stored.event().occurredAt()
                ));
                maxSeq = Math.max(maxSeq, seq);
            }
        }

        entries.sort(Comparator.comparing(ExecutionLogEntry::timestamp).thenComparingLong(ExecutionLogEntry::sequence));
        if (entries.size() > maxEntries) {
            entries = new ArrayList<>(entries.subList(0, maxEntries));
            maxSeq = entries.getLast().sequence();
        }
        return new ExecutionLogsPage(runId.value(), entries, maxSeq);
    }

    public ControlActionResult pauseExecution(String executionIdRaw) {
        RunId runId = new RunId(executionIdRaw);
        RegisteredProject project = locateProjectForRun(runId);
        return supervisor.pauseExecution(project, runId);
    }

    public ControlActionResult resumeExecution(String executionIdRaw, ResumeRequest req) {
        RunId runId = new RunId(executionIdRaw);
        RegisteredProject project = locateProjectForRun(runId);
        return supervisor.resumeExecution(project, runId, req);
    }

    public ControlActionResult cancelExecution(String executionIdRaw) {
        RunId runId = new RunId(executionIdRaw);
        RegisteredProject project = locateProjectForRun(runId);
        return supervisor.cancelExecution(project, runId);
    }

    public ApprovalQueue listApprovals(String projectIdFilter, String executionIdFilter) {
        List<RegisteredProject> targets;
        if (projectIdFilter != null && !projectIdFilter.isBlank()) {
            targets = List.of(resolveRegisteredProject(projectIdFilter.trim()));
        } else {
            targets = registry.listProjects();
        }

        RunId runFilter = (executionIdFilter != null && !executionIdFilter.isBlank())
                ? new RunId(executionIdFilter.trim())
                : null;

        List<PendingApprovalItem> pending = new ArrayList<>();
        List<ApprovalDecisionDto> history = new ArrayList<>();

        for (RegisteredProject project : targets) {
            ProjectConfig config = project.reloadConfig();
            TaskGraph graph = taskManager.loadTaskGraph(config);

            List<RunRepository.RunRecord> runs = runFilter != null
                    ? project.runRepository().findById(runFilter).map(List::of).orElse(List.of())
                    : project.runRepository().findAll();

            for (RunRepository.RunRecord run : runs) {
                List<TaskExecutionRepository.TaskRecord> taskRecords =
                        project.taskExecutionRepository().findTaskExecutionsByRun(run.runId());
                List<TaskExecutionRepository.ApprovalRecord> runApprovals =
                        project.taskExecutionRepository().findApprovalsByRun(run.runId());
                for (TaskExecutionRepository.TaskRecord rec : taskRecords) {
                    if (isAwaitingOperatorApproval(rec, runApprovals)) {
                        Optional<TaskDefinition> defOpt = graph.findTask(rec.taskId());
                        String title = defOpt.map(d -> redact(d.title())).orElse(rec.taskId().value());
                        ExecutionMode effMode = defOpt.map(TaskDefinition::executionMode).orElse(run.executionMode());
                        String promptPreview = project.taskExecutionRepository()
                                .findAttempts(run.runId(), rec.taskId())
                                .stream()
                                .reduce((first, second) -> second)
                                .flatMap(TaskExecutionRepository.AttemptRecord::promptPreview)
                                .map(this::redact)
                                .orElse(null);

                        pending.add(new PendingApprovalItem(
                                run.runId().value() + ":" + rec.taskId().value(),
                                run.runId().value(),
                                project.projectId(),
                                rec.taskId().value(),
                                title,
                                redact(rec.phase()),
                                effMode.name(),
                                rec.lastError().map(this::redact)
                                        .orElse("Task requires explicit operator approval under "
                                                + run.executionMode().name() + " mode"),
                                "APPROVE_OR_REJECT_TASK",
                                promptPreview,
                                rec.updatedAt().toString()
                        ));
                    }
                }
                for (TaskExecutionRepository.ApprovalRecord apr : runApprovals) {
                    history.add(new ApprovalDecisionDto(
                            apr.approvalId(),
                            apr.taskId().value(),
                            redact(apr.decision()),
                            redact(apr.decidedBy()),
                            apr.comment().map(this::redact).orElse(null),
                            apr.decidedAt().toString()
                    ));
                }
            }
        }
        history.sort(Comparator.comparing(ApprovalDecisionDto::decidedAt).reversed());
        return new ApprovalQueue(pending, history);
    }

    public ApprovalActionResult decideApproval(
            String approvalIdRaw,
            boolean approved,
            ApprovalDecisionInput input
    ) {
        Objects.requireNonNull(input, "input must not be null");
        if (input.decidedBy() == null || input.decidedBy().isBlank()) {
            throw new ConfigurationException("decidedBy must not be blank");
        }
        if (input.decidedBy().length() > 128) {
            throw new ConfigurationException("decidedBy must not exceed 128 characters");
        }
        if (input.comment() != null && input.comment().length() > 2000) {
            throw new ConfigurationException("comment must not exceed 2000 characters");
        }

        Matcher m = APPROVAL_ID_PATTERN.matcher(approvalIdRaw == null ? "" : approvalIdRaw);
        if (!m.matches()) {
            throw new ConfigurationException("Invalid approvalId format (expected {executionId}:{taskId})");
        }
        RunId runId = new RunId(m.group(1));
        TaskId taskId = new TaskId(m.group(2));

        RegisteredProject project = locateProjectForRun(runId);
        TaskExecutionRepository.TaskRecord taskRec = project.taskExecutionRepository()
                .findTaskExecution(runId, taskId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Pending approval task not found: " + approvalIdRaw));

        if (taskRec.status() != TaskStatus.WAITING_FOR_APPROVAL
                && taskRec.status() != TaskStatus.PAUSED_FOR_INTERVENTION
                && taskRec.status() != TaskStatus.PAUSED
                && taskRec.status() != TaskStatus.READY
                && taskRec.status() != TaskStatus.PENDING) {
            throw new IllegalStateTransitionException(
                    taskRec.status(),
                    TaskStatus.READY,
                    "Task " + taskId.value() + " is not awaiting approval (status=" + taskRec.status() + ")");
        }

        WorkflowDashboardFacade facade = createFacade(project);
        WorkflowDashboardFacade.ApprovalActionResultDto res = facade.submitApproval(
                runId,
                taskId,
                approved,
                input.decidedBy().trim(),
                input.comment()
        );
        return new ApprovalActionResult(
                res.approvalId(),
                res.runId(),
                res.taskId(),
                res.decision(),
                res.decidedBy(),
                res.comment(),
                res.decidedAt()
        );
    }

    private static boolean isAwaitingOperatorApproval(
            TaskExecutionRepository.TaskRecord rec,
            List<TaskExecutionRepository.ApprovalRecord> runApprovals
    ) {
        if (rec.status() == TaskStatus.WAITING_FOR_APPROVAL) {
            return true;
        }
        if (rec.status() != TaskStatus.PAUSED_FOR_INTERVENTION) {
            return false;
        }
        boolean deferred = false;
        String latestDecision = null;
        for (TaskExecutionRepository.ApprovalRecord apr : runApprovals) {
            if (!apr.taskId().equals(rec.taskId())) {
                continue;
            }
            latestDecision = apr.decision();
            if ("dashboard-non-interactive".equals(apr.decidedBy())
                    || "cli-non-interactive".equals(apr.decidedBy())) {
                deferred = true;
            }
        }
        return deferred
                && !"PRE_APPROVED".equals(latestDecision)
                && !"APPROVED".equals(latestDecision)
                && !"MODIFIED_AND_APPROVED".equals(latestDecision);
    }

    public List<AgentAdapterStatus> listAgents(String projectIdFilter) {
        RegisteredProject scopedProject = (projectIdFilter != null && !projectIdFilter.isBlank())
                ? resolveRegisteredProject(projectIdFilter.trim())
                : null;
        ProjectConfig scopedConfig = scopedProject != null ? scopedProject.reloadConfig() : null;

        Map<String, TaskExecutionRepository.AttemptRecord> latestAttemptByAdapter = new LinkedHashMap<>();
        Map<String, String> latestRunIdByAttemptId = new LinkedHashMap<>();
        List<RegisteredProject> projectsToScan = scopedProject != null
                ? List.of(scopedProject)
                : registry.listProjects();
        for (RegisteredProject p : projectsToScan) {
            for (RunRepository.RunRecord run : p.runRepository().findAll()) {
                for (TaskExecutionRepository.TaskRecord rec :
                        p.taskExecutionRepository().findTaskExecutionsByRun(run.runId())) {
                    for (TaskExecutionRepository.AttemptRecord att :
                            p.taskExecutionRepository().findAttempts(run.runId(), rec.taskId())) {
                        TaskExecutionRepository.AttemptRecord prev = latestAttemptByAdapter.get(att.adapterId());
                        if (prev == null || att.startedAt().isAfter(prev.startedAt())) {
                            latestAttemptByAdapter.put(att.adapterId(), att);
                            latestRunIdByAttemptId.put(att.attemptId(), run.runId().value());
                        }
                    }
                }
            }
        }

        List<AgentAdapterStatus> statuses = new ArrayList<>();
        for (AgentAdapter adapter : supervisor.availableAdapters()) {
            AdapterCapabilities caps = adapter.capabilities();
            HealthStatus health = safeHealthCheck(adapter);
            boolean enabled = true;
            if (caps.experimental()) {
                enabled = scopedConfig != null && scopedConfig.defaults().allowExperimentalAdapters();
            }
            TaskExecutionRepository.AttemptRecord lastAttempt = latestAttemptByAdapter.get(adapter.adapterId());

            statuses.add(new AgentAdapterStatus(
                    adapter.adapterId(),
                    mapAdapterType(adapter.adapterId(), caps.experimental()),
                    caps.experimental(),
                    enabled,
                    health.healthy(),
                    redact(health.summary()),
                    new AdapterCapabilitiesDto(
                            caps.supportsStreaming(),
                            caps.supportsCancellation(),
                            caps.supportsSandbox(),
                            caps.supportsSessionResume(),
                            Math.max(1, 32_000)
                    ),
                    lastAttempt != null ? latestRunIdByAttemptId.get(lastAttempt.attemptId()) : null,
                    lastAttempt != null ? lastAttempt.taskId().value() : null,
                    lastAttempt != null ? lastAttempt.agentStatus().map(this::redact).orElse(null) : null,
                    lastAttempt != null ? lastAttempt.finishedAt().map(Instant::toString).orElse(null) : null
            ));
        }
        return List.copyOf(statuses);
    }

    private RegisteredProject resolveRegisteredProject(String projectId) {
        ProjectRegistry.OptionalRegistered lookup = registry.requireProject(projectId);
        if (!lookup.isPresent()) {
            throw new ResourceNotFoundException("Registered project not found: " + lookup.missingId());
        }
        return lookup.project();
    }

    private RegisteredProject locateProjectForRun(RunId runId) {
        for (RegisteredProject project : registry.listProjects()) {
            if (project.runRepository().findById(runId).isPresent()) {
                return project;
            }
        }
        throw new ResourceNotFoundException("Workflow run not found: " + runId.value());
    }

    private ProjectSummary buildProjectSummary(RegisteredProject project) {
        ProjectConfig config = project.reloadConfig();
        TaskGraph graph = taskManager.loadTaskGraph(config);
        Optional<RunRepository.RunRecord> latestRun = project.runRepository().findLatest();
        Map<TaskId, TaskExecutionRepository.TaskRecord> recMap = loadTaskRecordMap(project, latestRun);

        int total = graph.size();
        int completed = 0;
        int running = 0;
        int failed = 0;
        int pending = 0;

        for (TaskDefinition def : graph.orderedTasks()) {
            TaskExecutionRepository.TaskRecord rec = recMap.get(def.id());
            TaskStatus status = rec != null ? rec.status() : TaskStatus.PENDING;
            switch (status) {
                case COMPLETED, SKIPPED -> completed++;
                case RUNNING, VERIFYING, SUBMITTED, RETRYING -> running++;
                case FAILED -> failed++;
                default -> pending++;
            }
        }
        double pct = total == 0 ? 0.0 : Math.round((completed * 1000.0) / total) / 10.0;

        return new ProjectSummary(
                project.projectId(),
                redact(config.project().name()),
                redact(config.project().version()),
                config.defaults().workflow(),
                config.defaults().executionMode().name(),
                redact(config.defaults().preferredAdapter()),
                latestRun.map(r -> r.runId().value()).orElse(null),
                latestRun.map(RunRepository.RunRecord::status).orElse(null),
                total,
                completed,
                pending,
                running,
                failed,
                pct
        );
    }

    private ProjectDetail buildProjectDetail(RegisteredProject project) {
        ProjectSummary summary = buildProjectSummary(project);
        ProjectConfig config = project.reloadConfig();
        return new ProjectDetail(
                summary,
                redact(config.project().language()),
                redact(config.project().javaVersion()),
                redact(config.project().buildTool()),
                new WorkspacePathsDto(
                        config.paths().docsDir(),
                        config.paths().tasksDir(),
                        config.paths().workflowsDir(),
                        config.paths().skillsDir(),
                        config.paths().rulesDir(),
                        config.paths().templatesDir(),
                        config.paths().databaseFile(),
                        config.paths().logsDir()
                ),
                config.defaults().fallbackAdapters(),
                config.defaults().allowExperimentalAdapters(),
                config.defaults().sandboxEnabled(),
                config.defaults().maxPromptTokens(),
                config.defaults().taskTimeoutSeconds(),
                config.defaults().maxRetries(),
                config.rules().active(),
                config.verification().requireIndependentVerification(),
                config.verification().commandAllowlistPrefixes(),
                config.verification().commandDenylistPatterns()
        );
    }

    private WorkflowDashboardFacade createFacade(RegisteredProject project) {
        DefaultWorkflowEngine controlEngine = supervisor.buildControlEngine(project);
        ApprovalManager approvalManager = controlEngine.approvalManager();
        return new WorkflowDashboardFacade(
                project.runRepository(),
                project.taskExecutionRepository(),
                project.auditEventRepository(),
                controlEngine,
                approvalManager,
                run -> taskManager.loadTaskGraph(project.reloadConfig()),
                run -> Optional.empty(),
                redactor,
                clock
        );
    }

    private RunSummary toRunSummary(
            String projectId,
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
        return new RunSummary(
                run.runId().value(),
                projectId,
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

    private TaskDag buildTaskDag(
            String runId,
            TaskGraph taskGraph,
            Map<TaskId, TaskExecutionRepository.TaskRecord> recMap
    ) {
        Map<TaskId, TaskStatus> statusLookup = computeStatusLookup(taskGraph, recMap);
        List<String> topoOrder = new ArrayList<>();
        List<TaskDagNode> nodes = new ArrayList<>();
        List<TaskDagEdge> edges = new ArrayList<>();
        String nextEligible = null;

        for (TaskDefinition task : taskGraph.orderedTasks()) {
            TaskId id = task.id();
            topoOrder.add(id.value());
            TaskExecutionRepository.TaskRecord rec = recMap.get(id);
            TaskStatus status = statusLookup.getOrDefault(id, TaskStatus.PENDING);
            boolean eligible = isEligible(task, taskGraph, status, statusLookup);
            if (nextEligible == null && eligible) {
                nextEligible = id.value();
            }

            List<String> deps = taskGraph.dependenciesOf(id).stream().map(TaskId::value).toList();
            List<String> dependents = taskGraph.dependentsOf(id).stream().map(TaskId::value).toList();
            for (String dep : deps) {
                edges.add(new TaskDagEdge(dep, id.value()));
            }
            nodes.add(new TaskDagNode(
                    id.value(),
                    redact(task.title()),
                    redact(task.phase()),
                    task.priority().name(),
                    task.executionMode().name(),
                    status.name(),
                    eligible,
                    rec != null ? rec.attemptCount() : 0,
                    rec != null ? rec.maxRetries() : task.maxRetries(),
                    rec != null ? rec.lastError().map(this::redact).orElse(null) : null,
                    deps,
                    dependents
            ));
        }

        return new TaskDag(runId, topoOrder, nextEligible, nodes, edges, clock.instant().toString());
    }

    private TaskSummary toTaskSummary(
            TaskDefinition def,
            TaskGraph graph,
            TaskExecutionRepository.TaskRecord rec,
            TaskStatus status,
            boolean eligible
    ) {
        return new TaskSummary(
                def.id().value(),
                redact(def.title()),
                redact(def.phase()),
                def.priority().name(),
                def.executionMode().name(),
                status.name(),
                graph.dependenciesOf(def.id()).stream().map(TaskId::value).toList(),
                eligible,
                rec != null ? rec.attemptCount() : 0,
                rec != null ? rec.maxRetries() : def.maxRetries(),
                rec != null ? rec.lastError().map(this::redact).orElse(null) : null,
                rec != null ? rec.updatedAt().toString() : null
        );
    }

    private AttemptSummary toAttemptSummary(TaskExecutionRepository.AttemptRecord att) {
        return new AttemptSummary(
                att.attemptId(),
                att.attemptNumber(),
                redact(att.adapterId()),
                redact(att.promptHash()),
                att.promptPreview().map(this::redact).orElse(null),
                att.agentStatus().map(this::redact).orElse(null),
                att.tokenTotal(),
                att.startedAt().toString(),
                att.finishedAt().map(Instant::toString).orElse(null)
        );
    }

    private VerificationReportDto toVerificationReportDto(VerificationReport vr) {
        List<CheckResultDto> checks = vr.checks().stream()
                .map(c -> new CheckResultDto(
                        redact(c.checkName()),
                        c.passed(),
                        redact(c.details()),
                        c.durationMillis()))
                .toList();
        return new VerificationReportDto(
                vr.taskId().value(),
                vr.attemptNumber(),
                vr.passed(),
                checks,
                vr.verifiedAt().toString()
        );
    }

    private Optional<RunRepository.RunRecord> resolveOptionalRunScope(RegisteredProject project, String runIdRaw) {
        if (runIdRaw == null || runIdRaw.isBlank()) {
            return project.runRepository().findLatest();
        }
        RunId runId = new RunId(runIdRaw.trim());
        RunRepository.RunRecord found = project.runRepository().findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId.value()));
        return Optional.of(found);
    }

    private static Map<TaskId, TaskExecutionRepository.TaskRecord> loadTaskRecordMap(
            RegisteredProject project, Optional<RunRepository.RunRecord> runScope) {
        if (runScope.isEmpty()) {
            return Map.of();
        }
        Map<TaskId, TaskExecutionRepository.TaskRecord> map = new LinkedHashMap<>();
        for (TaskExecutionRepository.TaskRecord rec :
                project.taskExecutionRepository().findTaskExecutionsByRun(runScope.get().runId())) {
            map.put(rec.taskId(), rec);
        }
        return map;
    }

    private static Map<TaskId, TaskStatus> computeStatusLookup(
            TaskGraph graph, Map<TaskId, TaskExecutionRepository.TaskRecord> recMap) {
        Map<TaskId, TaskStatus> lookup = new LinkedHashMap<>();
        for (TaskDefinition def : graph.orderedTasks()) {
            TaskExecutionRepository.TaskRecord rec = recMap.get(def.id());
            lookup.put(def.id(), rec != null ? rec.status() : TaskStatus.PENDING);
        }
        return lookup;
    }

    private static boolean isEligible(
            TaskDefinition task,
            TaskGraph graph,
            TaskStatus currentStatus,
            Map<TaskId, TaskStatus> statusLookup
    ) {
        if (currentStatus != TaskStatus.PENDING && currentStatus != TaskStatus.READY) {
            return false;
        }
        for (TaskId dep : graph.dependenciesOf(task.id())) {
            TaskStatus depStatus = statusLookup.getOrDefault(dep, TaskStatus.PENDING);
            if (depStatus != TaskStatus.COMPLETED && depStatus != TaskStatus.SKIPPED) {
                return false;
            }
        }
        return true;
    }

    private HealthStatus safeHealthCheck(AgentAdapter adapter) {
        try {
            return adapter.checkHealth();
        } catch (RuntimeException ex) {
            return HealthStatus.unhealthy(
                    "Health probe failed: " + redactor.redact(String.valueOf(ex.getMessage())));
        }
    }

    private static String mapAdapterType(String adapterId, boolean experimental) {
        if (experimental) {
            return "IDE_EXPERIMENTAL";
        }
        return switch (adapterId) {
            case "mock" -> "MOCK";
            case "python-sdk-bridge" -> "PYTHON_IPC";
            default -> "CLI";
        };
    }

    private static TaskId parseTaskId(String raw) {
        if (raw == null || !TASK_ID_PATTERN.matcher(raw).matches()) {
            throw new ConfigurationException("Invalid taskId format (expected TASK-XXX)");
        }
        return new TaskId(raw);
    }

    private static TaskStatus parseTaskStatusFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return TaskStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid task status filter: " + raw);
        }
    }

    private static Priority parsePriorityFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Priority.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid priority filter: " + raw);
        }
    }

    private static ExecutionMode parseExecutionModeFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ExecutionMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid executionMode filter: " + raw);
        }
    }

    private String redact(String raw) {
        return raw == null ? null : redactor.redact(raw);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
