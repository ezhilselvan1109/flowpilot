package dev.flowpilot.adapters.simulation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import dev.flowpilot.domain.spi.Verifier;
import dev.flowpilot.engine.router.CapabilityRequirements;
import dev.flowpilot.engine.router.DefaultAgentRouter;
import dev.flowpilot.engine.router.RoutingPolicy;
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
import dev.flowpilot.prompt.DefaultPromptEngine;
import dev.flowpilot.prompt.context.DependencySummary;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.document.DocumentRecord;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Full offline simulation integrating {@link DefaultPromptEngine}, {@link DefaultAgentRouter},
 * {@link MockAgentAdapter}, {@link DefaultWorkflowEngine}, and SQLite persistence.
 *
 * <p>Uses a lightweight test-double {@link Verifier} inspecting generated workspace files cleanly
 * rather than TASK-072's production verification engine, which is outside Batch 02 scope.
 */
class FullEngineSimulationTest {

    private static final Instant T0 = Instant.parse("2026-12-14T16:00:00Z");

    @Test
    void executesMultiTaskWorkflowEndToEndCombiningPromptEngineAgentRouterAndMockAdapter(@TempDir Path tempDir)
            throws Exception {
        Path workspaceRoot = tempDir.resolve("sim-workspace");
        Files.createDirectories(workspaceRoot);
        ProjectManager projectManager = new ProjectManager();
        ProjectConfig projectConfig = projectManager.initProject(workspaceRoot);

        Path repoRoot = locateRepoRoot();
        String templateText = Files.readString(
                repoRoot.resolve(".flowpilot/templates/prompt-template.md"), StandardCharsets.UTF_8);
        Files.createDirectories(workspaceRoot.resolve(".flowpilot/templates"));
        Files.writeString(
                workspaceRoot.resolve(".flowpilot/templates/prompt-template.md"),
                templateText,
                StandardCharsets.UTF_8);
        Files.createDirectories(workspaceRoot.resolve(".flowpilot/rules"));
        for (String rulePath : projectConfig.rules().active()) {
            Path targetRule = workspaceRoot.resolve(rulePath);
            Files.createDirectories(targetRule.getParent());
            Files.writeString(
                    targetRule,
                    Files.readString(repoRoot.resolve(rulePath), StandardCharsets.UTF_8),
                    StandardCharsets.UTF_8);
        }

        DocumentManager documentManager = new DocumentManager(projectManager);
        List<DocumentRecord> activeRules = documentManager.loadActiveRules(projectConfig);
        DefaultPromptEngine promptEngine = new DefaultPromptEngine(
                documentManager, Clock.fixed(T0, ZoneOffset.UTC));

        // Router falls back past unhealthy primary adapter to healthy MockAgentAdapter
        AgentAdapter unhealthyPrimary = unhealthyAdapter("antigravity-cli");
        MockAgentAdapter mockAdapter = new MockAgentAdapter("mock",
                new AdapterCapabilities(true, true, true, true, true, false),
                HealthStatus.healthy("Mock simulation adapter healthy"));

        TaskDefinition t1 = task(
                "TASK-001", "Generate Domain File", List.of(), List.of("out/step1.txt"));
        TaskDefinition t2 = task(
                "TASK-002", "Retry Then Succeed", List.of("TASK-001"), List.of("out/step2.txt"));
        TaskDefinition t3 = task(
                "TASK-003", "Consume Prior Context", List.of("TASK-002"), List.of("out/step3.txt"));
        TaskGraph taskGraph = TaskGraph.of(List.of(t1, t2, t3));

        mockAdapter
                .scriptTask(t1.id(), MockAgentAdapter.ScriptedBehavior.generateFiles(
                        "Created out/step1.txt", Map.of("out/step1.txt", "step1 output")))
                .scriptTask(t2.id(),
                        MockAgentAdapter.ScriptedBehavior.failure(
                                "TRANSIENT_FAILURE",
                                "Compiler failed with token=ghp_superSecret1234567890abcdef",
                                true),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Created out/step2.txt", Map.of("out/step2.txt", "step2 recovered")))
                .scriptTask(t3.id(), MockAgentAdapter.ScriptedBehavior.generateFiles(
                        "Created out/step3.txt", Map.of("out/step3.txt", "step3 final")));

        DefaultAgentRouter router = new DefaultAgentRouter(List.of(unhealthyPrimary, mockAdapter));
        RoutingPolicy routingPolicy = new RoutingPolicy("antigravity-cli", List.of("mock"), false);

        List<String> streamedCallbacks = new CopyOnWriteArrayList<>();
        AgentEventListener eventRecorder = new AgentEventListener() {
            @Override
            public void onTextDelta(String delta) {
                streamedCallbacks.add("text:" + delta);
            }

            @Override
            public void onThoughtDelta(String delta) {
                streamedCallbacks.add("thought:" + delta);
            }

            @Override
            public void onToolCall(String toolName, String summary) {
                streamedCallbacks.add("tool:" + toolName + ":" + summary);
            }

            @Override
            public void onCompleted(AgentOutcome outcome) {
                streamedCallbacks.add("completed:" + outcome.getClass().getSimpleName());
            }
        };

        AgentDispatcher routedDispatcher = router.toDispatcher(
                routingPolicy,
                new CapabilityRequirements(true, true, false, true, false),
                eventRecorder);

        // Initialize SQLite state & repositories
        SqliteConnectionManager cm = SqliteConnectionManager.forWorkspace(workspaceRoot);
        new MigrationRunner(cm).migrate();
        TransactionManager tx = new TransactionManager(cm);
        SqliteRunRepository runRepo = new SqliteRunRepository(tx);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tx);
        SqliteAuditEventRepository auditRepo = new SqliteAuditEventRepository(tx, new SecretRedactor());
        Clock fixedClock = Clock.fixed(T0, ZoneOffset.UTC);
        ExecutionStateManager stateManager = new ExecutionStateManager(
                tx, taskRepo, auditRepo, new TaskStateMachineValidator(), fixedClock);
        LeaseAndIdempotencyService leaseService = new LeaseAndIdempotencyService(tx, runRepo, taskRepo, fixedClock);

        PromptAssembler promptAssembler = (task, ctx) -> {
            List<DependencySummary> completedDeps = task.dependencies().stream()
                    .map(depId -> taskGraph.getTask(depId))
                    .map(dep -> new DependencySummary(dep.id(), dep.title(), "Verified output files created."))
                    .toList();
            PromptContextRequest req = new PromptContextRequest(
                    ctx.runId(),
                    task,
                    ctx.attemptNumber(),
                    task.maxRetries() + 1,
                    workspaceRoot,
                    activeRules,
                    completedDeps,
                    ctx.previousVerificationReport(),
                    ctx.previousFailureReason()
            );
            return promptEngine.render(projectConfig, req);
        };

        // Test-double Verifier checking expected generated workspace files exist (TASK-072 is out of Batch 02 scope)
        Verifier testDoubleFileVerifier = new Verifier() {
            @Override
            public String verifierName() {
                return "simulation-file-exists-test-double";
            }

            @Override
            public List<CheckResult> verify(TaskDefinition task, Path root) {
                List<CheckResult> checks = new ArrayList<>();
                for (String expected : task.expectedFiles()) {
                    boolean exists = Files.isRegularFile(root.resolve(expected));
                    checks.add(exists
                            ? CheckResult.pass("file:" + expected, "Present")
                            : CheckResult.fail("file:" + expected, "Missing: " + expected));
                }
                return checks;
            }
        };

        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                runRepo,
                taskRepo,
                auditRepo,
                stateManager,
                leaseService,
                promptAssembler,
                routedDispatcher,
                List.of(testDoubleFileVerifier),
                new WorkflowValidator(),
                new TransitionEvaluator(),
                delay -> { },
                (task, wf) -> Duration.ofSeconds(10),
                fixedClock
        );

