package dev.flowpilot.engine.workflow;

import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.automaticWorkflow;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.completedHandle;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.defaultPromptAssembler;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.task;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.verifier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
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
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TimeoutAndTransitionTest {

    private static final Instant T0 = WorkflowEngineLoopTest.EngineFixture.class != null
            ? Instant.parse("2026-12-14T12:00:00Z")
            : Instant.now();

    @Test
    void evaluatesSkipIfExpressionsDirectlyFromPendingToSkipped(@TempDir Path tempDir) throws Exception {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        Files.writeString(tempDir.resolve("marker.txt"), "present", StandardCharsets.UTF_8);

        TaskDefinition t1 = taskWithMeta("TASK-001", List.of(), Map.of("skip_if", "file_exists:marker.txt"));
        TaskDefinition t2 = taskWithMeta("TASK-002", List.of("TASK-001"), Map.of("skip_if", "dependency_skipped:TASK-001"));
        TaskDefinition t3 = taskWithMeta("TASK-003", List.of("TASK-002"), Map.of("skip_if", "envFlag == skip"));
        TaskDefinition t4 = taskWithMeta("TASK-004", List.of("TASK-003"), Map.of("skip_if", "!shouldRun"));
        TaskDefinition t5 = taskWithMeta("TASK-005", List.of("TASK-004"), Map.of());
        TaskGraph graph = TaskGraph.of(List.of(t1, t2, t3, t4, t5));

        List<String> executed = new ArrayList<>();
        List<ExecutionEvent> events = new ArrayList<>();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    executed.add(req.taskId().value());
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        RunId runId = new RunId("run-skip-test");
        WorkflowRunRequest request = new WorkflowRunRequest(
                Optional.of(runId),
                automaticWorkflow(),
                graph,
                tempDir,
                "flowpilot",
                "owner-1",
                Duration.ofMinutes(5),
                Map.of("envFlag", "skip", "shouldRun", false),
                List.of(events::add)
        );

        WorkflowRunResult result = engine.execute(request);

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.skippedCount()).isEqualTo(4);
        assertThat(result.completedCount()).isEqualTo(1);
        assertThat(executed).containsExactly("TASK-005");
        assertThat(events).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo(ExecutionEventType.TASK_SKIPPED);
            assertThat(e.taskId()).contains(t1.id());
        });
        // Reject workspace-escaping file_exists checks cleanly
        TransitionEvaluator evaluator = new TransitionEvaluator();
        assertThatThrownBy(() -> evaluator.evaluateSkipCondition(
                taskWithMeta("TASK-099", List.of(), Map.of("skip_if", "file_exists:../outside.txt")),
                new TransitionContext(tempDir, Map.of(), Map.of())))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void supportsOnSuccessJumpToAndSkipRemainingDirectives(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);

        TaskDefinition t1 = taskWithMeta("TASK-001", List.of(), Map.of("on_success", "JUMP_TO:TASK-003"));
        TaskDefinition t2 = taskWithMeta("TASK-002", List.of(), Map.of());
        TaskDefinition t3 = taskWithMeta("TASK-003", List.of(), Map.of("on_success", "SKIP_REMAINING"));
        TaskDefinition t4 = taskWithMeta("TASK-004", List.of(), Map.of());
        TaskGraph graph = TaskGraph.of(List.of(t1, t2, t3, t4));

        List<String> executed = new ArrayList<>();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    executed.add(req.taskId().value());
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        RunId runId = new RunId("run-jump-skip");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(automaticWorkflow(), graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(executed).containsExactly("TASK-001", "TASK-003");
        assertThat(result.completedCount()).isEqualTo(2);
        assertThat(result.skippedCount()).isEqualTo(2);
        assertThat(f.tasks.findTaskExecution(runId, t2.id()).orElseThrow().status()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(f.tasks.findTaskExecution(runId, t4.id()).orElseThrow().status()).isEqualTo(TaskStatus.SKIPPED);
    }

    @Test
    void cancelsTimedOutExecutionGracefullyRetriesWithErrorContextAndLeaksZeroThreads(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition retryWorkflow = workflowWithRetryAndTimeout(
                2, BackoffStrategy.EXPONENTIAL, 5, 2.0, TimeoutAction.CANCEL_AND_RETRY, "FAIL");
        TaskDefinition t1 = new TaskDefinition(
                new TaskId("TASK-001"),
                "Timeout then retry",
                "PHASE-01",
                Priority.HIGH,
                List.of(),
                ExecutionMode.AUTOMATIC,
                2,
                1,
                "Objective",
                List.of("README.md"),
                List.of("Passes on attempt 2"),
                List.of("mvn test"),
                Map.of()
        );
        TaskGraph graph = TaskGraph.of(List.of(t1));

        List<Duration> recordedDelays = new ArrayList<>();
        List<Optional<String>> seenFailureContexts = new ArrayList<>();
        AtomicBoolean cancelledFirstAttempt = new AtomicBoolean();
        AtomicInteger attemptCounter = new AtomicInteger();
        List<ExecutionEvent> events = new ArrayList<>();

        AgentDispatcher dispatcher = new AgentDispatcher() {
            @Override
            public AgentDispatchResult submit(ExecutionRequest request) {
                int current = attemptCounter.incrementAndGet();
                if (current == 1) {
                    CompletableFuture<AgentOutcome> blocked = new CompletableFuture<>();
                    return new AgentDispatchResult("mock", new ExecutionHandle() {
                        @Override
                        public String handleId() {
                            return "h-1";
                        }

                        @Override
                        public TaskId taskId() {
                            return request.taskId();
                        }

                        @Override
                        public AgentOutcome awaitCompletion() {
                            try {
                                return blocked.get(5, TimeUnit.SECONDS);
                            } catch (Exception ex) {
                                return new AgentOutcome.Cancelled("Interrupted");
                            }
                        }

                        @Override
                        public boolean isDone() {
                            return blocked.isDone();
                        }

                        @Override
                        public String toString() {
                            return "blocking-handle-1";
                        }
                    });
                }
                return new AgentDispatchResult("mock",
                        completedHandle(request.taskId(),
                                new AgentOutcome.Success("Recovered on attempt 2", "ok", TokenUsage.zero())));
            }

            @Override
            public void cancel(ExecutionHandle handle) {
                cancelledFirstAttempt.set(true);
            }
        };

        long platformThreadsBefore = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> !t.isVirtual() && t.getName().contains("flowpilot-await"))
                .count();

        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                (task, ctx) -> {
                    seenFailureContexts.add(ctx.previousFailureReason());
                    return new RenderedPrompt(
                            "p-" + ctx.attemptNumber(),
                            task.id(),
                            ctx.attemptNumber(),
                            "Attempt " + ctx.attemptNumber(),
                            "hash-" + ctx.attemptNumber(),
                            40,
                            T0
                    );
                },
                dispatcher,
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok")))),
                new WorkflowValidator(),
                new TransitionEvaluator(),
                recordedDelays::add,
                (task, wf) -> Duration.ofMillis(40),
                f.clock
        );

        RunId runId = new RunId("run-timeout-retry");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(retryWorkflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId)
                        .withListeners(List.of(events::add)));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(cancelledFirstAttempt.get()).isTrue();
        assertThat(attemptCounter.get()).isEqualTo(2);
        assertThat(recordedDelays).containsExactly(Duration.ofSeconds(5));
        assertThat(seenFailureContexts.get(0)).isEmpty();
        assertThat(seenFailureContexts.get(1)).isPresent();
        assertThat(seenFailureContexts.get(1).get()).contains("timed out");
        assertThat(events).anyMatch(e -> e.type() == ExecutionEventType.TASK_TIMED_OUT);
        assertThat(events).anyMatch(e -> e.type() == ExecutionEventType.RETRY_SCHEDULED);
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().attemptCount()).isEqualTo(2);
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();

        long platformThreadsAfter = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> !t.isVirtual() && t.getName().contains("flowpilot-await"))
                .count();
        assertThat(platformThreadsAfter).isEqualTo(platformThreadsBefore);
    }

    @Test
    void handlesTimeoutPauseForInterventionEvenWhenCancelThrows(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition pauseWorkflow = workflowWithRetryAndTimeout(
                2, BackoffStrategy.FIXED, 1, 1.0, TimeoutAction.PAUSE_FOR_INTERVENTION, "PAUSE_FOR_INTERVENTION");
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskGraph graph = TaskGraph.of(List.of(t1));

        AgentDispatcher dispatcher = new AgentDispatcher() {
            @Override
            public AgentDispatchResult submit(ExecutionRequest request) {
                return new AgentDispatchResult("mock", new ExecutionHandle() {
                    @Override
                    public String handleId() {
                        return "hang-handle";
                    }

                    @Override
                    public TaskId taskId() {
                        return request.taskId();
                    }

                    @Override
                    public AgentOutcome awaitCompletion() {
                        try {
                            Thread.sleep(2_000);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        return new AgentOutcome.Cancelled("Interrupted");
                    }

                    @Override
                    public boolean isDone() {
                        return false;
                    }
                });
            }

            @Override
            public void cancel(ExecutionHandle handle) {
                throw new IllegalStateException("Cancel RPC failed");
            }
        };

        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                defaultPromptAssembler(),
                dispatcher,
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok")))),
                new WorkflowValidator(),
                new TransitionEvaluator(),
                delay -> { },
                (task, wf) -> Duration.ofMillis(30),
                f.clock
        );

        RunId runId = new RunId("run-timeout-pause");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(pauseWorkflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId));

        assertThat(result.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(result.haltedTaskId()).contains(t1.id());
        assertThat(result.failureReason()).isPresent();
        assertThat(result.failureReason().get()).contains("Cancel RPC failed");
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().status())
                .isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void injectsVerificationErrorsOnRetryAndSkipsRetriesForNonRetryableErrors(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition retryWorkflow = workflowWithRetryAndTimeout(
                3, BackoffStrategy.EXPONENTIAL, 2, 2.0, TimeoutAction.CANCEL_AND_RETRY, "PAUSE_FOR_INTERVENTION");
        TaskDefinition t1 = new TaskDefinition(
                new TaskId("TASK-001"), "Retry verify fail", "PHASE-01", Priority.HIGH,
                List.of(), ExecutionMode.AUTOMATIC, 3, 30,
                "Obj", List.of("README.md"), List.of("Crit"), List.of("mvn test"), Map.of());
        TaskDefinition t2 = new TaskDefinition(
                new TaskId("TASK-002"), "Non-retryable fail", "PHASE-01", Priority.HIGH,
                List.of(new TaskId("TASK-001")), ExecutionMode.AUTOMATIC, 3, 30,
                "Obj", List.of("README.md"), List.of("Crit"), List.of("mvn test"), Map.of());
        TaskGraph graph = TaskGraph.of(List.of(t1, t2));

        List<Duration> delays = new ArrayList<>();
        List<PromptAssemblyContext> t1Prompts = new ArrayList<>();
        AtomicInteger t1Attempts = new AtomicInteger();
        AtomicInteger t1VerifyAttempts = new AtomicInteger();
        AtomicInteger t2Attempts = new AtomicInteger();

        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                (task, ctx) -> {
                    if (task.id().equals(t1.id())) {
                        t1Prompts.add(ctx);
                    }
                    return new RenderedPrompt(
                            "p-" + task.id().value() + "-" + ctx.attemptNumber(),
                            task.id(),
                            ctx.attemptNumber(),
                            "Prompt",
                            "hash-" + task.id().value() + "-" + ctx.attemptNumber(),
                            20,
                            T0
                    );
                },
                req -> {
                    if (req.taskId().equals(t1.id())) {
                        t1Attempts.incrementAndGet();
                        return new AgentDispatchResult("mock",
                                completedHandle(req.taskId(), new AgentOutcome.Success("done", "ok", TokenUsage.zero())));
                    }
                    t2Attempts.incrementAndGet();
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(),
                                    new AgentOutcome.Failure("SECURITY_POLICY_VIOLATION", "Blocked command", false)));
                },
                List.of(verifier("mvn-test", (task, root) -> {
                    if (task.id().equals(t1.id()) && t1VerifyAttempts.incrementAndGet() < 3) {
                        return List.of(CheckResult.fail("mvn-test", "Check failed on try"));
                    }
                    return List.of(CheckResult.pass("mvn-test", "Clean pass"));
                })),
                new WorkflowValidator(),
                new TransitionEvaluator(),
                delays::add,
                (task, wf) -> Duration.ofSeconds(10),
                f.clock
        );

        RunId runId = new RunId("run-verify-retry-inject");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(retryWorkflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId));

        assertThat(t1Attempts.get()).isEqualTo(3);
        assertThat(t1Prompts).hasSize(3);
        assertThat(t1Prompts.get(0).previousVerificationReport()).isEmpty();
        assertThat(t1Prompts.get(1).previousVerificationReport()).isPresent();
        assertThat(t1Prompts.get(2).previousFailureReason()).contains("Verification failed: mvn-test: Check failed on try");
        assertThat(delays).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(4));

        // TASK-002 matched nonRetryableErrors / retryable=false, so only 1 attempt and paused for intervention
        assertThat(t2Attempts.get()).isEqualTo(1);
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(f.tasks.findTaskExecution(runId, t2.id()).orElseThrow().status())
                .isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);
        assertThat(result.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(RetryDelayStrategy.computeDelay(retryWorkflow.retryPolicy(), 3))
                .isEqualTo(Duration.ofSeconds(8));
        assertThat(RetryDelayStrategy.computeDelay(
                new RetryPolicy(3, BackoffStrategy.LINEAR, 3, 1.0, false, false, List.of()), 3))
                .isEqualTo(Duration.ofSeconds(9));
    }

    private static TaskDefinition taskWithMeta(String id, List<String> deps, Map<String, String> metadata) {
        return new TaskDefinition(
                new TaskId(id),
                "Task " + id,
                "PHASE-01",
                Priority.MEDIUM,
                deps.stream().map(TaskId::new).toList(),
                ExecutionMode.AUTOMATIC,
                0,
                30,
                "Objective for " + id,
                List.of("README.md"),
                List.of("Must pass"),
                List.of("mvn test"),
                metadata
        );
    }

    private static WorkflowDefinition workflowWithRetryAndTimeout(
            int maxRetries,
            BackoffStrategy backoffStrategy,
            int initialDelaySeconds,
            double multiplier,
            TimeoutAction onTimeout,
            String onRetriesExhausted
    ) {
        return new WorkflowDefinition(
                "wf-retry-timeout",
                "Retry & Timeout Workflow",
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
                new RetryPolicy(
                        maxRetries,
                        backoffStrategy,
                        initialDelaySeconds,
                        multiplier,
                        true,
                        false,
                        List.of("SECURITY_POLICY_VIOLATION")
                ),
                new TimeoutPolicy(30, 30, Optional.empty(), 0, onTimeout),
                new TaskDependenciesPolicy("tasks", List.of(), List.of(), true, true, true),
                new CompletionConditions(true, true, true, true),
                new FailureHandlingPolicy(
                        Optional.empty(),
                        Optional.empty(),
                        Optional.ofNullable(onRetriesExhausted),
                        Optional.empty(),
                        Optional.empty(),
                        true
                )
        );
    }
}
