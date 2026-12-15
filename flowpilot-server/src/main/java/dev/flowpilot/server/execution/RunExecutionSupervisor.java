package dev.flowpilot.server.execution;

import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.recovery.InterventionListener;
import dev.flowpilot.engine.router.CapabilityRequirements;
import dev.flowpilot.engine.router.DefaultAgentRouter;
import dev.flowpilot.engine.router.RoutingPolicy;
import dev.flowpilot.engine.security.SecurityPolicyEnforcer;
import dev.flowpilot.engine.workflow.AgentDispatchResult;
import dev.flowpilot.engine.workflow.AgentDispatcher;
import dev.flowpilot.engine.workflow.ApprovalChannel;
import dev.flowpilot.engine.workflow.ApprovalDecision;
import dev.flowpilot.engine.workflow.ApprovalManager;
import dev.flowpilot.engine.workflow.ApprovalMode;
import dev.flowpilot.engine.workflow.ApprovalPolicy;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.ExecutionEvent;
import dev.flowpilot.engine.workflow.ExecutionEventType;
import dev.flowpilot.engine.workflow.ExecutionStrategy;
import dev.flowpilot.engine.workflow.PromptAssembler;
import dev.flowpilot.engine.workflow.TaskDependenciesPolicy;
import dev.flowpilot.engine.workflow.TransitionEvaluator;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowParser;
import dev.flowpilot.engine.workflow.WorkflowResumeRequest;
import dev.flowpilot.engine.workflow.WorkflowRunRequest;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.engine.workflow.WorkflowValidator;
import dev.flowpilot.prompt.DefaultPromptEngine;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.server.config.ProjectRegistry.RegisteredProject;
import dev.flowpilot.server.dto.DashboardDtos.ControlActionResult;
import dev.flowpilot.server.dto.DashboardDtos.ResumeRequest;
import dev.flowpilot.server.dto.DashboardDtos.StartExecutionRequest;
import dev.flowpilot.server.http.ApiErrorMapper.ResourceNotFoundException;
import dev.flowpilot.server.sse.ExecutionEventHub;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.document.DocumentRecord;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-scoped execution supervisor launching asynchronous {@link DefaultWorkflowEngine} runs on
 * managed Java 21 virtual threads, preventing duplicate in-flight submissions, honoring leases and
 * idempotency, bridging {@link ExecutionEventHub}, and ensuring graceful shutdown (DOC-207).
 */
