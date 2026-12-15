package dev.flowpilot.engine.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.LeaseConflictException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.domain.spi.Verifier;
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
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkflowEngineLoopTest {

    private static final Instant T0 = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void executesDiamondDagSequentiallyInDeterministicTopologicalOrderAndReleasesLease(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();

        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", List.of("TASK-001"));
        TaskDefinition t3 = task("TASK-003", "PHASE-01", List.of("TASK-001"));
        TaskDefinition t4 = task("TASK-004", "PHASE-01", List.of("TASK-002", "TASK-003"));
        TaskGraph graph = TaskGraph.of(List.of(t4, t3, t2, t1));

        List<String> executedOrder = new ArrayList<>();
        List<ExecutionEvent> events = new ArrayList<>();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                request -> {
                    executedOrder.add(request.taskId().value());
                    return new AgentDispatchResult("mock-adapter",
                            completedHandle(request.taskId(),
                                    new AgentOutcome.Success("Done " + request.taskId().value(), "ok", new TokenUsage(10, 20))));
                },
                List.of(verifier("unit-check", (task, root) ->
                        List.of(CheckResult.pass("unit-check", "Verified " + task.id().value()))))
        );

        RunId runId = new RunId("run-diamond-1");
        WorkflowRunRequest req = WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                .withRunId(runId)
                .withListeners(List.of(events::add));

        WorkflowRunResult result = engine.execute(req);

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.completedCount()).isEqualTo(4);
        assertThat(result.failedCount()).isZero();
        assertThat(executedOrder).containsExactly("TASK-001", "TASK-002", "TASK-003", "TASK-004");

        // Enforce DOC-302 invariant: RUNNING never transitions directly to COMPLETED
        List<ExecutionEvent> transitionEvents = events.stream()
                .filter(e -> e.type() == ExecutionEventType.TASK_TRANSITIONED)
                .toList();
        assertThat(transitionEvents).noneSatisfy(e -> {
            assertThat(e.fromStatus()).contains(TaskStatus.RUNNING);
            assertThat(e.toStatus()).contains(TaskStatus.COMPLETED);
        });
        assertThat(transitionEvents).anySatisfy(e -> {
            assertThat(e.taskId()).contains(new TaskId("TASK-001"));
            assertThat(e.fromStatus()).contains(TaskStatus.RUNNING);
            assertThat(e.toStatus()).contains(TaskStatus.VERIFYING);
        });
        assertThat(transitionEvents).anySatisfy(e -> {
            assertThat(e.taskId()).contains(new TaskId("TASK-001"));
            assertThat(e.fromStatus()).contains(TaskStatus.VERIFYING);
            assertThat(e.toStatus()).contains(TaskStatus.COMPLETED);
        });

        // Verify lease released cleanly and verification reports persisted
        RunRepository.RunRecord persistedRun = f.runs.findById(runId).orElseThrow();
        assertThat(persistedRun.status()).isEqualTo("COMPLETED");
        assertThat(persistedRun.leaseOwner()).isEmpty();
        assertThat(f.tasks.findVerificationReports(runId, new TaskId("TASK-001"))).hasSize(1);
    }

    @Test
    void handlesEmptyTaskGraphCleanlyAndReleasesLease(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        AtomicInteger dispatched = new AtomicInteger();

        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                request -> {
                    dispatched.incrementAndGet();
                    throw new AssertionError("Should not dispatch any tasks");
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        RunId runId = new RunId("run-empty");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(workflow, TaskGraph.empty(), tempDir, "flowpilot", "owner-1")
                        .withRunId(runId));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.taskRecords()).isEmpty();
        assertThat(dispatched.get()).isZero();
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void rejectsConcurrentRunWithActiveLease(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskGraph graph = TaskGraph.of(List.of(task("TASK-001", "PHASE-01", List.of())));
        RunId runId = new RunId("run-leased");

        f.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", workflow.workflowId(), ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.empty(), Optional.of("other-owner"), Optional.of(T0.plusSeconds(300)),
                T0, T0, Optional.empty()));

        AtomicInteger submitCalls = new AtomicInteger();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    submitCalls.incrementAndGet();
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        assertThatThrownBy(() -> engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "competing-owner")
                        .withRunId(runId)))
                .isInstanceOf(LeaseConflictException.class);
        assertThat(submitCalls.get()).isZero();
    }

    @Test
    void preventsDuplicateAttemptSubmissionUsingIdempotencyKey(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskGraph graph = TaskGraph.of(List.of(t1));
        RunId runId = new RunId("run-dup-attempt");

        f.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", workflow.workflowId(), ExecutionMode.AUTOMATIC, "PENDING",
                Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t1.id(), t1.phase(), TaskStatus.PENDING, 0, 0, Optional.empty(), T0));
        f.tasks.registerAttempt(new TaskExecutionRepository.AttemptRecord(
                "pre-existing-attempt",
                runId,
                t1.id(),
                1,
                runId.value() + ":TASK-001:1",
                "default-adapter",
                "different-prompt-hash",
                Optional.empty(),
                Optional.empty(),
                0,
                T0,
                Optional.empty()
        ));

        AtomicInteger submitCalls = new AtomicInteger();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    submitCalls.incrementAndGet();
                    return new AgentDispatchResult("default-adapter",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        assertThatThrownBy(() -> engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId)))
                .isInstanceOf(DuplicateSubmissionException.class);
        assertThat(submitCalls.get()).isZero();
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void verificationFailureMarksTaskFailedStopsDependentsAndReleasesLease(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", List.of("TASK-001"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2));

        List<String> executedTasks = new ArrayList<>();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    executedTasks.add(req.taskId().value());
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("claimed done", "ok", TokenUsage.zero())));
                },
                List.of(verifier("mvn-test", (task, root) -> List.of(CheckResult.fail("mvn-test", "2 tests failed"))))
        );

        RunId runId = new RunId("run-verify-fail");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId));

        assertThat(result.finalStatus()).isEqualTo("FAILED");
        assertThat(result.haltedTaskId()).contains(t1.id());
        assertThat(result.failedCount()).isEqualTo(1);
        assertThat(executedTasks).containsExactly("TASK-001");
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().status()).isEqualTo(TaskStatus.FAILED);
        assertThat(f.tasks.findTaskExecution(runId, t2.id()).orElseThrow().status()).isEqualTo(TaskStatus.PENDING);
        assertThat(f.tasks.findVerificationReports(runId, t1.id())).singleElement()
                .satisfies(report -> assertThat(report.passed()).isFalse());
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void agentFailureAndDispatchExceptionTransitionTaskToFailedAndReleaseLease(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskGraph graph = TaskGraph.of(List.of(t1));

        DefaultWorkflowEngine failingAgentEngine = f.newEngine(
                defaultPromptAssembler(),
                req -> new AgentDispatchResult("mock",
                        completedHandle(req.taskId(), new AgentOutcome.Failure("CLI_ERROR", "Non-zero exit", false))),
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        RunId run1 = new RunId("run-agent-fail");
        WorkflowRunResult r1 = failingAgentEngine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1").withRunId(run1));
        assertThat(r1.finalStatus()).isEqualTo("FAILED");
        assertThat(f.tasks.findTaskExecution(run1, t1.id()).orElseThrow().status()).isEqualTo(TaskStatus.FAILED);
        assertThat(f.runs.findById(run1).orElseThrow().leaseOwner()).isEmpty();

        DefaultWorkflowEngine throwingSubmitEngine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    throw new IllegalStateException("Adapter crash before launch");
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );
        RunId run2 = new RunId("run-submit-crash");
        WorkflowRunResult r2 = throwingSubmitEngine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1").withRunId(run2));
        assertThat(r2.finalStatus()).isEqualTo("FAILED");
        assertThat(f.tasks.findTaskExecution(run2, t1.id()).orElseThrow().status()).isEqualTo(TaskStatus.FAILED);
        assertThat(f.runs.findById(run2).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void defensiveListenerHandlingPreventsListenerExceptionFromBreakingExecution(@TempDir Path tempDir) {
        EngineFixture f = EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskGraph graph = TaskGraph.of(List.of(task("TASK-001", "PHASE-01", List.of())));

        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> new AgentDispatchResult("mock",
                        completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero()))),
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                        .withListeners(List.of(event -> {
                            throw new RuntimeException("Listener boom");
                        })));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.completedCount()).isEqualTo(1);
    }

    static Verifier verifier(String name, BiFunction<TaskDefinition, Path, List<CheckResult>> fn) {
        return new Verifier() {
            @Override
            public String verifierName() {
                return name;
            }

            @Override
            public List<CheckResult> verify(TaskDefinition task, Path workspaceRoot) {
                return fn.apply(task, workspaceRoot);
            }
        };
    }

    static PromptAssembler defaultPromptAssembler() {
        return (task, ctx) -> new RenderedPrompt(
                "prompt-" + task.id().value() + "-" + ctx.attemptNumber(),
                task.id(),
                ctx.attemptNumber(),
                "Execute " + task.title(),
                "sha256-" + task.id().value() + "-" + ctx.attemptNumber(),
                50,
                T0
        );
    }

    static ExecutionHandle completedHandle(TaskId taskId, AgentOutcome outcome) {
        return new ExecutionHandle() {
            @Override
            public String handleId() {
                return "handle-" + taskId.value();
            }

            @Override
            public TaskId taskId() {
                return taskId;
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

    static WorkflowDefinition automaticWorkflow() {
        return new WorkflowDefinition(
                "wf-auto",
                "Automatic Workflow",
                Optional.of("1.0"),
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
                new RetryPolicy(0, BackoffStrategy.NONE, 0, 1.0, false, false, List.of()),
                new TimeoutPolicy(30, 30, Optional.empty(), 1, TimeoutAction.CANCEL_AND_RETRY),
                new TaskDependenciesPolicy("tasks", List.of(), List.of(), true, true, true),
                new CompletionConditions(true, true, true, true),
                new FailureHandlingPolicy(
                        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), true)
        );
    }

    static TaskDefinition task(String id, String phase, List<String> deps) {
        return new TaskDefinition(
                new TaskId(id),
                "Task " + id,
                phase,
                Priority.HIGH,
                deps.stream().map(TaskId::new).toList(),
                ExecutionMode.AUTOMATIC,
                0,
                30,
                "Objective for " + id,
                List.of("README.md"),
                List.of("Must pass"),
                List.of("mvn test"),
                Map.of()
        );
    }

    static final class EngineFixture {
        final SqliteConnectionManager connectionManager;
        final TransactionManager transactionManager;
        final RunRepository runs;
        final TaskExecutionRepository tasks;
        final AuditEventRepository audits;
        final ExecutionStateManager stateManager;
        final LeaseAndIdempotencyService leaseService;
        final Clock clock;

        private EngineFixture(
                SqliteConnectionManager connectionManager,
                TransactionManager transactionManager,
                RunRepository runs,
                TaskExecutionRepository tasks,
                AuditEventRepository audits,
                ExecutionStateManager stateManager,
                LeaseAndIdempotencyService leaseService,
                Clock clock
        ) {
            this.connectionManager = connectionManager;
            this.transactionManager = transactionManager;
            this.runs = runs;
            this.tasks = tasks;
            this.audits = audits;
            this.stateManager = stateManager;
            this.leaseService = leaseService;
            this.clock = clock;
        }

        static EngineFixture create(Path tempDir) {
            Path dbPath = tempDir.resolve("flowpilot-test.db");
            SqliteConnectionManager cm = new SqliteConnectionManager(dbPath);
            new MigrationRunner(cm).migrate();
            TransactionManager tm = new TransactionManager(cm);
            SqliteRunRepository runRepo = new SqliteRunRepository(tm);
            SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);
            SqliteAuditEventRepository auditRepo = new SqliteAuditEventRepository(tm, new SecretRedactor());
            Clock fixedClock = Clock.fixed(T0, ZoneOffset.UTC);
            ExecutionStateManager sm = new ExecutionStateManager(
                    tm, taskRepo, auditRepo, new TaskStateMachineValidator(), fixedClock);
            LeaseAndIdempotencyService ls = new LeaseAndIdempotencyService(tm, runRepo, taskRepo, fixedClock);
            return new EngineFixture(cm, tm, runRepo, taskRepo, auditRepo, sm, ls, fixedClock);
        }

        DefaultWorkflowEngine newEngine(
                PromptAssembler assembler, AgentDispatcher dispatcher, List<Verifier> verifiers) {
            return new DefaultWorkflowEngine(
                    runs, tasks, audits, stateManager, leaseService, assembler, dispatcher, verifiers,
                    new WorkflowValidator(), clock);
        }
    }
}
