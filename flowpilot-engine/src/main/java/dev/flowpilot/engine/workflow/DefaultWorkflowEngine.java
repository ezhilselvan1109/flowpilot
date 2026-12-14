package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.LeaseConflictException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.domain.spi.Verifier;
import dev.flowpilot.engine.recovery.FailureCategory;
import dev.flowpilot.engine.recovery.InterventionCoordinator;
import dev.flowpilot.engine.recovery.InterventionListener;
import dev.flowpilot.engine.recovery.RetryAndRecoveryEngine;
import dev.flowpilot.engine.verification.DefaultVerificationEngine;
import dev.flowpilot.engine.verification.VerificationEngine;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import dev.flowpilot.persistence.state.LeaseAndIdempotencyService;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Default sequential DAG implementation of {@link WorkflowEngine} (DOC-301, DOC-302, DOC-303, TASK-042..045).
 *
 * <p>Coordinates lease acquisition/release, deterministic task progression, conditional transitions
 * ({@code skip_if}, {@code on_success}, {@code on_failure}, {@code on_timeout}), bounded timeouts
 * with cooperative cancellation, retry loops with backoff/error-injection, interactive/automatic/hybrid
 * approval gating, pause/stop control signals, checkpoint recovery/resume, independent verification
 * ({@code RUNNING -> VERIFYING -> COMPLETED}), audit persistence, and defensive listener notification.
 */
public class DefaultWorkflowEngine implements WorkflowEngine {

    private static final Logger log = LoggerFactory.getLogger(DefaultWorkflowEngine.class);

    private final RunRepository runRepository;
    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final ExecutionStateManager stateManager;
    private final LeaseAndIdempotencyService leaseService;
    private final PromptAssembler promptAssembler;
    private final AgentDispatcher agentDispatcher;
    private final VerificationEngine verificationEngine;
    private final WorkflowValidator workflowValidator;
    private final TransitionEvaluator transitionEvaluator;
    private final RetryDelayStrategy retryDelayStrategy;
    private final BiFunction<TaskDefinition, WorkflowDefinition, Duration> timeoutResolver;
    private final ApprovalManager approvalManager;
    private final RetryAndRecoveryEngine retryAndRecoveryEngine;
    private final InterventionCoordinator interventionCoordinator;
    private final CheckpointRecoveryService checkpointRecoveryService;
    private final Clock clock;
    private final ConcurrentHashMap<RunId, ActiveRunControl> activeRuns = new ConcurrentHashMap<>();

