package dev.flowpilot.cli.commands;

import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.cli.CliApprovalChannel;
import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.engine.recovery.InterventionListener;
import dev.flowpilot.engine.router.CapabilityRequirements;
import dev.flowpilot.engine.router.DefaultAgentRouter;
import dev.flowpilot.engine.router.RoutingPolicy;
import dev.flowpilot.engine.security.SecurityPolicyEnforcer;
import dev.flowpilot.engine.workflow.AgentDispatcher;
import dev.flowpilot.engine.workflow.ApprovalChannel;
import dev.flowpilot.engine.workflow.ApprovalManager;
import dev.flowpilot.engine.workflow.ApprovalMode;
import dev.flowpilot.engine.workflow.ApprovalPolicy;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.ExecutionStrategy;
import dev.flowpilot.engine.workflow.PromptAssembler;
import dev.flowpilot.engine.workflow.RetryDelayStrategy;
import dev.flowpilot.engine.workflow.TaskDependenciesPolicy;
import dev.flowpilot.engine.workflow.TransitionEvaluator;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.engine.workflow.WorkflowValidator;
import dev.flowpilot.prompt.DefaultPromptEngine;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.document.DocumentRecord;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.task.TaskGraph;
import java.io.PrintWriter;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.UUID;

/**
 * Thin factory assembling engine, security, prompt, routing, approval, and shutdown-hook
 * collaborators for execution CLI commands while keeping business logic in core modules (ADR-012).
 */
final class CliEngineContext {

    private CliEngineContext() {
    }

    static String generateOwnerId(String commandTag) {
        String host = System.getenv("COMPUTERNAME");
        if (host == null || host.isBlank()) {
            host = "cli";
        }
        return host + "-" + commandTag + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    static ApprovalChannel createApprovalChannel(
            PrintWriter out, boolean nonInteractiveFlag, CliRuntimeOptions options) {
        boolean effectiveNonInteractive = nonInteractiveFlag || options.defaultNonInteractive();
        return options.stdinOverride()
                .map(reader -> new CliApprovalChannel(reader, out, effectiveNonInteractive, options.clock()))
                .orElseGet(() -> new CliApprovalChannel(out, effectiveNonInteractive, options.clock()));
    }

    static DefaultWorkflowEngine createWorkflowEngine(
            ProjectConfig config,
            WorkflowDefinition workflow,
            CliSupport.PersistenceBundle persistence,
            ApprovalChannel approvalChannel,
            String adapterOverride,
            CliRuntimeOptions options
    ) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(persistence, "persistence must not be null");
        Objects.requireNonNull(approvalChannel, "approvalChannel must not be null");

        Clock clock = options.clock();
        DocumentManager docManager = new DocumentManager();
        List<DocumentRecord> activeRules = docManager.loadActiveRules(config);
        DefaultPromptEngine promptEngine = new DefaultPromptEngine(docManager, clock);
        SecurityPolicyEnforcer securityEnforcer =
                SecurityPolicyEnforcer.fromProjectConfig(config, CliSupport.redactor());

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

        DefaultAgentRouter router = buildRouter(options);
        RoutingPolicy routingPolicy = buildRoutingPolicy(config, adapterOverride);
        AgentDispatcher dispatcher = router.toDispatcher(
                routingPolicy,
                CapabilityRequirements.none(),
                noOpAgentListener());

        ApprovalManager approvalManager = new ApprovalManager(
                persistence.taskExecutionRepository(),
                persistence.auditEventRepository(),
                approvalChannel,
                clock);

        return new DefaultWorkflowEngine(
                persistence.runRepository(),
                persistence.taskExecutionRepository(),
                persistence.auditEventRepository(),
                persistence.stateManager(),
                persistence.leaseService(),
                promptAssembler,
                dispatcher,
                securityEnforcer.createVerificationEngine(verifyTimeout, clock),
                new WorkflowValidator(),
                new TransitionEvaluator(),
                delay -> { },
                (task, wf) -> Duration.ofSeconds(Math.max(1, wf.timeoutPolicy().defaultTaskTimeoutSeconds())),
                approvalManager,
                clock
        );
    }

    static DefaultWorkflowEngine createControlEngine(
            CliSupport.PersistenceBundle persistence, CliRuntimeOptions options) {
        ApprovalManager approvalManager = new ApprovalManager(
                persistence.taskExecutionRepository(),
                persistence.auditEventRepository(),
                req -> {
                    throw new UnsupportedOperationException("Control engine does not prompt interactively");
                },
                options.clock());

        AgentDispatcher noOpDispatcher = new AgentDispatcher() {
            @Override
            public dev.flowpilot.engine.workflow.AgentDispatchResult submit(
                    dev.flowpilot.domain.spi.ExecutionRequest request) {
                throw new UnsupportedOperationException("Control engine cannot dispatch attempts");
            }

            @Override
            public String adapterIdFor(TaskDefinition task) {
                return "none";
            }

            @Override
            public void cancel(dev.flowpilot.domain.spi.ExecutionHandle handle) {
            }
        };

        return new DefaultWorkflowEngine(
                persistence.runRepository(),
                persistence.taskExecutionRepository(),
                persistence.auditEventRepository(),
                persistence.stateManager(),
                persistence.leaseService(),
                (task, ctx) -> {
                    throw new UnsupportedOperationException("Control engine does not render prompts");
                },
                noOpDispatcher,
                List.of(),
                new WorkflowValidator(),
                new TransitionEvaluator(),
                delay -> { },
                (task, wf) -> Duration.ofSeconds(30),
                approvalManager,
                options.clock()
        );
    }