public final class RunExecutionSupervisor implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RunExecutionSupervisor.class);
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(5);

    private final ExecutionEventHub eventHub;
    private final SecretRedactor redactor;
    private final Clock clock;
    private final List<AgentAdapter> adapterOverrides;
    private final TaskManager taskManager = new TaskManager();
    private final WorkflowParser workflowParser = new WorkflowParser();
    private final WorkflowValidator workflowValidator = new WorkflowValidator();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<String, ActiveExecution> activeRuns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> runAdapterOverrides = new ConcurrentHashMap<>();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public RunExecutionSupervisor(
            ExecutionEventHub eventHub,
            SecretRedactor redactor,
            Clock clock,
            List<AgentAdapter> adapterOverrides
    ) {
        this.eventHub = Objects.requireNonNull(eventHub, "eventHub must not be null");
        this.redactor = Objects.requireNonNull(redactor, "redactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.adapterOverrides = adapterOverrides == null ? List.of() : List.copyOf(adapterOverrides);
    }

    /**
     * Validates inputs synchronously, guards against duplicate active runs, and starts asynchronous
     * sequential execution via {@link DefaultWorkflowEngine#execute(WorkflowRunRequest)}.
     */
    public ControlActionResult startExecution(RegisteredProject project, StartExecutionRequest req) {
        Objects.requireNonNull(project, "project must not be null");
        Objects.requireNonNull(req, "request must not be null");
        ensureAcceptingRuns();

        if (req.ownerId() == null || req.ownerId().isBlank()) {
            throw new ConfigurationException("ownerId must not be blank");
        }
        String ownerId = req.ownerId().trim();
        if (ownerId.length() > 128) {
            throw new ConfigurationException("ownerId must not exceed 128 characters");
        }

        // Prevent concurrent run conflicts on the same project if another active run owns execution
        for (ActiveExecution active : activeRuns.values()) {
            if (active.projectId().equals(project.projectId()) && !active.future().isDone()) {
                throw new DuplicateSubmissionException(
                        "An execution run is already active for project '" + project.projectId()
                                + "' (runId=" + active.runId().value() + ")");
            }
        }

        ProjectConfig config = project.reloadConfig();
        Path workflowFile = resolveWorkflowFile(config, req.workflowPath());
        WorkflowDefinition baseWorkflow = workflowParser.parse(workflowFile);
        TaskGraph graph = taskManager.loadTaskGraph(config);

        ExecutionMode modeOverride = parseOptionalExecutionMode(req.executionMode());
        WorkflowDefinition effectiveWorkflow = applyExecutionOverrides(
                baseWorkflow, graph, modeOverride, req.fromTaskId());
        workflowValidator.validateAgainstTaskGraph(effectiveWorkflow, graph);

        DefaultAgentRouter router = buildRouter();
        RoutingPolicy routingPolicy = buildRoutingPolicy(config, req.adapterId());
        router.selectAdapter(routingPolicy, CapabilityRequirements.none());

        RunId runId = RunId.generate();
        if (req.adapterId() != null && !req.adapterId().isBlank()) {
            runAdapterOverrides.put(runId.value(), req.adapterId().trim());
        }
        DefaultWorkflowEngine engine = buildExecutionEngine(
                project, config, effectiveWorkflow, router, routingPolicy, runId);

        ActiveExecution active = new ActiveExecution(project.projectId(), runId, engine, new CompletableFuture<>());
        if (activeRuns.putIfAbsent(runId.value(), active) != null) {
            throw new DuplicateSubmissionException("Duplicate run submission: " + runId.value());
        }

        WorkflowRunRequest runRequest = new WorkflowRunRequest(
                Optional.of(runId),
                effectiveWorkflow,
                graph,
                config.workspaceRoot(),
                project.projectId(),
                ownerId,
                WorkflowRunRequest.DEFAULT_LEASE_TTL,
                Map.of(),
                List.of(eventHub.asExecutionListener(project.projectId())),
                List.of(interventionEvent -> eventHub.publishLogLine(
                        project.projectId(),
                        interventionEvent.runId().value(),
                        interventionEvent.taskId().value(),
                        "INTERVENTION REQUIRED [" + interventionEvent.failureCategory() + "]: "
                                + redactor.redact(interventionEvent.failureReason())))
        );

        executor.submit(() -> executeAsync(project, active, runRequest));

        return new ControlActionResult(
                runId.value(),
                "START",
                true,
                "RUNNING",
                "Started workflow execution " + runId.value() + " for project '" + project.projectId() + "'",
                clock.instant().toString()
        );
    }

    /**
     * Requests cooperative safe-boundary pause for an active run.
     */
    public ControlActionResult pauseExecution(RegisteredProject project, RunId runId) {
        Objects.requireNonNull(project, "project must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        RunRepository.RunRecord existing = requireExistingRun(project, runId);

        ActiveExecution active = activeRuns.get(runId.value());
        DefaultWorkflowEngine engine = active != null ? active.engine() : buildControlEngine(project);
        boolean paused = engine.pause(runId);
        if (!paused) {
            throw new IllegalStateTransitionException(
                    TaskStatus.COMPLETED,
                    TaskStatus.PAUSED,
                    "Run " + runId.value() + " cannot be paused from status " + existing.status());
        }

        RunRepository.RunRecord updated = project.runRepository().findById(runId).orElse(existing);
        return new ControlActionResult(
                runId.value(),
                "PAUSE",
                true,
                updated.status(),
                "Pause requested for workflow run " + runId.value(),
                clock.instant().toString()
        );
    }

    /**
     * Resumes a paused, waiting-for-approval, or intervened run from its SQLite checkpoint asynchronously.
     */
    public ControlActionResult resumeExecution(RegisteredProject project, RunId runId, ResumeRequest req) {
        Objects.requireNonNull(project, "project must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(req, "req must not be null");
        ensureAcceptingRuns();

        if (req.ownerId() == null || req.ownerId().isBlank()) {
            throw new ConfigurationException("ownerId must not be blank");
        }
        String ownerId = req.ownerId().trim();
        if (ownerId.length() > 128) {
            throw new ConfigurationException("ownerId must not exceed 128 characters");
        }

        RunRepository.RunRecord existing = requireExistingRun(project, runId);
        if ("COMPLETED".equals(existing.status()) || "STOPPED".equals(existing.status())) {
            throw new IllegalStateTransitionException(
                    TaskStatus.STOPPED,
                    TaskStatus.READY,
                    "Cannot resume terminal workflow run " + runId.value() + " (status=" + existing.status() + ")");
        }

        ActiveExecution existingActive = activeRuns.get(runId.value());
        if (existingActive != null && !existingActive.future().isDone()) {
            throw new DuplicateSubmissionException("Run " + runId.value() + " is already executing");
        }

        ProjectConfig config = project.reloadConfig();
        Path workflowFile = resolveWorkflowForRun(config, existing.workflowId());
        WorkflowDefinition baseWorkflow = workflowParser.parse(workflowFile);
        TaskGraph graph = taskManager.loadTaskGraph(config);
        WorkflowDefinition effectiveWorkflow = applyExecutionOverrides(
                baseWorkflow, graph, existing.executionMode(), null);

        DefaultAgentRouter router = buildRouter();
        RoutingPolicy routingPolicy = buildRoutingPolicy(config, resolveAdapterForResume(project, runId));
        router.selectAdapter(routingPolicy, CapabilityRequirements.none());

        DefaultWorkflowEngine engine = buildExecutionEngine(
                project, config, effectiveWorkflow, router, routingPolicy, runId);

        ActiveExecution active = new ActiveExecution(project.projectId(), runId, engine, new CompletableFuture<>());
        if (activeRuns.putIfAbsent(runId.value(), active) != null) {
            throw new DuplicateSubmissionException("Run " + runId.value() + " is already executing");
        }

        boolean forceClaim = Boolean.TRUE.equals(req.forceClaim());
        boolean resetRetries = Boolean.TRUE.equals(req.resetRetries());
        WorkflowResumeRequest resumeRequest = new WorkflowResumeRequest(
                runId,
                effectiveWorkflow,
                graph,
                config.workspaceRoot(),
                ownerId,
                WorkflowRunRequest.DEFAULT_LEASE_TTL,
                forceClaim,
                resetRetries,
                req.remediationNote() != null && !req.remediationNote().isBlank()
                        ? Optional.of(redactor.redact(req.remediationNote().trim()))
                        : Optional.empty(),
                Map.of(),
                List.of(eventHub.asExecutionListener(project.projectId())),
                List.of(interventionEvent -> eventHub.publishLogLine(
                        project.projectId(),
                        interventionEvent.runId().value(),
                        interventionEvent.taskId().value(),
                        "INTERVENTION REQUIRED [" + interventionEvent.failureCategory() + "]: "
                                + redactor.redact(interventionEvent.failureReason())))
        );

        // Validate checkpoint/lease synchronously if already held by another live owner before spawning async thread.
        if (!forceClaim && existing.leaseOwner().isPresent()
                && existing.leaseExpiresAt().isPresent()
                && existing.leaseExpiresAt().get().isAfter(clock.instant())
                && !existing.leaseOwner().get().equals(ownerId)) {
            activeRuns.remove(runId.value(), active);
            throw new dev.flowpilot.domain.exception.LeaseConflictException(
                    "Active lease held by another owner for run " + runId.value());
        }

        executor.submit(() -> resumeAsync(project, active, resumeRequest));

        return new ControlActionResult(
                runId.value(),
                "RESUME",
                true,
                "RUNNING",
                "Resumed workflow execution " + runId.value() + " from SQLite checkpoint",
                clock.instant().toString()
        );
    }

    /**
     * Cancels/stops an active or paused workflow run via {@link DefaultWorkflowEngine#stop(RunId)} and
     * confirms persisted terminal {@code STOPPED} status before returning success.
     */
    public ControlActionResult cancelExecution(RegisteredProject project, RunId runId) {
        Objects.requireNonNull(project, "project must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        RunRepository.RunRecord existing = requireExistingRun(project, runId);

        ActiveExecution active = activeRuns.get(runId.value());
        DefaultWorkflowEngine engine = active != null ? active.engine() : buildControlEngine(project);
        boolean stopped = engine.stop(runId);

        if (active != null) {
            try {
                active.future().get(SHUTDOWN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception ex) {
                log.warn("Timed out awaiting completion of cancelled run {}: {}",
                        runId.value(), redactor.redact(String.valueOf(ex.getMessage())));
            }
        }

        RunRepository.RunRecord confirmed = project.runRepository().findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId.value()));
        if (!stopped && !"STOPPED".equals(confirmed.status())) {
            throw new IllegalStateTransitionException(
                    TaskStatus.COMPLETED,
                    TaskStatus.STOPPED,
                    "Run " + runId.value() + " could not be cancelled from status " + existing.status());
        }
        if (!"STOPPED".equals(confirmed.status())) {
            throw new IllegalStateTransitionException(
                    TaskStatus.RUNNING,
                    TaskStatus.STOPPED,
                    "Cancellation requested but engine reported status " + confirmed.status()
                            + " for run " + runId.value());
        }

        return new ControlActionResult(
                runId.value(),
                "CANCEL",
                true,
                confirmed.status(),
                "Cancelled workflow run " + runId.value() + " and confirmed STOPPED state",
                clock.instant().toString()
        );
    }

    /**
     * Builds a control-only {@link DefaultWorkflowEngine} for facade/approval delegation without dispatch capability.
     */
    public DefaultWorkflowEngine buildControlEngine(RegisteredProject project) {
        ApprovalManager approvalManager = new ApprovalManager(
                project.taskExecutionRepository(),
                project.auditEventRepository(),
                req -> ApprovalDecision.reject(
                        "dashboard-control",
                        "Control-only engine does not prompt interactively",
                        clock.instant()),
                clock);

        AgentDispatcher noOpDispatcher = new AgentDispatcher() {
            @Override
            public AgentDispatchResult submit(ExecutionRequest request) {
                throw new UnsupportedOperationException("Control engine cannot dispatch attempts");
            }

            @Override
            public String adapterIdFor(TaskDefinition task) {
                return "none";
            }

            @Override
            public void cancel(ExecutionHandle handle) {
            }
        };

        return new DefaultWorkflowEngine(
                project.runRepository(),
                project.taskExecutionRepository(),
                project.auditEventRepository(),
                project.stateManager(),
                project.leaseService(),
                (task, ctx) -> {
                    throw new UnsupportedOperationException("Control engine does not render prompts");
                },
                noOpDispatcher,
                List.of(),
                workflowValidator,
                new dev.flowpilot.engine.workflow.TransitionEvaluator(),
                delay -> { },
                (task, wf) -> Duration.ofSeconds(30),
                approvalManager,
                clock
        );
    }

    public List<AgentAdapter> availableAdapters() {
        return List.copyOf(buildAdaptersMap().values());
    }

    public boolean isRunActive(RunId runId) {
        ActiveExecution active = activeRuns.get(runId.value());
        return active != null && !active.future().isDone();
    }

    @Override
    public void close() {
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        for (ActiveExecution active : activeRuns.values()) {
            try {
                active.engine().stop(active.runId());
            } catch (RuntimeException ex) {
                log.warn("Error stopping run {} during shutdown: {}",
                        active.runId().value(), redactor.redact(String.valueOf(ex.getMessage())));
            }
        }
        for (ActiveExecution active : activeRuns.values()) {
            try {
                active.future().get(SHUTDOWN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
                // Best-effort wait during server shutdown.
            }
        }
        executor.shutdownNow();
        try {
            executor.awaitTermination(SHUTDOWN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        activeRuns.clear();
        runAdapterOverrides.clear();
    }

    private void executeAsync(RegisteredProject project, ActiveExecution active, WorkflowRunRequest runRequest) {
        try {
            WorkflowRunResult result = active.engine().execute(runRequest);
            active.future().complete(result);
        } catch (Throwable ex) {
            String safeMsg = redactor.redact(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            log.warn("Async execution failed for run {}: {}", active.runId().value(), safeMsg);
            eventHub.publishExecutionEvent(
                    project.projectId(),
                    ExecutionEvent.runEvent(ExecutionEventType.RUN_FAILED, active.runId(), safeMsg, clock.instant()));
            active.future().completeExceptionally(ex);
        } finally {
            activeRuns.remove(active.runId().value(), active);
        }
    }

    private void resumeAsync(RegisteredProject project, ActiveExecution active, WorkflowResumeRequest resumeRequest) {
        try {
            WorkflowRunResult result = active.engine().resume(resumeRequest);
            active.future().complete(result);
        } catch (Throwable ex) {
            String safeMsg = redactor.redact(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            log.warn("Async resume failed for run {}: {}", active.runId().value(), safeMsg);
            eventHub.publishExecutionEvent(
                    project.projectId(),
                    ExecutionEvent.runEvent(ExecutionEventType.RUN_FAILED, active.runId(), safeMsg, clock.instant()));
            active.future().completeExceptionally(ex);
        } finally {
            activeRuns.remove(active.runId().value(), active);
        }
    }

    private DefaultWorkflowEngine buildExecutionEngine(
            RegisteredProject project,
            ProjectConfig config,
            WorkflowDefinition workflow,
            DefaultAgentRouter router,
            RoutingPolicy routingPolicy,
            RunId runId
    ) {
        DocumentManager docManager = new DocumentManager();
        List<DocumentRecord> activeRules = docManager.loadActiveRules(config);
        DefaultPromptEngine promptEngine = new DefaultPromptEngine(docManager, clock);
        SecurityPolicyEnforcer securityEnforcer = SecurityPolicyEnforcer.fromProjectConfig(config, redactor);
        Duration verifyTimeout = Duration.ofSeconds(Math.max(1, workflow.timeoutPolicy().verificationTimeoutSeconds()));

        PromptAssembler promptAssembler = (task, ctx) -> promptEngine.render(
                config,
                new PromptContextRequest(
                        ctx.runId(),
                        task,
                        ctx.attemptNumber(),
                        Math.max(ctx.attemptNumber(), Math.max(1, task.maxRetries() + 1)),
                        config.workspaceRoot(),
                        activeRules,
                        List.of(),
                        ctx.previousVerificationReport(),
                        ctx.previousFailureReason()
                ));

        AgentEventListener hubAgentListener = eventHub.asAgentListener(project.projectId(), runId, null);
        AgentDispatcher dispatcher = router.toDispatcher(
                routingPolicy, CapabilityRequirements.none(), hubAgentListener);

        // Server never blocks HTTP threads or auto-approves gated tasks; instead it defers cleanly to WAITING_FOR_APPROVAL.
        ApprovalChannel nonInteractiveDashboardChannel = approvalRequest -> ApprovalDecision.reject(
                "dashboard-non-interactive",
                "Approval required for task " + approvalRequest.task().id().value()
                        + " via dashboard Approvals queue before explicit resume",
                clock.instant());

        ApprovalManager approvalManager = new ApprovalManager(
                project.taskExecutionRepository(),
                project.auditEventRepository(),
                nonInteractiveDashboardChannel,
                clock);

        return new DefaultWorkflowEngine(
                project.runRepository(),
                project.taskExecutionRepository(),
                project.auditEventRepository(),
                project.stateManager(),
                project.leaseService(),
                promptAssembler,
                dispatcher,
                securityEnforcer.createVerificationEngine(verifyTimeout, clock),
                workflowValidator,
                new TransitionEvaluator(),
                delay -> {
                    if (delay != null && !delay.isZero() && !delay.isNegative()) {
                        try {
                            Thread.sleep(Math.min(delay.toMillis(), 5000L));
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    }
                },
                (task, wf) -> Duration.ofSeconds(Math.max(1, wf.timeoutPolicy().defaultTaskTimeoutSeconds())),
                approvalManager,
                clock
        );
    }

    private DefaultAgentRouter buildRouter() {
        return new DefaultAgentRouter(new ArrayList<>(buildAdaptersMap().values()));
    }

    private Map<String, AgentAdapter> buildAdaptersMap() {
        Map<String, AgentAdapter> byId = new LinkedHashMap<>();
        for (AgentAdapter override : adapterOverrides) {
            byId.put(override.adapterId(), override);
        }
        if (byId.isEmpty()) {
            for (AgentAdapter spiAdapter : ServiceLoader.load(AgentAdapter.class)) {
                byId.putIfAbsent(spiAdapter.adapterId(), spiAdapter);
            }
            byId.putIfAbsent("mock", new MockAgentAdapter());
        }
        return byId;
    }

    private String resolveAdapterForResume(RegisteredProject project, RunId runId) {
        String remembered = runAdapterOverrides.get(runId.value());
        if (remembered != null && !remembered.isBlank()) {
            return remembered;
        }
        String persistedAdapter = project.taskExecutionRepository()
                .findTaskExecutionsByRun(runId).stream()
                .flatMap(t -> project.taskExecutionRepository().findAttempts(runId, t.taskId()).stream())
                .reduce((first, second) -> second)
                .map(TaskExecutionRepository.AttemptRecord::adapterId)
                .orElse(null);
        if (persistedAdapter != null && !persistedAdapter.isBlank()) {
            return persistedAdapter;
        }
        if (adapterOverrides.size() == 1) {
            return adapterOverrides.getFirst().adapterId();
        }
        return null;
    }

    private static RoutingPolicy buildRoutingPolicy(ProjectConfig config, String adapterOverride) {
        RoutingPolicy base = RoutingPolicy.fromProjectConfig(config);
        if (adapterOverride == null || adapterOverride.isBlank()) {
            return base;
        }
        String preferred = adapterOverride.trim();
        List<String> fallbacks = new ArrayList<>();
        if (!base.preferredAdapter().equals(preferred)) {
            fallbacks.add(base.preferredAdapter());
        }
        for (String existing : base.fallbackAdapters()) {
            if (!existing.equals(preferred) && !fallbacks.contains(existing)) {
                fallbacks.add(existing);
            }
        }
        return new RoutingPolicy(preferred, fallbacks, base.allowExperimentalAdapters());
    }

    private static Path resolveWorkflowFile(ProjectConfig config, String requestedWorkflowPath) {
        Path file = (requestedWorkflowPath == null || requestedWorkflowPath.isBlank())
                ? config.resolvedDefaultWorkflow()
                : config.resolveFilePath(requestedWorkflowPath.trim());
        if (!Files.exists(file) || !Files.isRegularFile(file)) {
            throw new ResourceNotFoundException("Workflow definition file not found");
        }
        return file;
    }

    private Path resolveWorkflowForRun(ProjectConfig config, String workflowId) {
        Path defaultFile = config.resolvedDefaultWorkflow();
        if (Files.isRegularFile(defaultFile)) {
            WorkflowDefinition def = workflowParser.parse(defaultFile);
            if (def.workflowId().equals(workflowId)) {
                return defaultFile;
            }
        }
        Path workflowsDir = config.resolvedWorkflowsDir();
        if (Files.isDirectory(workflowsDir)) {
            try (var stream = Files.list(workflowsDir)) {
                for (Path p : stream.sorted().toList()) {
                    String name = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                    if ((name.endsWith(".yaml") || name.endsWith(".yml")) && Files.isRegularFile(p)) {
                        try {
                            WorkflowDefinition candidate = workflowParser.parse(p);
                            if (candidate.workflowId().equals(workflowId)) {
                                return p;
                            }
                        } catch (ConfigurationException ignored) {
                            // Ignore unrelated workflow YAML parse error while locating run workflow.
                        }
                    }
                }
            } catch (java.io.IOException ex) {
                throw new ConfigurationException("Failed scanning workflows directory", ex);
            }
        }
        if (Files.isRegularFile(defaultFile)) {
            return defaultFile;
        }
        throw new ResourceNotFoundException("Workflow YAML not found for workflowId: " + workflowId);
    }

    private static ExecutionMode parseOptionalExecutionMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ExecutionMode.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid executionMode: " + raw);
        }
    }

    private WorkflowDefinition applyExecutionOverrides(
            WorkflowDefinition base,
            TaskGraph graph,
            ExecutionMode modeOverride,
            String fromTaskIdRaw
    ) {
        ExecutionStrategy strategy = base.executionStrategy();
        ApprovalPolicy approvalPolicy = base.approvalPolicy();
        TaskDependenciesPolicy depsPolicy = base.taskDependencies();

        if (modeOverride != null) {
            boolean forceTaskMode = modeOverride != ExecutionMode.HYBRID;
            strategy = new ExecutionStrategy(
                    strategy.type(),
                    strategy.maxParallelTasks(),
                    strategy.stopOnFirstUnrecoveredFailure(),
                    strategy.deterministicOrdering(),
                    forceTaskMode,
                    forceTaskMode ? Optional.of(modeOverride) : Optional.empty()
            );
            ApprovalMode overriddenApprovalMode = switch (modeOverride) {
                case MANUAL -> ApprovalMode.MANUAL;
                case AUTOMATIC -> ApprovalMode.AUTOMATIC;
                case HYBRID -> ApprovalMode.HYBRID;
            };
            Optional<ApprovalPolicy.AutoApproveCondition> autoApprove = modeOverride == ExecutionMode.HYBRID
                    ? approvalPolicy.autoApproveWhen()
                    : Optional.empty();
            Optional<ApprovalPolicy.RequireApprovalCondition> requireApproval = modeOverride == ExecutionMode.HYBRID
                    ? approvalPolicy.requireApprovalWhen()
                    : Optional.empty();
            approvalPolicy = new ApprovalPolicy(
                    overriddenApprovalMode,
                    Optional.of(modeOverride),
                    modeOverride == ExecutionMode.MANUAL,
                    approvalPolicy.showRenderedPromptPreview(),
                    approvalPolicy.allowPromptEditing(),
                    approvalPolicy.allowSkipAction(),
                    approvalPolicy.approvalTimeoutSeconds(),
                    approvalPolicy.autoApproveAuditTag(),
                    approvalPolicy.haltOnSecurityDenylistMatch(),
                    autoApprove,
                    requireApproval
            );
        }

        if (fromTaskIdRaw != null && !fromTaskIdRaw.isBlank()) {
            TaskId startId = new TaskId(fromTaskIdRaw.trim());
            List<TaskDefinition> resolved = workflowValidator.resolveTasks(base, graph);
            int startIdx = -1;
            for (int i = 0; i < resolved.size(); i++) {
                if (resolved.get(i).id().equals(startId)) {
                    startIdx = i;
                    break;
                }
            }
            if (startIdx < 0) {
                throw new ConfigurationException(
                        "fromTaskId '" + startId.value() + "' does not exist in workflow task scope");
            }
            List<String> slicedTaskIds = resolved.subList(startIdx, resolved.size()).stream()
                    .map(t -> t.id().value())
                    .toList();
            depsPolicy = new TaskDependenciesPolicy(
                    depsPolicy.sourceDir(),
                    depsPolicy.includePhases(),
                    slicedTaskIds,
                    depsPolicy.validateDagBeforeStart(),
                    depsPolicy.failOnCircularDependency(),
                    depsPolicy.failOnMissingDependency()
            );
        }

        return new WorkflowDefinition(
                base.workflowId(),
                base.workflowName(),
                base.version(),
                base.description(),
                strategy,
                approvalPolicy,
                base.retryPolicy(),
                base.timeoutPolicy(),
                depsPolicy,
                base.completionConditions(),
                base.failureHandling()
        );
    }

    private static RunRepository.RunRecord requireExistingRun(RegisteredProject project, RunId runId) {
        return project.runRepository().findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId.value()));
    }

    private void ensureAcceptingRuns() {
        if (shuttingDown.get()) {
            throw new IllegalStateTransitionException(
                    TaskStatus.RUNNING,
                    TaskStatus.STOPPED,
                    "Server is shutting down and cannot accept new execution runs");
        }
    }

    private record ActiveExecution(
            String projectId,
            RunId runId,
            DefaultWorkflowEngine engine,
            CompletableFuture<WorkflowRunResult> future
    ) {
    }
}