    /**
     * Creates a {@code DefaultWorkflowEngine} with default validator, transition evaluator,
     * blocking retry backoff sleeper, standard seconds-based timeouts, and UTC clock.
     */
    public DefaultWorkflowEngine(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            PromptAssembler promptAssembler,
            AgentDispatcher agentDispatcher,
            List<Verifier> verifiers
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                leaseService,
                promptAssembler,
                agentDispatcher,
                verifiers,
                new WorkflowValidator(),
                Clock.systemUTC()
        );
    }

    /**
     * Creates a {@code DefaultWorkflowEngine} with explicit validator and clock dependencies.
     */
    public DefaultWorkflowEngine(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            PromptAssembler promptAssembler,
            AgentDispatcher agentDispatcher,
            List<Verifier> verifiers,
            WorkflowValidator workflowValidator,
            Clock clock
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                leaseService,
                promptAssembler,
                agentDispatcher,
                verifiers,
                workflowValidator,
                new TransitionEvaluator(),
                RetryDelayStrategy.blockingSleeper(),
                DefaultWorkflowEngine::defaultTimeoutFor,
                new ApprovalManager(
                        taskExecutionRepository,
                        auditEventRepository,
                        defaultUnsupportedApprovalChannel(),
                        clock),
                clock
        );
    }

    /**
     * Creates a {@code DefaultWorkflowEngine} with an explicit {@link ApprovalChannel}.
     */
    public DefaultWorkflowEngine(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            PromptAssembler promptAssembler,
            AgentDispatcher agentDispatcher,
            List<Verifier> verifiers,
            ApprovalChannel approvalChannel,
            Clock clock
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                leaseService,
                promptAssembler,
                agentDispatcher,
                verifiers,
                new WorkflowValidator(),
                new TransitionEvaluator(),
                RetryDelayStrategy.blockingSleeper(),
                DefaultWorkflowEngine::defaultTimeoutFor,
                new ApprovalManager(
                        taskExecutionRepository,
                        auditEventRepository,
                        Objects.requireNonNull(approvalChannel, "approvalChannel must not be null"),
                        clock),
                clock
        );
    }

    /**
     * Creates a {@code DefaultWorkflowEngine} with full control over transitions, backoff delays, and timeouts.
     */
    public DefaultWorkflowEngine(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            PromptAssembler promptAssembler,
            AgentDispatcher agentDispatcher,
            List<Verifier> verifiers,
            WorkflowValidator workflowValidator,
            TransitionEvaluator transitionEvaluator,
            RetryDelayStrategy retryDelayStrategy,
            BiFunction<TaskDefinition, WorkflowDefinition, Duration> timeoutResolver,
            Clock clock
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                leaseService,
                promptAssembler,
                agentDispatcher,
                verifiers,
                workflowValidator,
                transitionEvaluator,
                retryDelayStrategy,
                timeoutResolver,
                new ApprovalManager(
                        taskExecutionRepository,
                        auditEventRepository,
                        defaultUnsupportedApprovalChannel(),
                        clock),
                clock
        );
    }

    /**
     * Creates a {@code DefaultWorkflowEngine} with full control over transitions, backoff delays, timeouts,
     * and {@link ApprovalManager}.
     */
    public DefaultWorkflowEngine(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            PromptAssembler promptAssembler,
            AgentDispatcher agentDispatcher,
            List<Verifier> verifiers,
            WorkflowValidator workflowValidator,
            TransitionEvaluator transitionEvaluator,
            RetryDelayStrategy retryDelayStrategy,
            BiFunction<TaskDefinition, WorkflowDefinition, Duration> timeoutResolver,
            ApprovalManager approvalManager,
            Clock clock
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                leaseService,
                promptAssembler,
                agentDispatcher,
                new DefaultVerificationEngine(
                        Objects.requireNonNull(verifiers, "verifiers must not be null"),
                        Objects.requireNonNull(clock, "clock must not be null")),
                workflowValidator,
                transitionEvaluator,
                retryDelayStrategy,
                timeoutResolver,
                approvalManager,
                clock
        );
    }

    /**
     * Creates a {@code DefaultWorkflowEngine} with an explicit {@link VerificationEngine}.
     */
    public DefaultWorkflowEngine(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            PromptAssembler promptAssembler,
            AgentDispatcher agentDispatcher,
            VerificationEngine verificationEngine,
            WorkflowValidator workflowValidator,
            TransitionEvaluator transitionEvaluator,
            RetryDelayStrategy retryDelayStrategy,
            BiFunction<TaskDefinition, WorkflowDefinition, Duration> timeoutResolver,
            ApprovalManager approvalManager,
            Clock clock
    ) {
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository must not be null");
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.stateManager = Objects.requireNonNull(stateManager, "stateManager must not be null");
        this.leaseService = Objects.requireNonNull(leaseService, "leaseService must not be null");
        this.promptAssembler = Objects.requireNonNull(promptAssembler, "promptAssembler must not be null");
        this.agentDispatcher = Objects.requireNonNull(agentDispatcher, "agentDispatcher must not be null");
        this.verificationEngine = Objects.requireNonNull(verificationEngine, "verificationEngine must not be null");
        this.workflowValidator = Objects.requireNonNull(workflowValidator, "workflowValidator must not be null");
        this.transitionEvaluator = Objects.requireNonNull(
                transitionEvaluator, "transitionEvaluator must not be null");
        this.retryDelayStrategy = Objects.requireNonNull(retryDelayStrategy, "retryDelayStrategy must not be null");
        this.timeoutResolver = Objects.requireNonNull(timeoutResolver, "timeoutResolver must not be null");
        this.approvalManager = Objects.requireNonNull(approvalManager, "approvalManager must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        SecretRedactor redactor = new SecretRedactor();
        this.retryAndRecoveryEngine = new RetryAndRecoveryEngine(
                this.stateManager,
                this.auditEventRepository,
                redactor,
                duration -> this.retryDelayStrategy.await(duration),
                RetryAndRecoveryEngine.DEFAULT_MAX_DELAY_CAP,
                this.clock
        );
        this.interventionCoordinator = new InterventionCoordinator(
                this.taskExecutionRepository,
                this.auditEventRepository,
                this.stateManager,
                redactor,
                List.of(),
                this.clock
        );
        this.checkpointRecoveryService = new CheckpointRecoveryService(
                this.runRepository,
                this.taskExecutionRepository,
                this.auditEventRepository,
                this.stateManager,
                this.leaseService,
                this.interventionCoordinator,
                this.clock
        );
    }

    /**
     * Exposes the engine's {@link InterventionCoordinator} for querying persisted remediation summaries
     * and inspecting intervention state (TASK-074).
     */
    public InterventionCoordinator interventionCoordinator() {
        return interventionCoordinator;
    }

    /**
     * Exposes the engine's {@link ApprovalManager} for explicit operator pre-approvals.
     */
    public ApprovalManager approvalManager() {
        return approvalManager;
    }

    @Override
    public WorkflowRunResult execute(WorkflowRunRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        WorkflowDefinition workflow = request.workflow();
        workflowValidator.validateAgainstTaskGraph(workflow, request.taskGraph());

        RunId runId = request.runId().orElseGet(RunId::generate);
        Instant startedAt = clock.instant();
        String previousMdcRunId = MDC.get("runId");
        String previousMdcTaskId = MDC.get("taskId");
        MDC.put("runId", runId.value());

        try {
            ensureRunRecordExists(runId, request, startedAt);
            boolean leased = leaseService.acquireLease(runId, request.ownerId(), request.leaseTtl());
            if (!leased) {
                throw new LeaseConflictException(
                        "Failed to acquire active run lease for run " + runId.value()
                                + " by owner " + request.ownerId());
            }

            ActiveRunControl control = new ActiveRunControl();
            activeRuns.put(runId, control);
            try {
                List<TaskDefinition> orderedTasks = workflowValidator.resolveTasks(workflow, request.taskGraph());
                Map<TaskId, TaskStatus> statusByTask =
                        initializePendingTasks(runId, workflow, orderedTasks, startedAt);
                return runExecutionLoop(
                        runId,
                        workflow,
                        request.taskGraph(),
                        request.workspaceRoot(),
                        request.runtimeVariables(),
                        request.listeners(),
                        request.interventionListeners(),
                        orderedTasks,
                        statusByTask,
                        control,
                        startedAt,
                        false
                );
            } finally {
                activeRuns.remove(runId, control);
                releaseLeaseSafely(runId, request.ownerId());
            }
        } finally {
            restoreMdc("runId", previousMdcRunId);
            restoreMdc("taskId", previousMdcTaskId);
        }
    }

    @Override
    public boolean pause(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        ActiveRunControl control = activeRuns.get(runId);
        if (control != null) {
            return control.pauseRequested.compareAndSet(false, true);
        }
        return pauseOfflineRun(runId);
    }

    @Override
    public boolean stop(RunId runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        ActiveRunControl control = activeRuns.get(runId);
        if (control != null) {
            boolean newlyStopped = control.stopRequested.compareAndSet(false, true);
            ExecutionHandle activeHandle = control.activeHandle.getAndSet(null);
            if (activeHandle != null) {
                try {
                    agentDispatcher.cancel(activeHandle);
                } catch (RuntimeException ex) {
                    log.warn("Error cancelling handle {} during stop of run {}: {}",
                            activeHandle.handleId(), runId.value(), ex.getMessage());
                }
            }
            return newlyStopped;
        }
        return stopOfflineRun(runId);
    }

    @Override
    public WorkflowRunResult resume(WorkflowResumeRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        WorkflowDefinition workflow = request.workflow();
        workflowValidator.validateAgainstTaskGraph(workflow, request.taskGraph());

        RunId runId = request.runId();
        Instant resumedAt = clock.instant();
        String previousMdcRunId = MDC.get("runId");
        String previousMdcTaskId = MDC.get("taskId");
        MDC.put("runId", runId.value());

        try {
            List<TaskDefinition> orderedTasks = workflowValidator.resolveTasks(workflow, request.taskGraph());
            CheckpointRecoveryService.RecoveryPlan recoveryPlan =
                    checkpointRecoveryService.acquireLeaseAndRecover(request, orderedTasks);

            ActiveRunControl control = new ActiveRunControl();
            activeRuns.put(runId, control);
            try {
                return runExecutionLoop(
                        runId,
                        workflow,
                        request.taskGraph(),
                        request.workspaceRoot(),
                        request.runtimeVariables(),
                        request.listeners(),
                        request.interventionListeners(),
                        recoveryPlan.orderedTasks(),
                        new LinkedHashMap<>(recoveryPlan.taskStatuses()),
                        control,
                        recoveryPlan.runRecord().startedAt(),
                        true
                );
            } finally {
                activeRuns.remove(runId, control);
                releaseLeaseSafely(runId, request.ownerId());
            }
        } finally {
            restoreMdc("runId", previousMdcRunId);
            restoreMdc("taskId", previousMdcTaskId);
        }
    }

    private WorkflowRunResult runExecutionLoop(
            RunId runId,
            WorkflowDefinition workflow,
            TaskGraph taskGraph,
            Path workspaceRoot,
            Map<String, Object> runtimeVariables,
            List<ExecutionEventListener> listeners,
            List<InterventionListener> interventionListeners,
            List<TaskDefinition> orderedTasks,
            Map<TaskId, TaskStatus> statusByTask,
            ActiveRunControl control,
            Instant runStartedAt,
            boolean resumed
    ) {
        Instant now = clock.instant();
        ExecutionEventType startEventType = resumed ? ExecutionEventType.RUN_RESUMED : ExecutionEventType.RUN_STARTED;
        String startMessage = (resumed ? "Resumed workflow '" : "Workflow '")
                + workflow.workflowId() + "' with " + orderedTasks.size() + " task(s)";
        runRepository.updateStatus(runId, "RUNNING", Optional.empty(), now, Optional.empty());
        recordAudit(runId, Optional.empty(), startEventType.name(), startMessage, now);
        emit(listeners, ExecutionEvent.runEvent(startEventType, runId, startMessage, now));

        if (orderedTasks.isEmpty()) {
            Instant completedAt = clock.instant();
            runRepository.updateStatus(runId, "COMPLETED", Optional.empty(), completedAt, Optional.of(completedAt));
            recordAudit(runId, Optional.empty(), "RUN_COMPLETED",
                    "Workflow completed with zero eligible tasks", completedAt);
            emit(listeners, ExecutionEvent.runEvent(
                    ExecutionEventType.RUN_COMPLETED, runId, "Workflow completed (0 tasks)", completedAt));
            return buildResult(runId, "COMPLETED", List.of(), Optional.empty(), Optional.empty(),
                    runStartedAt, completedAt);
        }

        Set<TaskId> selectedTaskIds = statusByTask.keySet();
        Map<TaskId, Integer> indexByTaskId = indexTaskPositions(orderedTasks);
        Optional<Instant> runDeadline = workflow.timeoutPolicy().maxTotalRunSeconds()
                .map(seconds -> now.plusSeconds(seconds));

        Optional<TaskId> haltedTaskId = Optional.empty();
        Optional<String> failureReason = Optional.empty();
        String finalStatus = "COMPLETED";

        for (int index = 0; index < orderedTasks.size(); index++) {
            TaskDefinition task = orderedTasks.get(index);
            TaskStatus currentStatus = statusByTask.get(task.id());
            if (currentStatus == TaskStatus.COMPLETED || currentStatus == TaskStatus.SKIPPED) {
                continue;
            }
            if (currentStatus != TaskStatus.PENDING && currentStatus != TaskStatus.READY) {
                haltedTaskId = Optional.of(task.id());
                failureReason = Optional.of("Unexpected non-runnable task status at frontier: " + currentStatus);
                finalStatus = "FAILED";
                break;
            }

            if (control.stopRequested.get()) {
                transitionFrontierToStopped(runId, task.id(), currentStatus,
                        "Workflow stopped by operator before starting " + task.id().value(), listeners);
                statusByTask.put(task.id(), TaskStatus.STOPPED);
                haltedTaskId = Optional.of(task.id());
                failureReason = Optional.of("Workflow stopped by operator");
                finalStatus = "STOPPED";
                break;
            }

            if (control.pauseRequested.get()) {
                transitionFrontierToPaused(runId, task.id(), currentStatus,
                        "Workflow paused at safe step boundary before " + task.id().value(), listeners);
                statusByTask.put(task.id(), TaskStatus.PAUSED);
                haltedTaskId = Optional.of(task.id());
                failureReason = Optional.of("Workflow paused by operator");
                finalStatus = "PAUSED";
                break;
            }

            if (runDeadline.isPresent() && !clock.instant().isBefore(runDeadline.get())) {
                finalStatus = "FAILED";
                haltedTaskId = Optional.of(task.id());
                failureReason = Optional.of("Workflow exceeded max_total_run_seconds before starting " + task.id().value());
                break;
            }

            if (currentStatus == TaskStatus.PENDING) {
                TransitionContext transitionCtx = new TransitionContext(
                        workspaceRoot, runtimeVariables, statusByTask);
                TransitionDecision skipDecision = transitionEvaluator.evaluateSkipCondition(task, transitionCtx);
                if (skipDecision.action() == TransitionDecision.Action.SKIP_TASK) {
                    transitionTask(runId, task.id(), TaskStatus.PENDING, TaskStatus.SKIPPED,
                            skipDecision.reason(), listeners);
                    statusByTask.put(task.id(), TaskStatus.SKIPPED);
                    emit(listeners, ExecutionEvent.taskEvent(
                            ExecutionEventType.TASK_SKIPPED,
                            runId,
                            task.id(),
                            Optional.of(TaskStatus.PENDING),
                            Optional.of(TaskStatus.SKIPPED),
                            skipDecision.reason(),
                            clock.instant()));
                    continue;
                }
            }

            if (!dependenciesSatisfied(task, taskGraph, selectedTaskIds, statusByTask)) {
                finalStatus = "FAILED";
                haltedTaskId = Optional.of(task.id());
                failureReason = Optional.of("Upstream dependencies not satisfied for task " + task.id().value());
                break;
            }

            MDC.put("taskId", task.id().value());
            try {
                TaskExecutionResult stepResult = executeSingleTaskWithRetries(
                        runId, workflow, workspaceRoot, runtimeVariables, listeners, interventionListeners,
                        task, currentStatus, selectedTaskIds, statusByTask, control);
                statusByTask.put(task.id(), stepResult.finalStatus());

                if (stepResult.finalStatus() == TaskStatus.STOPPED) {
                    haltedTaskId = Optional.of(task.id());
                    failureReason = stepResult.failureReason();
                    finalStatus = "STOPPED";
                    break;
                }
                if (stepResult.finalStatus() == TaskStatus.PAUSED_FOR_INTERVENTION) {
                    haltedTaskId = Optional.of(task.id());
                    failureReason = stepResult.failureReason();
                    finalStatus = "PAUSED_FOR_INTERVENTION";
                    break;
                }
                TransitionDecision decision = stepResult.nextControlFlow();
                if (stepResult.finalStatus() != TaskStatus.COMPLETED
                        && stepResult.finalStatus() != TaskStatus.SKIPPED
                        && decision.action() != TransitionDecision.Action.PROCEED
                        && decision.action() != TransitionDecision.Action.JUMP_TO_TASK
                        && decision.action() != TransitionDecision.Action.SKIP_REMAINING) {
                    haltedTaskId = Optional.of(task.id());
                    failureReason = stepResult.failureReason();
                    finalStatus = "FAILED";
                    if (workflow.executionStrategy().stopOnFirstUnrecoveredFailure()
                            || decision.action() == TransitionDecision.Action.HALT_WORKFLOW) {
                        break;
                    }
                    continue;
                }

                if (decision.action() == TransitionDecision.Action.SKIP_REMAINING) {
                    skipRemainingPendingTasks(runId, orderedTasks, index + 1, statusByTask,
                            decision.reason(), listeners);
                    break;
                }
                if (decision.action() == TransitionDecision.Action.HALT_WORKFLOW) {
                    haltedTaskId = Optional.of(task.id());
                    failureReason = Optional.of(decision.reason());
                    finalStatus = "FAILED";
                    break;
                }
                if (decision.action() == TransitionDecision.Action.JUMP_TO_TASK) {
                    TaskId targetId = decision.targetTaskId().orElseThrow();
                    Integer targetIndex = indexByTaskId.get(targetId);
                    if (targetIndex == null || targetIndex <= index) {
                        throw new ConfigurationException(
                                "Invalid backward or unknown jump target from "
                                        + task.id().value() + " to " + targetId.value());
                    }
                    skipRangePendingTasks(runId, orderedTasks, index + 1, targetIndex, statusByTask,
                            decision.reason(), listeners);
                    index = targetIndex - 1;
                }
            } finally {
                MDC.remove("taskId");
            }
        }

        Instant finishedAt = clock.instant();
        List<TaskExecutionRepository.TaskRecord> finalRecords = taskExecutionRepository.findTaskExecutionsByRun(runId);
        if ("COMPLETED".equals(finalStatus)
                && workflow.completionConditions().requireAllTasksCompletedOrSkipped()) {
            boolean allTerminalSuccess = finalRecords.stream()
                    .allMatch(r -> r.status() == TaskStatus.COMPLETED || r.status() == TaskStatus.SKIPPED);
            if (!allTerminalSuccess) {
                finalStatus = "FAILED";
                if (failureReason.isEmpty()) {
                    failureReason = Optional.of("One or more tasks did not reach COMPLETED or SKIPPED");
                }
            }
        }

        Optional<Instant> completedTimestamp = ("COMPLETED".equals(finalStatus)
                || "FAILED".equals(finalStatus)
                || "STOPPED".equals(finalStatus))
                ? Optional.of(finishedAt)
                : Optional.empty();
        runRepository.updateStatus(runId, finalStatus, haltedTaskId, finishedAt, completedTimestamp);
        ExecutionEventType endEvent = switch (finalStatus) {
            case "COMPLETED" -> ExecutionEventType.RUN_COMPLETED;
            case "PAUSED", "PAUSED_FOR_INTERVENTION" -> ExecutionEventType.RUN_PAUSED;
            case "STOPPED" -> ExecutionEventType.RUN_STOPPED;
            default -> ExecutionEventType.RUN_FAILED;
        };
        recordAudit(runId, haltedTaskId, endEvent.name(),
                failureReason.orElse("Workflow finished with status " + finalStatus), finishedAt);
        emit(listeners, ExecutionEvent.runEvent(
                endEvent, runId,
                failureReason.orElse("Workflow finished with status " + finalStatus), finishedAt));

        return buildResult(runId, finalStatus, finalRecords, haltedTaskId, failureReason, runStartedAt, finishedAt);
    }

    private TaskExecutionResult executeSingleTaskWithRetries(
            RunId runId,
            WorkflowDefinition workflow,
            Path workspaceRoot,
            Map<String, Object> runtimeVariables,
            List<ExecutionEventListener> listeners,
            List<InterventionListener> interventionListeners,
            TaskDefinition task,
            TaskStatus initialTaskStatus,
            Set<TaskId> selectedTaskIds,
            Map<TaskId, TaskStatus> statusByTask,
            ActiveRunControl control
    ) {
        runRepository.updateStatus(runId, "RUNNING", Optional.of(task.id()), clock.instant(), Optional.empty());

        if (initialTaskStatus == TaskStatus.PENDING) {
            transitionTask(runId, task.id(), TaskStatus.PENDING, TaskStatus.READY,
                    "Upstream dependencies satisfied", listeners);
        }

        Optional<TaskExecutionRepository.TaskRecord> persistedTask =
                taskExecutionRepository.findTaskExecution(runId, task.id());
        int baseAttemptCount = persistedTask
                .map(TaskExecutionRepository.TaskRecord::attemptCount)
                .orElse(0);
        int effectiveMaxRetries = persistedTask
                .map(TaskExecutionRepository.TaskRecord::maxRetries)
                .orElse(Math.min(task.maxRetries(), workflow.retryPolicy().maxRetries()));
        int attemptNumber = baseAttemptCount + 1;

        RenderedPrompt approvedInitialPrompt;
        try {
            RenderedPrompt candidatePrompt = promptAssembler.assemble(
                    task,
                    new PromptAssemblyContext(runId, attemptNumber, Optional.empty(), Optional.empty()));
            ApprovalManager.ApprovalOutcome approvalOutcome = approvalManager.resolveApproval(
                    runId,
                    workflow,
                    task,
                    candidatePrompt,
                    () -> {
                        transitionTask(runId, task.id(), TaskStatus.READY, TaskStatus.WAITING_FOR_APPROVAL,
                                "Waiting for operator approval", listeners);
                        emit(listeners, ExecutionEvent.taskEvent(
                                ExecutionEventType.APPROVAL_REQUESTED,
                                runId,
                                task.id(),
                                Optional.of(TaskStatus.READY),
                                Optional.of(TaskStatus.WAITING_FOR_APPROVAL),
                                "Operator approval requested for " + task.id().value(),
                                clock.instant()));
                    });
            TaskStatus preDecisionStatus = approvalOutcome.requiredHumanApproval()
                    ? TaskStatus.WAITING_FOR_APPROVAL
                    : TaskStatus.READY;
            emit(listeners, ExecutionEvent.taskEvent(
                    ExecutionEventType.APPROVAL_DECIDED,
                    runId,
                    task.id(),
                    Optional.of(preDecisionStatus),
                    Optional.of(approvalOutcome.approved()
                            ? TaskStatus.SUBMITTED
                            : TaskStatus.PAUSED_FOR_INTERVENTION),
                    approvalOutcome.decisionTag() + ": " + approvalOutcome.reason(),
                    clock.instant()));

            if (control.stopRequested.get()) {
                transitionFrontierToStopped(runId, task.id(), preDecisionStatus,
                        "Workflow stopped by operator before dispatching " + task.id().value(), listeners);
                return new TaskExecutionResult(
                        TaskStatus.STOPPED,
                        Optional.of("Workflow stopped by operator"),
                        TransitionDecision.haltWorkflow("Workflow stopped by operator"));
            }

            if (!approvalOutcome.approved()) {
                persistAttemptProgress(runId, task, TaskStatus.WAITING_FOR_APPROVAL, baseAttemptCount,
                        Optional.of(approvalOutcome.reason()));
                transitionTask(runId, task.id(), TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.PAUSED_FOR_INTERVENTION,
                        approvalOutcome.reason(), listeners);
                interventionCoordinator.escalateToIntervention(
                        runId, task.id(), FailureCategory.NON_RETRYABLE_POLICY_MATCH,
                        approvalOutcome.reason(), Optional.empty(), interventionListeners);
                return new TaskExecutionResult(
                        TaskStatus.PAUSED_FOR_INTERVENTION,
                        Optional.of(approvalOutcome.reason()),
                        TransitionDecision.pauseForIntervention(approvalOutcome.reason()));
            }

            transitionTask(runId, task.id(), preDecisionStatus, TaskStatus.SUBMITTED,
                    "Dispatching task attempt (" + approvalOutcome.decisionTag() + ")",
                    listeners);
            approvedInitialPrompt = approvalOutcome.effectivePrompt();
        } catch (RuntimeException ex) {
            TaskStatus currentStatus = taskExecutionRepository.findTaskExecution(runId, task.id())
                    .map(TaskExecutionRepository.TaskRecord::status)
                    .orElse(TaskStatus.READY);
            String reason = ex.getMessage() != null && !ex.getMessage().isBlank()
                    ? ex.getMessage()
                    : ex.getClass().getSimpleName();
            if (currentStatus == TaskStatus.WAITING_FOR_APPROVAL) {
                transitionTask(runId, task.id(), TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.PAUSED_FOR_INTERVENTION,
                        reason, listeners);
                interventionCoordinator.escalateToIntervention(
                        runId, task.id(), FailureCategory.NON_RETRYABLE_POLICY_MATCH,
                        reason, Optional.empty(), interventionListeners);
                return new TaskExecutionResult(
                        TaskStatus.PAUSED_FOR_INTERVENTION,
                        Optional.of(reason),
                        TransitionDecision.pauseForIntervention(reason));
            }
            if (currentStatus == TaskStatus.READY) {
                transitionTask(runId, task.id(), TaskStatus.READY, TaskStatus.SUBMITTED,
                        "Preparation failed before execution", listeners);
                currentStatus = TaskStatus.SUBMITTED;
            }
            persistAttemptProgress(runId, task, currentStatus, baseAttemptCount, Optional.of(reason));
            transitionTask(runId, task.id(), currentStatus, TaskStatus.FAILED, reason, listeners);
            return new TaskExecutionResult(
                    TaskStatus.FAILED, Optional.of(reason), TransitionDecision.haltWorkflow(reason));
        }

        Optional<String> previousFailureReason = Optional.empty();
        Optional<VerificationReport> previousReport = Optional.empty();
        boolean isRetryAttempt = false;

        while (true) {
            if (control.stopRequested.get()) {
                TaskStatus statusBeforeStop = taskExecutionRepository.findTaskExecution(runId, task.id())
                        .map(TaskExecutionRepository.TaskRecord::status)
                        .orElse(TaskStatus.SUBMITTED);
                transitionFrontierToStopped(runId, task.id(), statusBeforeStop,
                        "Workflow stopped by operator before retry attempt", listeners);
                return new TaskExecutionResult(
                        TaskStatus.STOPPED,
                        Optional.of("Workflow stopped by operator"),
                        TransitionDecision.haltWorkflow("Workflow stopped by operator"));
            }

            if (isRetryAttempt) {
                Duration delay = retryAndRecoveryEngine.computeCappedDelay(
                        workflow.retryPolicy(), attemptNumber - 1);
                try {
                    retryDelayStrategy.await(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    transitionTask(runId, task.id(), TaskStatus.RETRYING, TaskStatus.RUNNING,
                            "Retry sleep interrupted", listeners);
                    return failAndEvaluate(runId, workflow, listeners, interventionListeners, task,
                            attemptNumber, effectiveMaxRetries, false, "INTERRUPTED",
                            "Retry backoff sleep interrupted", selectedTaskIds, false);
                }
            }

            TaskExecutionRepository.AttemptRecord attempt = null;
            try {
                RenderedPrompt prompt;
                if (!isRetryAttempt) {
                    prompt = approvedInitialPrompt;
                } else {
                    Optional<String> promptFailureCtx = workflow.retryPolicy().injectVerificationErrors()
                            ? previousFailureReason
                            : Optional.empty();
                    Optional<VerificationReport> promptReportCtx = workflow.retryPolicy().injectVerificationErrors()
                            ? previousReport
                            : Optional.empty();
                    prompt = promptAssembler.assemble(
                            task,
                            new PromptAssemblyContext(runId, attemptNumber, promptFailureCtx, promptReportCtx));
                }
                String adapterId = agentDispatcher.adapterIdFor(task);
                attempt = leaseService.registerAttemptIdempotently(
                        runId, task.id(), attemptNumber, adapterId, prompt.sha256Hash());

                TaskStatus preRunningStatus = isRetryAttempt ? TaskStatus.RETRYING : TaskStatus.SUBMITTED;
                persistAttemptProgress(runId, task, preRunningStatus, attemptNumber, previousFailureReason);

                Duration timeout = resolveEffectiveTimeout(task, workflow);
                ExecutionRequest executionRequest = new ExecutionRequest(
                        runId.value(),
                        task.id(),
                        attempt.idempotencyKey(),
                        prompt,
                        workspaceRoot,
                        timeout,
                        true,
                        null,
                        null
                );

                AgentDispatchResult dispatchResult = agentDispatcher.submit(executionRequest);
                ExecutionHandle handle = dispatchResult.handle();
                control.activeHandle.set(handle);
                transitionTask(runId, task.id(), preRunningStatus, TaskStatus.RUNNING,
                        "Agent execution started via " + dispatchResult.adapterId(), listeners);
                emit(listeners, ExecutionEvent.taskEvent(
                        ExecutionEventType.ATTEMPT_STARTED,
                        runId,
                        task.id(),
                        Optional.of(preRunningStatus),
                        Optional.of(TaskStatus.RUNNING),
                        "Attempt " + attemptNumber + " started",
                        clock.instant()));

                if (control.stopRequested.get()) {
                    try {
                        agentDispatcher.cancel(handle);
                    } catch (RuntimeException cancelErr) {
                        log.warn("Error cancelling handle {}: {}", handle.handleId(), cancelErr.getMessage());
                    }
                }

                Duration gracefulCancel = Duration.ofSeconds(workflow.timeoutPolicy().gracefulCancelSeconds());
                TaskTimeoutExecutor.AwaitResult awaitResult;
                try {
                    awaitResult = TaskTimeoutExecutor.awaitWithTimeout(
                            handle, timeout, gracefulCancel, agentDispatcher);
                } finally {
                    control.activeHandle.compareAndSet(handle, null);
                }

                if (control.stopRequested.get()) {
                    String stopMsg = "Workflow stopped by operator";
                    taskExecutionRepository.completeAttempt(
                            attempt.attemptId(), new AgentOutcome.Cancelled(stopMsg), clock.instant());
                    persistAttemptProgress(runId, task, TaskStatus.RUNNING, attemptNumber, Optional.of(stopMsg));
                    transitionTask(runId, task.id(), TaskStatus.RUNNING, TaskStatus.STOPPED, stopMsg, listeners);
                    return new TaskExecutionResult(
                            TaskStatus.STOPPED, Optional.of(stopMsg), TransitionDecision.haltWorkflow(stopMsg));
                }

                if (awaitResult.timedOut()) {
                    String timeoutMsg = "Task " + task.id().value()
                            + " timed out after " + timeout.toMillis() + " ms";
                    if (awaitResult.cancelError().isPresent()) {
                        timeoutMsg += " (cancel error: " + awaitResult.cancelError().get() + ")";
                    }
                    AgentOutcome recordedOutcome = awaitResult.outcome().orElse(
                            new AgentOutcome.Cancelled(timeoutMsg));
                    taskExecutionRepository.completeAttempt(attempt.attemptId(), recordedOutcome, clock.instant());
                    emit(listeners, ExecutionEvent.taskEvent(
                            ExecutionEventType.TASK_TIMED_OUT,
                            runId,
                            task.id(),
                            Optional.of(TaskStatus.RUNNING),
                            Optional.of(TaskStatus.FAILED),
                            timeoutMsg,
                            clock.instant()));

                    persistAttemptProgress(runId, task, TaskStatus.RUNNING, attemptNumber, Optional.of(timeoutMsg));
                    transitionTask(runId, task.id(), TaskStatus.RUNNING, TaskStatus.FAILED,
                            timeoutMsg, listeners);

                    TransitionDecision timeoutDecision = transitionEvaluator.evaluateOnTimeout(
                            task, workflow, attemptNumber, effectiveMaxRetries, selectedTaskIds);
                    if (timeoutDecision.action() == TransitionDecision.Action.RETRY_TASK) {
                        scheduleRetry(runId, task, timeoutDecision.reason(), listeners);
                        previousFailureReason = Optional.of(timeoutMsg);
                        attemptNumber++;
                        isRetryAttempt = true;
                        continue;
                    }
                    if (timeoutDecision.action() == TransitionDecision.Action.PAUSE_FOR_INTERVENTION) {
                        transitionTask(runId, task.id(), TaskStatus.FAILED, TaskStatus.PAUSED_FOR_INTERVENTION,
                                timeoutDecision.reason(), listeners);
                        interventionCoordinator.escalateToIntervention(
                                runId, task.id(), FailureCategory.TIMEOUT,
                                timeoutMsg, Optional.empty(), interventionListeners);
                        return new TaskExecutionResult(
                                TaskStatus.PAUSED_FOR_INTERVENTION,
                                Optional.of(timeoutMsg),
                                timeoutDecision);
                    }
                    return new TaskExecutionResult(TaskStatus.FAILED, Optional.of(timeoutMsg), timeoutDecision);
                }

                AgentOutcome outcome = awaitResult.outcome().orElseThrow();
                Instant attemptFinishedAt = clock.instant();
                taskExecutionRepository.completeAttempt(attempt.attemptId(), outcome, attemptFinishedAt);
                emit(listeners, ExecutionEvent.taskEvent(
                        ExecutionEventType.ATTEMPT_FINISHED,
                        runId,
                        task.id(),
                        Optional.of(TaskStatus.RUNNING),
                        Optional.of(TaskStatus.RUNNING),
                        "Attempt " + attemptNumber + " finished: " + outcome.getClass().getSimpleName(),
                        attemptFinishedAt));

                if (outcome instanceof AgentOutcome.Success) {
                    // Strict DOC-302 guard: never transition RUNNING -> COMPLETED directly; always pass through VERIFYING.
                    transitionTask(runId, task.id(), TaskStatus.RUNNING, TaskStatus.VERIFYING,
                            "Running independent verification", listeners);

                    VerificationReport report = runVerifiers(task, attemptNumber, workflow, workspaceRoot);
                    taskExecutionRepository.saveVerificationReport(
                            UUID.randomUUID().toString(), attempt.attemptId(), report);

                    emit(listeners, ExecutionEvent.taskEvent(
                            ExecutionEventType.VERIFICATION_COMPLETED,
                            runId,
                            task.id(),
                            Optional.of(TaskStatus.VERIFYING),
                            Optional.of(report.passed() ? TaskStatus.COMPLETED : TaskStatus.FAILED),
                            "Verification " + (report.passed() ? "PASSED" : "FAILED"),
                            report.verifiedAt()));

                    if (report.passed()) {
                        transitionTask(runId, task.id(), TaskStatus.VERIFYING, TaskStatus.COMPLETED,
                                "Independent verification passed", listeners);
                        TransitionContext postCtx = new TransitionContext(
                                workspaceRoot, runtimeVariables, statusByTask);
                        TransitionDecision successDecision = transitionEvaluator.evaluateOnSuccess(
                                task, selectedTaskIds, postCtx);
                        return new TaskExecutionResult(TaskStatus.COMPLETED, Optional.empty(), successDecision);
                    }

                    String verifyFailMsg = buildVerificationFailureMessage(report);
                    persistAttemptProgress(
                            runId, task, TaskStatus.VERIFYING, attemptNumber, Optional.of(verifyFailMsg));
                    transitionTask(runId, task.id(), TaskStatus.VERIFYING, TaskStatus.FAILED,
                            verifyFailMsg, listeners);

                    FailureCategory verificationCategory = retryAndRecoveryEngine.classify(
                            RetryAndRecoveryEngine.FailureSignal.fromVerificationFailure(report),
                            workflow.retryPolicy());
                    boolean retryAllowed = verificationCategory.isRetryableByDefault();
                    TransitionDecision decision = transitionEvaluator.evaluateOnFailure(
                            task, workflow, attemptNumber, effectiveMaxRetries,
                            retryAllowed, "VERIFICATION_FAILED", verifyFailMsg, selectedTaskIds);
                    if (decision.action() == TransitionDecision.Action.RETRY_TASK) {
                        scheduleRetry(runId, task, decision.reason(), listeners);
                        previousFailureReason = Optional.of(verifyFailMsg);
                        previousReport = Optional.of(report);
                        attemptNumber++;
                        isRetryAttempt = true;
                        continue;
                    }
                    if (decision.action() == TransitionDecision.Action.PAUSE_FOR_INTERVENTION) {
                        transitionTask(runId, task.id(), TaskStatus.FAILED, TaskStatus.PAUSED_FOR_INTERVENTION,
                                decision.reason(), listeners);
                        interventionCoordinator.escalateToIntervention(
                                runId, task.id(), verificationCategory, verifyFailMsg,
                                Optional.of(report), interventionListeners);
                        return new TaskExecutionResult(
                                TaskStatus.PAUSED_FOR_INTERVENTION, Optional.of(verifyFailMsg), decision);
                    }
                    return new TaskExecutionResult(TaskStatus.FAILED, Optional.of(verifyFailMsg), decision);
                }

                if (outcome instanceof AgentOutcome.Failure failure) {
                    String failMsg = "Agent failed [" + failure.errorCode() + "]: " + failure.message();
                    TaskExecutionResult result = failAndEvaluate(
                            runId, workflow, listeners, interventionListeners, task,
                            attemptNumber, effectiveMaxRetries,
                            failure.retryable(), failure.errorCode(), failMsg, selectedTaskIds, true);
                    if (result.nextControlFlow().action() == TransitionDecision.Action.RETRY_TASK) {
                        scheduleRetry(runId, task, result.nextControlFlow().reason(), listeners);
                        previousFailureReason = Optional.of(failMsg);
                        attemptNumber++;
                        isRetryAttempt = true;
                        continue;
                    }
                    return result;
                }

                AgentOutcome.Cancelled cancelled = (AgentOutcome.Cancelled) outcome;
                String cancelMsg = "Agent execution cancelled: " + cancelled.reason();
                return failAndEvaluate(
                        runId, workflow, listeners, interventionListeners, task,
                        attemptNumber, effectiveMaxRetries,
                        false, "CANCELLED", cancelMsg, selectedTaskIds, true);

            } catch (DuplicateSubmissionException dupEx) {
                throw dupEx;
            } catch (RuntimeException ex) {
                return handleExceptionDuringAttempt(
                        runId, task, attempt, attemptNumber, ex, listeners);
            }
        }
    }

    private boolean pauseOfflineRun(RunId runId) {
        Optional<RunRepository.RunRecord> runOpt = runRepository.findById(runId);
        if (runOpt.isEmpty()) {
            return false;
        }
        RunRepository.RunRecord run = runOpt.get();
        if ("COMPLETED".equals(run.status())
                || "STOPPED".equals(run.status())
                || "FAILED".equals(run.status())
                || "PAUSED".equals(run.status())) {
            return false;
        }

        Instant now = clock.instant();
        List<TaskExecutionRepository.TaskRecord> checkpointStates = stateManager.loadLatestCheckpoint(runId)
                .map(ExecutionStateManager.WorkflowCheckpoint::taskStates)
                .orElse(List.of());
        for (TaskExecutionRepository.TaskRecord rec : checkpointStates) {
            if (rec.status() == TaskStatus.PENDING || rec.status() == TaskStatus.READY) {
                transitionFrontierToPaused(runId, rec.taskId(), rec.status(),
                        "Workflow paused offline by operator", List.of());
                break;
            }
        }
        runRepository.updateStatus(runId, "PAUSED", run.currentTaskId(), now, Optional.empty());
        recordAudit(runId, run.currentTaskId(), "RUN_PAUSED", "Offline workflow run paused by operator", now);
        run.leaseOwner().ifPresent(owner -> releaseLeaseSafely(runId, owner));
        return true;
    }

    private boolean stopOfflineRun(RunId runId) {
        Optional<RunRepository.RunRecord> runOpt = runRepository.findById(runId);
        if (runOpt.isEmpty()) {
            return false;
        }
        RunRepository.RunRecord run = runOpt.get();
        if ("COMPLETED".equals(run.status()) || "STOPPED".equals(run.status())) {
            return false;
        }

        Instant now = clock.instant();
        List<TaskExecutionRepository.TaskRecord> checkpointStates = stateManager.loadLatestCheckpoint(runId)
                .map(ExecutionStateManager.WorkflowCheckpoint::taskStates)
                .orElse(List.of());

        for (TaskExecutionRepository.TaskRecord rec : checkpointStates) {
            if (!rec.status().isTerminal() && rec.status() != TaskStatus.PENDING) {
                transitionFrontierToStopped(runId, rec.taskId(), rec.status(),
                        "Workflow stopped by operator", List.of());
            }
        }

        runRepository.updateStatus(runId, "STOPPED", run.currentTaskId(), now, Optional.of(now));
        recordAudit(runId, run.currentTaskId(), "RUN_STOPPED", "Offline workflow run stopped by operator", now);
        run.leaseOwner().ifPresent(owner -> releaseLeaseSafely(runId, owner));
        return true;
    }

    private void transitionFrontierToPaused(
            RunId runId,
            TaskId taskId,
            TaskStatus currentStatus,
            String reason,
            List<ExecutionEventListener> listeners
    ) {
        if (currentStatus == TaskStatus.PENDING) {
            transitionTask(runId, taskId, TaskStatus.PENDING, TaskStatus.READY, reason, listeners);
            transitionTask(runId, taskId, TaskStatus.READY, TaskStatus.PAUSED, reason, listeners);
        } else if (currentStatus == TaskStatus.READY) {
            transitionTask(runId, taskId, TaskStatus.READY, TaskStatus.PAUSED, reason, listeners);
        }
    }

    private void transitionFrontierToStopped(
            RunId runId,
            TaskId taskId,
            TaskStatus currentStatus,
            String reason,
            List<ExecutionEventListener> listeners
    ) {
        switch (currentStatus) {
            case PENDING -> {
                transitionTask(runId, taskId, TaskStatus.PENDING, TaskStatus.READY, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.READY, TaskStatus.PAUSED, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.PAUSED, TaskStatus.STOPPED, reason, listeners);
            }
            case READY -> {
                transitionTask(runId, taskId, TaskStatus.READY, TaskStatus.PAUSED, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.PAUSED, TaskStatus.STOPPED, reason, listeners);
            }
            case WAITING_FOR_APPROVAL -> transitionTask(
                    runId, taskId, TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.STOPPED, reason, listeners);
            case PAUSED -> transitionTask(
                    runId, taskId, TaskStatus.PAUSED, TaskStatus.STOPPED, reason, listeners);
            case PAUSED_FOR_INTERVENTION -> transitionTask(
                    runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION, TaskStatus.STOPPED, reason, listeners);
            case RUNNING -> transitionTask(
                    runId, taskId, TaskStatus.RUNNING, TaskStatus.STOPPED, reason, listeners);
            case SUBMITTED -> {
                transitionTask(runId, taskId, TaskStatus.SUBMITTED, TaskStatus.RUNNING, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.RUNNING, TaskStatus.STOPPED, reason, listeners);
            }
            case RETRYING -> {
                transitionTask(runId, taskId, TaskStatus.RETRYING, TaskStatus.RUNNING, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.RUNNING, TaskStatus.STOPPED, reason, listeners);
            }
            case VERIFYING -> {
                transitionTask(runId, taskId, TaskStatus.VERIFYING, TaskStatus.FAILED, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.FAILED, TaskStatus.PAUSED_FOR_INTERVENTION, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION, TaskStatus.STOPPED, reason, listeners);
            }
            case FAILED -> {
                transitionTask(runId, taskId, TaskStatus.FAILED, TaskStatus.PAUSED_FOR_INTERVENTION, reason, listeners);
                transitionTask(runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION, TaskStatus.STOPPED, reason, listeners);
            }
            case COMPLETED, STOPPED, SKIPPED -> {
                // Already terminal
            }
        }
    }

    private TaskExecutionResult failAndEvaluate(
            RunId runId,
            WorkflowDefinition workflow,
            List<ExecutionEventListener> listeners,
            List<InterventionListener> interventionListeners,
            TaskDefinition task,
            int attemptNumber,
            int effectiveMaxRetries,
            boolean errorRetryable,
            String errorCode,
            String failMsg,
            Set<TaskId> selectedTaskIds,
            boolean transitionFromRunning
    ) {
        if (transitionFromRunning) {
            persistAttemptProgress(runId, task, TaskStatus.RUNNING, attemptNumber, Optional.of(failMsg));
            transitionTask(runId, task.id(), TaskStatus.RUNNING, TaskStatus.FAILED, failMsg, listeners);
        } else {
            transitionTask(runId, task.id(), TaskStatus.RUNNING, TaskStatus.FAILED, failMsg, listeners);
        }
        FailureCategory category = retryAndRecoveryEngine.classify(
                RetryAndRecoveryEngine.FailureSignal.fromExecutionError(
                        errorCode, failMsg, errorRetryable, Optional.empty()),
                workflow.retryPolicy());
        boolean retryAllowed = errorRetryable && category.isRetryableByDefault();
        TransitionDecision decision = transitionEvaluator.evaluateOnFailure(
                task, workflow, attemptNumber, effectiveMaxRetries,
                retryAllowed, errorCode, failMsg, selectedTaskIds);
        if (decision.action() == TransitionDecision.Action.RETRY_TASK) {
            return new TaskExecutionResult(TaskStatus.FAILED, Optional.of(failMsg), decision);
        }
        if (decision.action() == TransitionDecision.Action.PAUSE_FOR_INTERVENTION) {
            transitionTask(runId, task.id(), TaskStatus.FAILED, TaskStatus.PAUSED_FOR_INTERVENTION,
                    decision.reason(), listeners);
            interventionCoordinator.escalateToIntervention(
                    runId, task.id(), category, failMsg, Optional.empty(), interventionListeners);
            return new TaskExecutionResult(TaskStatus.PAUSED_FOR_INTERVENTION, Optional.of(failMsg), decision);
        }
        return new TaskExecutionResult(TaskStatus.FAILED, Optional.of(failMsg), decision);
    }

    private void scheduleRetry(
            RunId runId, TaskDefinition task, String reason, List<ExecutionEventListener> listeners) {
        transitionTask(runId, task.id(), TaskStatus.FAILED, TaskStatus.RETRYING, reason, listeners);
        emit(listeners, ExecutionEvent.taskEvent(
                ExecutionEventType.RETRY_SCHEDULED,
                runId,
                task.id(),
                Optional.of(TaskStatus.FAILED),
                Optional.of(TaskStatus.RETRYING),
                reason,
                clock.instant()));
    }

    private void skipRemainingPendingTasks(
            RunId runId,
            List<TaskDefinition> orderedTasks,
            int startIndex,
            Map<TaskId, TaskStatus> statusByTask,
            String reason,
            List<ExecutionEventListener> listeners
    ) {
        skipRangePendingTasks(runId, orderedTasks, startIndex, orderedTasks.size(), statusByTask, reason, listeners);
    }

    private void skipRangePendingTasks(
            RunId runId,
            List<TaskDefinition> orderedTasks,
            int startInclusive,
            int endExclusive,
            Map<TaskId, TaskStatus> statusByTask,
            String reason,
            List<ExecutionEventListener> listeners
    ) {
        for (int i = startInclusive; i < endExclusive; i++) {
            TaskDefinition candidate = orderedTasks.get(i);
            if (statusByTask.get(candidate.id()) == TaskStatus.PENDING) {
                transitionTask(runId, candidate.id(), TaskStatus.PENDING, TaskStatus.SKIPPED, reason, listeners);
                statusByTask.put(candidate.id(), TaskStatus.SKIPPED);
                emit(listeners, ExecutionEvent.taskEvent(
                        ExecutionEventType.TASK_SKIPPED,
                        runId,
                        candidate.id(),
                        Optional.of(TaskStatus.PENDING),
                        Optional.of(TaskStatus.SKIPPED),
                        reason,
                        clock.instant()));
            }
        }
    }

    private VerificationReport runVerifiers(
            TaskDefinition task, int attemptNumber, WorkflowDefinition workflow, Path workspaceRoot) {
        return verificationEngine.verify(task, attemptNumber, workspaceRoot);
    }

    private TaskExecutionResult handleExceptionDuringAttempt(
            RunId runId,
            TaskDefinition task,
            TaskExecutionRepository.AttemptRecord attempt,
            int attemptNumber,
            RuntimeException ex,
            List<ExecutionEventListener> listeners
    ) {
        String reason = ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : ex.getClass().getSimpleName();
        TaskStatus currentStatus = taskExecutionRepository.findTaskExecution(runId, task.id())
                .map(TaskExecutionRepository.TaskRecord::status)
                .orElse(TaskStatus.SUBMITTED);

        if (currentStatus == TaskStatus.RETRYING) {
            transitionTask(runId, task.id(), TaskStatus.RETRYING, TaskStatus.RUNNING,
                    "Attempt failed before execution started: " + reason, listeners);
            currentStatus = TaskStatus.RUNNING;
        }

        if (attempt != null && currentStatus == TaskStatus.RUNNING) {
            try {
                taskExecutionRepository.completeAttempt(
                        attempt.attemptId(),
                        new AgentOutcome.Failure("ENGINE_EXCEPTION", reason, false),
                        clock.instant());
            } catch (RuntimeException completionFailure) {
                log.warn("Failed to record failed attempt completion for {}", attempt.attemptId(), completionFailure);
            }
        }

        if (currentStatus == TaskStatus.SUBMITTED || currentStatus == TaskStatus.RUNNING || currentStatus == TaskStatus.VERIFYING) {
            persistAttemptProgress(
                    runId,
                    task,
                    currentStatus,
                    attempt != null ? attemptNumber : Math.max(0, attemptNumber - 1),
                    Optional.of(reason));
            transitionTask(runId, task.id(), currentStatus, TaskStatus.FAILED, reason, listeners);
        }
        return new TaskExecutionResult(
                TaskStatus.FAILED, Optional.of(reason), TransitionDecision.haltWorkflow(reason));
    }

    private Map<TaskId, TaskStatus> initializePendingTasks(
            RunId runId, WorkflowDefinition workflow, List<TaskDefinition> orderedTasks, Instant now) {
        Map<TaskId, TaskStatus> statusMap = new LinkedHashMap<>(orderedTasks.size() * 2);
        for (TaskDefinition task : orderedTasks) {
            int effectiveMaxRetries = Math.min(task.maxRetries(), workflow.retryPolicy().maxRetries());
            TaskExecutionRepository.TaskRecord record = new TaskExecutionRepository.TaskRecord(
                    runId,
                    task.id(),
                    task.phase(),
                    TaskStatus.PENDING,
                    0,
                    effectiveMaxRetries,
                    Optional.empty(),
                    now
            );
            taskExecutionRepository.saveTaskExecution(record);
            statusMap.put(task.id(), TaskStatus.PENDING);
        }
        return statusMap;
    }

    private static Map<TaskId, Integer> indexTaskPositions(List<TaskDefinition> orderedTasks) {
        Map<TaskId, Integer> indices = new LinkedHashMap<>(orderedTasks.size() * 2);
        for (int i = 0; i < orderedTasks.size(); i++) {
            indices.put(orderedTasks.get(i).id(), i);
        }
        return indices;
    }

    private void persistAttemptProgress(
            RunId runId, TaskDefinition task, TaskStatus currentStatus, int attemptCount, Optional<String> lastError) {
        Optional<TaskExecutionRepository.TaskRecord> existing = taskExecutionRepository.findTaskExecution(runId, task.id());
        int maxRetries = existing.map(TaskExecutionRepository.TaskRecord::maxRetries).orElse(task.maxRetries());
        taskExecutionRepository.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId,
                task.id(),
                task.phase(),
                currentStatus,
                attemptCount,
                maxRetries,
                lastError,
                clock.instant()
        ));
    }

    private void transitionTask(
            RunId runId,
            TaskId taskId,
            TaskStatus fromStatus,
            TaskStatus toStatus,
            String reason,
            List<ExecutionEventListener> listeners
    ) {
        stateManager.transitionTask(runId, taskId, toStatus, reason, clock.instant());
        emit(listeners, ExecutionEvent.taskEvent(
                ExecutionEventType.TASK_TRANSITIONED,
                runId,
                taskId,
                Optional.of(fromStatus),
                Optional.of(toStatus),
                reason,
                clock.instant()));
    }

    private static boolean dependenciesSatisfied(
            TaskDefinition task,
            TaskGraph taskGraph,
            Set<TaskId> selectedTaskIds,
            Map<TaskId, TaskStatus> statusByTask
    ) {
        for (TaskId dep : taskGraph.dependenciesOf(task.id())) {
            if (!selectedTaskIds.contains(dep)) {
                continue;
            }
            TaskStatus depStatus = statusByTask.get(dep);
            if (depStatus != TaskStatus.COMPLETED && depStatus != TaskStatus.SKIPPED) {
                return false;
            }
        }
        return true;
    }

    private void ensureRunRecordExists(RunId runId, WorkflowRunRequest request, Instant now) {
        if (runRepository.findById(runId).isPresent()) {
            return;
        }
        ExecutionMode mode = resolveRunExecutionMode(request.workflow());
        runRepository.save(new RunRepository.RunRecord(
                runId,
                request.projectId(),
                request.workflow().workflowId(),
                mode,
                "PENDING",
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                now,
                now,
                Optional.empty()
        ));
    }

    private static ExecutionMode resolveRunExecutionMode(WorkflowDefinition workflow) {
        if (workflow.executionStrategy().overrideTaskExecutionMode()
                && workflow.executionStrategy().forcedMode().isPresent()) {
            return workflow.executionStrategy().forcedMode().get();
        }
        return switch (workflow.approvalPolicy().mode()) {
            case MANUAL -> ExecutionMode.MANUAL;
            case AUTOMATIC -> ExecutionMode.AUTOMATIC;
            case HYBRID, RESPECT_TASK_EXECUTION_MODE -> workflow.approvalPolicy()
                    .defaultIfUnspecified()
                    .orElse(ExecutionMode.HYBRID);
        };
    }

    private Duration resolveEffectiveTimeout(TaskDefinition task, WorkflowDefinition workflow) {
        Duration resolved = timeoutResolver.apply(task, workflow);
        if (resolved == null || resolved.isZero() || resolved.isNegative()) {
            return Duration.ofSeconds(workflow.timeoutPolicy().defaultTaskTimeoutSeconds());
        }
        return resolved;
    }

    private static Duration defaultTimeoutFor(TaskDefinition task, WorkflowDefinition workflow) {
        int seconds = task.timeoutSeconds() > 0
                ? task.timeoutSeconds()
                : workflow.timeoutPolicy().defaultTaskTimeoutSeconds();
        return Duration.ofSeconds(seconds);
    }

    private static ApprovalChannel defaultUnsupportedApprovalChannel() {
        return req -> {
            throw new ConfigurationException(
                    "Interactive ApprovalChannel is required when approval is triggered for task "
                            + req.task().id().value());
        };
    }

    private static String buildVerificationFailureMessage(VerificationReport report) {
        List<String> failedChecks = report.checks().stream()
                .filter(c -> !c.passed())
                .map(c -> c.checkName() + ": " + c.details())
                .toList();
        return "Verification failed: " + String.join("; ", failedChecks);
    }

    private void releaseLeaseSafely(RunId runId, String ownerId) {
        try {
            leaseService.releaseLease(runId, ownerId);
        } catch (RuntimeException ex) {
            log.warn("Failed releasing lease for run {} owned by {}: {}", runId.value(), ownerId, ex.getMessage());
        }
    }

    private void recordAudit(
            RunId runId, Optional<TaskId> taskId, String eventType, String detail, Instant occurredAt) {
        String safeDetail = detail.replace("\\", "\\\\").replace("\"", "\\\"");
        String json = "{\"message\":\"" + safeDetail + "\"}";
        auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                runId, taskId, eventType, json, occurredAt));
    }

    private static void emit(List<ExecutionEventListener> listeners, ExecutionEvent event) {
        for (ExecutionEventListener listener : listeners) {
            try {
                listener.onEvent(event);
            } catch (RuntimeException ex) {
                log.warn("ExecutionEventListener threw exception handling {}: {}",
                        event.type(), ex.getMessage(), ex);
            }
        }
    }

    private static WorkflowRunResult buildResult(
            RunId runId,
            String finalStatus,
            List<TaskExecutionRepository.TaskRecord> records,
            Optional<TaskId> haltedTaskId,
            Optional<String> failureReason,
            Instant startedAt,
            Instant finishedAt
    ) {
        int completed = 0;
        int skipped = 0;
        int failed = 0;
        for (TaskExecutionRepository.TaskRecord record : records) {
            if (record.status() == TaskStatus.COMPLETED) {
                completed++;
            } else if (record.status() == TaskStatus.SKIPPED) {
                skipped++;
            } else if (record.status() == TaskStatus.FAILED
                    || record.status() == TaskStatus.PAUSED_FOR_INTERVENTION) {
                failed++;
            }
        }
        return new WorkflowRunResult(
                runId,
                finalStatus,
                records,
                completed,
                skipped,
                failed,
                haltedTaskId,
                failureReason,
                startedAt,
                finishedAt
        );
    }

    private static void restoreMdc(String key, String previousValue) {
        if (previousValue == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previousValue);
        }
    }

    private static final class ActiveRunControl {
        final AtomicBoolean pauseRequested = new AtomicBoolean(false);
        final AtomicBoolean stopRequested = new AtomicBoolean(false);
        final AtomicReference<ExecutionHandle> activeHandle = new AtomicReference<>();
    }

    private record TaskExecutionResult(
            TaskStatus finalStatus,
            Optional<String> failureReason,
            TransitionDecision nextControlFlow
    ) {
    }
}