    static WorkflowDefinition applyExecutionOverrides(
            WorkflowDefinition base,
            TaskGraph graph,
            ExecutionMode modeOverride,
            String fromTaskIdRaw
    ) {
        ExecutionStrategy strategy = base.executionStrategy();
        ApprovalPolicy approvalPolicy = base.approvalPolicy();
        TaskDependenciesPolicy depsPolicy = base.taskDependencies();

        if (modeOverride != null) {
            strategy = new ExecutionStrategy(
                    strategy.type(),
                    strategy.maxParallelTasks(),
                    strategy.stopOnFirstUnrecoveredFailure(),
                    strategy.deterministicOrdering(),
                    true,
                    Optional.of(modeOverride)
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
            TaskId startId;
            try {
                startId = new TaskId(fromTaskIdRaw.trim());
            } catch (IllegalArgumentException ex) {
                throw new ConfigurationException(
                        "Invalid --from-task identifier '" + fromTaskIdRaw + "': " + ex.getMessage(), ex);
            }
            WorkflowValidator validator = new WorkflowValidator();
            List<TaskDefinition> resolved = validator.resolveTasks(base, graph);
            int startIdx = -1;
            for (int i = 0; i < resolved.size(); i++) {
                if (resolved.get(i).id().equals(startId)) {
                    startIdx = i;
                    break;
                }
            }
            if (startIdx < 0) {
                throw new ConfigurationException(
                        "--from-task '" + startId.value() + "' does not exist in workflow task scope");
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

    static int mapRunResultToExitCode(WorkflowRunResult result) {
        return switch (result.finalStatus()) {
            case "COMPLETED" -> ExitCode.OK;
            case "PAUSED_FOR_INTERVENTION", "WAITING_FOR_APPROVAL", "PAUSED" -> ExitCode.PAUSED_FOR_INPUT;
            default -> ExitCode.FAILURE;
        };
    }

    static Thread registerShutdownHook(
            DefaultWorkflowEngine engine,
            CliSupport.PersistenceBundle persistence,
            RunId runId,
            String ownerId,
            CliRuntimeOptions options
    ) {
        Thread hook = new Thread(() -> {
            try {
                engine.stop(runId);
            } catch (RuntimeException ignored) {
                // Best-effort cancellation during JVM shutdown.
            }
            try {
                persistence.leaseService().releaseLease(runId, ownerId);
            } catch (RuntimeException ignored) {
                // Best-effort lease release preventing orphaned execution locks on SIGINT.
            }
        }, "flowpilot-shutdown-" + runId.value());

        options.shutdownHookObserver().ifPresent(observer -> observer.accept(hook));
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            return hook;
        } catch (IllegalStateException ex) {
            return null;
        }
    }

    static void deregisterShutdownHookSafely(Thread hook) {
        if (hook == null) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(hook);
        } catch (IllegalStateException | SecurityException ignored) {
            // JVM already shutting down or already removed.
        }
    }

    static InterventionListener printingInterventionListener(PrintWriter err) {
        return event -> err.printf(
                "INTERVENTION REQUIRED [%s / %s] (%s): %s%n  Recommendation: %s%n",
                event.runId().value(),
                event.taskId().value(),
                event.failureCategory(),
                CliSupport.redact(event.failureReason()),
                CliSupport.redact(event.recommendedRemediation()));
    }

    private static DefaultAgentRouter buildRouter(CliRuntimeOptions options) {
        Map<String, AgentAdapter> byId = new LinkedHashMap<>();
        for (AgentAdapter adapter : options.adaptersOverride()) {
            byId.put(adapter.adapterId(), adapter);
        }
        if (byId.isEmpty()) {
            for (AgentAdapter spiAdapter : ServiceLoader.load(AgentAdapter.class)) {
                byId.putIfAbsent(spiAdapter.adapterId(), spiAdapter);
            }
            byId.putIfAbsent("mock", new MockAgentAdapter());
        }
        return new DefaultAgentRouter(new ArrayList<>(byId.values()));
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

    private static AgentEventListener noOpAgentListener() {
        return new AgentEventListener() {
            @Override
            public void onTextDelta(String delta) {
            }

            @Override
            public void onThoughtDelta(String delta) {
            }

            @Override
            public void onToolCall(String toolName, String summary) {
            }

            @Override
            public void onCompleted(dev.flowpilot.domain.model.AgentOutcome outcome) {
            }
        };
    }
}
