package dev.flowpilot.engine.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.router.CapabilityRequirements;
import dev.flowpilot.engine.router.DefaultAgentRouter;
import dev.flowpilot.engine.router.RoutingPolicy;
import dev.flowpilot.engine.verification.CommandPolicy;
import dev.flowpilot.engine.verification.CommandVerifier;
import dev.flowpilot.engine.verification.FileExistsVerifier;
import dev.flowpilot.engine.workflow.AgentDispatcher;
import dev.flowpilot.engine.workflow.ApprovalMode;
import dev.flowpilot.engine.workflow.ApprovalPolicy;
import dev.flowpilot.engine.workflow.BackoffStrategy;
import dev.flowpilot.engine.workflow.CompletionConditions;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.ExecutionStrategy;
import dev.flowpilot.engine.workflow.FailureHandlingPolicy;
import dev.flowpilot.engine.workflow.PromptAssembler;
import dev.flowpilot.engine.workflow.RetryPolicy;
import dev.flowpilot.engine.workflow.TaskDependenciesPolicy;
import dev.flowpilot.engine.workflow.TimeoutAction;
import dev.flowpilot.engine.workflow.TimeoutPolicy;
import dev.flowpilot.engine.workflow.TransitionEvaluator;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowResumeRequest;
import dev.flowpilot.engine.workflow.WorkflowRunRequest;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.engine.workflow.WorkflowValidator;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import dev.flowpilot.persistence.state.LeaseAndIdempotencyService;
import dev.flowpilot.persistence.state.TaskStateMachineValidator;
import dev.flowpilot.workspace.task.TaskGraph;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InterventionFlowIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-14T18:00:00Z");

    @Test
    void fullInterventionLifecyclePersistsRedactedRemediationAndCompletesAfterHumanFix(@TempDir Path tempDir)
            throws Exception {
        compileWorkspaceVerifierHelper(tempDir, "RemediationProbe");

        IntegrationFixture fixture = IntegrationFixture.create(tempDir);
        WorkflowDefinition workflow = interventionWorkflow(2);

        TaskDefinition t1 = taskWithOutputs(
                "TASK-001", List.of(), 2, List.of("step1.txt"), List.of("java -version"));
        TaskDefinition t2 = taskWithOutputs(
                "TASK-002", List.of("TASK-001"), 2,
                List.of("deliverable.txt"),
                List.of("java -cp " + quotePath(tempDir.toAbsolutePath()) + " RemediationProbe"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2));

        Map<String, AtomicInteger> dispatchCounts = new ConcurrentHashMap<>();
        ScriptedAgentAdapter adapter = new ScriptedAgentAdapter(request -> {
            dispatchCounts.computeIfAbsent(request.taskId().value(), ignored -> new AtomicInteger())
                    .incrementAndGet();
            if ("TASK-001".equals(request.taskId().value())) {
                writeUtf8(request.workspaceRoot().resolve("step1.txt"), "step1-done");
            }
            return new AgentOutcome.Success("Executed " + request.taskId().value(), "ok", new TokenUsage(12, 24));
        });

        DefaultWorkflowEngine engine = fixture.newEngine(adapter);
        List<InterventionRequiredEvent> interventionEvents = new ArrayList<>();
        RunId runId = new RunId("run-intervention-e2e");

        WorkflowRunResult firstRun = engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "runner-1")
                        .withRunId(runId)
                        .withInterventionListeners(List.of(interventionEvents::add)));

        assertThat(firstRun.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(firstRun.haltedTaskId()).contains(new TaskId("TASK-002"));
        assertThat(dispatchCounts.get("TASK-001").get()).isEqualTo(1);
        assertThat(dispatchCounts.get("TASK-002").get()).isEqualTo(3);

        // Remediation event emitted and structured summary persisted & redacted in SQLite
        assertThat(interventionEvents).hasSize(1);
        InterventionRequiredEvent emitted = interventionEvents.getFirst();
        assertThat(emitted.runId()).isEqualTo(runId);
        assertThat(emitted.taskId()).isEqualTo(new TaskId("TASK-002"));
        assertThat(emitted.failureCategory()).isEqualTo(FailureCategory.RETRYABLE_VERIFICATION);
        assertThat(emitted.redactedDiagnostics()).doesNotContain("tok_live_secret123456789");
        assertThat(emitted.redactedDiagnostics()).contains("***REDACTED***");
        assertThat(emitted.recommendedRemediation()).isNotBlank();

        RemediationSummary persistedSummary = engine.interventionCoordinator()
                .findLatestRemediationSummary(runId, new TaskId("TASK-002"))
                .orElseThrow();
        assertThat(persistedSummary.attemptCount()).isEqualTo(3);
        assertThat(persistedSummary.maxRetries()).isEqualTo(2);
        assertThat(persistedSummary.lastVerificationReport()).isPresent();
        assertThat(persistedSummary.lastVerificationReport().get().passed()).isFalse();
        assertThat(persistedSummary.redactedDiagnostics()).doesNotContain("tok_live_secret123456789");
        assertThat(persistedSummary.redactedDiagnostics()).contains("***REDACTED***");

        // Simulate human remediation in the workspace
        Files.writeString(tempDir.resolve("deliverable.txt"), "human-fixed-output", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("fixed.flag"), "ok", StandardCharsets.UTF_8);

        WorkflowRunResult resumed = engine.resume(
                WorkflowResumeRequest.of(runId, workflow, graph, tempDir, "operator-2")
                        .withRemediationNote("Created missing deliverable and fixed RemediationProbe failure"));

        assertThat(resumed.finalStatus()).isEqualTo("COMPLETED");
        assertThat(resumed.completedCount()).isEqualTo(2);
        assertThat(resumed.failedCount()).isZero();
        // Completed TASK-001 was NOT re-executed on resume; TASK-002 ran 1 resumed attempt (total 4)
        assertThat(dispatchCounts.get("TASK-001").get()).isEqualTo(1);
        assertThat(dispatchCounts.get("TASK-002").get()).isEqualTo(4);

        // Historical attempts and verification reports preserved cleanly
        List<TaskExecutionRepository.AttemptRecord> attempts =
                fixture.taskExecutionRepository.findAttempts(runId, new TaskId("TASK-002"));
        assertThat(attempts).extracting(TaskExecutionRepository.AttemptRecord::attemptNumber)
                .containsExactly(1, 2, 3, 4);
        List<VerificationReport> reports =
                fixture.taskExecutionRepository.findVerificationReports(runId, new TaskId("TASK-002"));
        assertThat(reports).hasSize(4);
        assertThat(reports.getLast().passed()).isTrue();

        // Resuming an already completed run rejects cleanly
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(runId, workflow, graph, tempDir, "operator-3")))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void resumingWithoutFixRepausesAndResetRetriesReplenishesBudgetPreservingHistory(@TempDir Path tempDir)
            throws Exception {
        compileWorkspaceVerifierHelper(tempDir, "RemediationProbe");

        IntegrationFixture fixture = IntegrationFixture.create(tempDir);
        WorkflowDefinition workflow = interventionWorkflow(1);

        TaskDefinition t1 = taskWithOutputs(
                "TASK-001", List.of(), 1,
                List.of("deliverable.txt"),
                List.of("java -cp " + quotePath(tempDir.toAbsolutePath()) + " RemediationProbe"));
        TaskGraph graph = TaskGraph.of(List.of(t1));

        AtomicInteger attemptsSeen = new AtomicInteger();
        ScriptedAgentAdapter adapter = new ScriptedAgentAdapter(request -> {
            int attempt = attemptsSeen.incrementAndGet();
            if (attempt >= 5) {
                writeUtf8(request.workspaceRoot().resolve("deliverable.txt"), "recovered-after-reset");
                writeUtf8(request.workspaceRoot().resolve("fixed.flag"), "ok");
            }
            return new AgentOutcome.Success("Attempt " + attempt, "ok", new TokenUsage(10, 10));
        });

        DefaultWorkflowEngine engine = fixture.newEngine(adapter);
        RunId runId = new RunId("run-reset-retries-e2e");

        // Initial run: attempt 1 + 1 retry (attempt 2) -> PAUSED_FOR_INTERVENTION
        WorkflowRunResult firstRun = engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1").withRunId(runId));
        assertThat(firstRun.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(attemptsSeen.get()).isEqualTo(2);

        // Resume WITHOUT fix and WITHOUT --reset-retries: executes attempt 3 and pauses again without retrying
        WorkflowRunResult unfixedResume = engine.resume(
                WorkflowResumeRequest.of(runId, workflow, graph, tempDir, "owner-2"));
        assertThat(unfixedResume.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(attemptsSeen.get()).isEqualTo(3);

        // Resume WITH --reset-retries (baseMaxRetries = 1 -> max_retries = 3 + 1 = 4):
        // attempt 4 fails -> retries once -> attempt 5 succeeds!
        WorkflowRunResult resetResume = engine.resume(
                WorkflowResumeRequest.of(runId, workflow, graph, tempDir, "owner-3")
                        .withResetRetries(true)
                        .withRemediationNote("Replenish retry budget after dependency upgrade"));

        assertThat(resetResume.finalStatus()).isEqualTo("COMPLETED");
        assertThat(attemptsSeen.get()).isEqualTo(5);

        List<TaskExecutionRepository.AttemptRecord> attempts =
                fixture.taskExecutionRepository.findAttempts(runId, new TaskId("TASK-001"));
        assertThat(attempts).extracting(TaskExecutionRepository.AttemptRecord::attemptNumber)
                .containsExactly(1, 2, 3, 4, 5);
        List<VerificationReport> reports =
                fixture.taskExecutionRepository.findVerificationReports(runId, new TaskId("TASK-001"));
        assertThat(reports).hasSize(5);
        assertThat(reports.getLast().passed()).isTrue();

        List<AuditEventRepository.AuditEventRecord> auditEvents =
                fixture.auditEventRepository.findByRunIdAndTaskId(runId, new TaskId("TASK-001"));
        assertThat(auditEvents)
                .filteredOn(e -> InterventionCoordinator.EVENT_INTERVENTION_RESUMED.equals(e.eventType()))
                .anySatisfy(e -> assertThat(e.payloadJson()).contains("\"resetRetries\":true"));
    }

    @Test
    void securityViolationEscalatesImmediatelyToInterventionWithoutRetrying(@TempDir Path tempDir) {
        IntegrationFixture fixture = IntegrationFixture.create(tempDir);
        WorkflowDefinition workflow = interventionWorkflow(3);

        TaskDefinition blockedTask = taskWithOutputs(
                "TASK-001", List.of(), 3, List.of("../escape.txt"), List.of());
        TaskGraph graph = TaskGraph.of(List.of(blockedTask));

        AtomicInteger attemptsSeen = new AtomicInteger();
        ScriptedAgentAdapter adapter = new ScriptedAgentAdapter(request -> {
            attemptsSeen.incrementAndGet();
            return new AgentOutcome.Success("Completed work", "ok", new TokenUsage(5, 5));
        });

        DefaultWorkflowEngine engine = fixture.newEngine(adapter);
        List<InterventionRequiredEvent> events = new ArrayList<>();
        RunId runId = new RunId("run-sec-escalation");

        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId)
                        .withInterventionListeners(List.of(events::add)));

        assertThat(result.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        // Must NOT retry even though max_retries = 3
        assertThat(attemptsSeen.get()).isEqualTo(1);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().failureCategory()).isEqualTo(FailureCategory.SECURITY_VIOLATION);
    }

    @Test
    void interventionCoordinatorGuardsInvalidTaskStates(@TempDir Path tempDir) {
        IntegrationFixture fixture = IntegrationFixture.create(tempDir);
        InterventionCoordinator coordinator = new InterventionCoordinator(
                fixture.taskExecutionRepository,
                fixture.auditEventRepository,
                fixture.stateManager,
                new SecretRedactor(),
                List.of(),
                Clock.fixed(T0, ZoneOffset.UTC));

        RunId missingRun = new RunId("run-missing");
        TaskId taskId = new TaskId("TASK-999");

        assertThatThrownBy(() -> coordinator.prepareForRemediationResume(
                missingRun, taskId, false, 1, "note"))
                .isInstanceOf(ConfigurationException.class);

        RunId runId = new RunId("run-guard");
        fixture.runRepository.save(new RunRepository.RunRecord(
                runId, "flowpilot", "wf", ExecutionMode.AUTOMATIC, "RUNNING", Optional.of(taskId),
                Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
        fixture.taskExecutionRepository.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, taskId, "PHASE-07", TaskStatus.PENDING, 0, 2, Optional.empty(), T0));

        assertThatThrownBy(() -> coordinator.prepareForRemediationResume(
                runId, taskId, false, 2, "not paused"))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    private static void compileWorkspaceVerifierHelper(Path workspaceRoot, String className) throws IOException {
        Path source = workspaceRoot.resolve(className + ".java");
        String code = """
                import java.nio.file.Files;
                import java.nio.file.Path;
                public class RemediationProbe {
                    public static void main(String[] args) {
                        if (!Files.exists(Path.of("fixed.flag"))) {
                            System.err.println("Authorization: Bearer tok_live_secret123456789 missing fixed.flag");
                            System.exit(1);
                        }
                        System.out.println("Probe verified");
                    }
                }
                """;
        Files.writeString(source, code, StandardCharsets.UTF_8);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).as("JDK javac required to compile probe helper").isNotNull();
        int rc = compiler.run(null, null, null, "-d", workspaceRoot.toString(), source.toString());
        assertThat(rc).isZero();
    }

    private static void writeUtf8(Path path, String content) {
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.writeString(path, content, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String quotePath(Path path) {
        String s = path.toString();
        return s.contains(" ") ? "\"" + s + "\"" : s;
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static WorkflowDefinition interventionWorkflow(int maxRetries) {
        return new WorkflowDefinition(
                "wf-intervention",
                "Intervention Recovery Test Workflow",
                Optional.of("1.0.0"),
                Optional.empty(),
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.AUTOMATIC,
                        Optional.of(ExecutionMode.AUTOMATIC),
                        false,
                        true,
                        false,
                        true,
                        0,
                        Optional.of("AUTO"),
                        true,
                        Optional.empty(),
                        Optional.empty()
                ),
                new RetryPolicy(maxRetries, BackoffStrategy.FIXED, 1, 1.0, false, true, List.of()),
                new TimeoutPolicy(15, 15, Optional.empty(), 0, TimeoutAction.PAUSE_FOR_INTERVENTION),
                new TaskDependenciesPolicy("tasks", List.of(), List.of(), true, true, true),
                new CompletionConditions(true, true, true, true),
                new FailureHandlingPolicy(
                        Optional.of("PAUSE_FOR_INTERVENTION"),
                        Optional.empty(),
                        Optional.of("PAUSE_FOR_INTERVENTION"),
                        Optional.empty(),
                        Optional.of("PAUSE_FOR_INTERVENTION"),
                        true)
        );
    }

    private static TaskDefinition taskWithOutputs(
            String id,
            List<String> dependencies,
            int maxRetries,
            List<String> expectedOutputs,
            List<String> verificationCommands
    ) {
        return new TaskDefinition(
                new TaskId(id),
                "Task " + id,
                "PHASE-07",
                Priority.HIGH,
                dependencies.stream().map(TaskId::new).toList(),
                ExecutionMode.AUTOMATIC,
                maxRetries,
                15,
                "Objective for " + id,
                expectedOutputs,
                List.of("Criterion 1"),
                verificationCommands,
                Map.of()
        );
    }

    @FunctionalInterface
    interface OutcomeScript {
        AgentOutcome execute(ExecutionRequest request);
    }

    private static final class ScriptedAgentAdapter implements AgentAdapter {

        private final OutcomeScript script;

        ScriptedAgentAdapter(OutcomeScript script) {
            this.script = script;
        }

        @Override
        public String adapterId() {
            return "scripted-adapter";
        }

        @Override
        public AdapterCapabilities capabilities() {
            return new AdapterCapabilities(false, true, true, true, false, false);
        }

        @Override
        public HealthStatus checkHealth() {
            return HealthStatus.healthy("Scripted test adapter ready");
        }

        @Override
        public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
            AgentOutcome outcome = script.execute(request);
            if (listener != null) {
                listener.onCompleted(outcome);
            }
            return new ExecutionHandle() {
                @Override
                public String handleId() {
                    return "exec-" + request.taskId().value() + "-" + request.idempotencyKey();
                }

                @Override
                public TaskId taskId() {
                    return request.taskId();
                }

                @Override
                public AgentOutcome awaitCompletion() {
                    return outcome;
                }

                @Override
                public boolean isDone() {
                    return true;
                }
            };
        }

        @Override
        public void cancel(ExecutionHandle handle) {
        }
    }

    private static final class IntegrationFixture {

        final RunRepository runRepository;
        final TaskExecutionRepository taskExecutionRepository;
        final AuditEventRepository auditEventRepository;
        final ExecutionStateManager stateManager;
        final LeaseAndIdempotencyService leaseService;
        final Clock clock;

        private IntegrationFixture(
                RunRepository runRepository,
                TaskExecutionRepository taskExecutionRepository,
                AuditEventRepository auditEventRepository,
                ExecutionStateManager stateManager,
                LeaseAndIdempotencyService leaseService,
                Clock clock
        ) {
            this.runRepository = runRepository;
            this.taskExecutionRepository = taskExecutionRepository;
            this.auditEventRepository = auditEventRepository;
            this.stateManager = stateManager;
            this.leaseService = leaseService;
            this.clock = clock;
        }

        static IntegrationFixture create(Path tempDir) {
            Path dbPath = tempDir.resolve("intervention-test.db");
            SqliteConnectionManager cm = new SqliteConnectionManager(dbPath);
            new MigrationRunner(cm).migrate();
            TransactionManager txManager = new TransactionManager(cm);
            SqliteRunRepository runRepo = new SqliteRunRepository(txManager);
            SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(txManager);
            SqliteAuditEventRepository auditRepo = new SqliteAuditEventRepository(txManager, new SecretRedactor());
            Clock fixedClock = Clock.fixed(T0, ZoneOffset.UTC);
            ExecutionStateManager stateMgr = new ExecutionStateManager(
                    txManager, taskRepo, auditRepo, new TaskStateMachineValidator(), fixedClock);
            LeaseAndIdempotencyService leaseSvc = new LeaseAndIdempotencyService(
                    txManager, runRepo, taskRepo, fixedClock);
            return new IntegrationFixture(runRepo, taskRepo, auditRepo, stateMgr, leaseSvc, fixedClock);
        }

        DefaultWorkflowEngine newEngine(ScriptedAgentAdapter adapter) {
            DefaultAgentRouter router = new DefaultAgentRouter(List.of(adapter));
            AgentDispatcher dispatcher = router.toDispatcher(
                    new RoutingPolicy(adapter.adapterId(), List.of(), false),
                    CapabilityRequirements.none(),
                    new AgentEventListener() {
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
                        public void onCompleted(AgentOutcome outcome) {
                        }
                    });

            PromptAssembler assembler = (task, ctx) -> {
                String content = "prompt-" + task.id().value() + "-attempt-" + ctx.attemptNumber()
                        + ctx.previousFailureReason().map(r -> "\nFix previous failure: " + r).orElse("");
                return new RenderedPrompt(
                        "prompt-" + task.id().value() + "-" + ctx.attemptNumber(),
                        task.id(),
                        ctx.attemptNumber(),
                        content,
                        sha256Hex(content),
                        Math.max(1, content.length() / 4),
                        T0);
            };

            return new DefaultWorkflowEngine(
                    runRepository,
                    taskExecutionRepository,
                    auditEventRepository,
                    stateManager,
                    leaseService,
                    assembler,
                    dispatcher,
                    List.of(
                            new FileExistsVerifier(),
                            new CommandVerifier(CommandPolicy.defaults(), Duration.ofSeconds(10))),
                    new WorkflowValidator(),
                    new TransitionEvaluator(),
                    delay -> { },
                    (task, workflow) -> Duration.ofSeconds(15),
                    clock);
        }
    }
}