        WorkflowDefinition workflow = new WorkflowDefinition(
                "wf-sim",
                "Batch 02 Simulation",
                Optional.of("1.0"),
                Optional.empty(),
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.AUTOMATIC,
                        Optional.of(ExecutionMode.AUTOMATIC),
                        false, true, false, false, 0, Optional.of("SIM_AUTO"), true,
                        Optional.empty(), Optional.empty()),
                new RetryPolicy(2, BackoffStrategy.EXPONENTIAL, 1, 2.0, true, false, List.of()),
                new TimeoutPolicy(30, 30, Optional.empty(), 1, TimeoutAction.CANCEL_AND_RETRY),
                new TaskDependenciesPolicy("tasks", List.of(), List.of(), true, true, true),
                new CompletionConditions(true, true, true, true),
                new FailureHandlingPolicy(
                        Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty(), true)
        );

        RunId runId = new RunId("run-batch02-sim");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(workflow, taskGraph, workspaceRoot, "flowpilot-sim", "sim-runner")
                        .withRunId(runId));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.completedCount()).isEqualTo(3);
        assertThat(result.failedCount()).isZero();

        // Confirm all 3 generated files exist
        assertThat(Files.readString(workspaceRoot.resolve("out/step1.txt"), StandardCharsets.UTF_8))
                .isEqualTo("step1 output");
        assertThat(Files.readString(workspaceRoot.resolve("out/step2.txt"), StandardCharsets.UTF_8))
                .isEqualTo("step2 recovered");
        assertThat(Files.readString(workspaceRoot.resolve("out/step3.txt"), StandardCharsets.UTF_8))
                .isEqualTo("step3 final");

        // Confirm 4 total adapter dispatches (t1, t2 attempt 1 fail, t2 attempt 2 pass, t3)
        List<ExecutionRequest> requests = mockAdapter.recordedRequests();
        assertThat(requests).hasSize(4);

        // Retry prompt on TASK-002 attempt 2 includes redacted failure context without raw token secret
        String retryPromptContent = requests.get(2).prompt().content();
        assertThat(retryPromptContent)
                .contains("Previous Attempt Failure Diagnostics")
                .contains("TRANSIENT_FAILURE")
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("ghp_superSecret1234567890abcdef");

        // Task 3 prompt includes direct dependency summary from Task 2
        assertThat(requests.get(3).prompt().content())
                .contains("**TASK-002 (Retry Then Succeed):** Verified output files created.");

        // Streaming callbacks and SQLite verification reports & lease release verified
        assertThat(streamedCallbacks).contains("tool:write_file:out/step1.txt", "completed:Failure", "completed:Success");
        assertThat(taskRepo.findTaskExecution(runId, t2.id()).orElseThrow().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(taskRepo.findTaskExecution(runId, t2.id()).orElseThrow().attemptCount()).isEqualTo(2);
        assertThat(taskRepo.findVerificationReports(runId, t3.id())).singleElement()
                .satisfies(vr -> assertThat(vr.passed()).isTrue());
        assertThat(runRepo.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    private static AgentAdapter unhealthyAdapter(String id) {
        return new AgentAdapter() {
            @Override
            public String adapterId() {
                return id;
            }

            @Override
            public AdapterCapabilities capabilities() {
                return new AdapterCapabilities(true, true, false, true, true, false);
            }

            @Override
            public HealthStatus checkHealth() {
                return HealthStatus.unhealthy("CLI not available in simulation");
            }

            @Override
            public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
                throw new UnsupportedOperationException("Unhealthy adapter must not receive submit");
            }

            @Override
            public void cancel(ExecutionHandle handle) {
            }
        };
    }

    private static TaskDefinition task(
            String id, String title, List<String> deps, List<String> expectedFiles) {
        return new TaskDefinition(
                new TaskId(id),
                title,
                "PHASE-05",
                Priority.HIGH,
                deps.stream().map(TaskId::new).toList(),
                ExecutionMode.AUTOMATIC,
                2,
                30,
                "Objective for " + title,
                expectedFiles,
                List.of("Generated file present in workspace"),
                List.of("mvn -pl flowpilot-adapters test"),
                Map.of(
                        "scope", "Simulation task " + id,
                        "instructions", "Generate expected output files",
                        "technical_requirements", "UTF-8 output only",
                        "constraints", "Respect workspace boundaries"
                )
        );
    }

    private static Path locateRepoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null && !Files.exists(current.resolve(".flowpilot").resolve("project.yaml"))) {
            current = current.getParent();
        }
        if (current == null) {
            throw new IllegalStateException("Could not locate repository root");
        }
        return current;
    }
}
