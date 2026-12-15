package dev.flowpilot.engine.workflow;

import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.automaticWorkflow;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.completedHandle;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.defaultPromptAssembler;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.task;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.verifier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.exception.LeaseConflictException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PauseResumeStopTest {

    private static final Instant T0 = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void pausesAtSafeStepBoundaryAndResumesAcrossEngineRestartWithoutReRunningCompletedTasks(
            @TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", List.of("TASK-001"));
        TaskDefinition t3 = task("TASK-003", "PHASE-01", List.of("TASK-002"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2, t3));

        RunId runId = new RunId("run-pause-resume");
        AtomicReference<DefaultWorkflowEngine> engineRef = new AtomicReference<>();
        List<String> executedPhase1 = new ArrayList<>();
        List<ExecutionEvent> events = new ArrayList<>();

        DefaultWorkflowEngine engine1 = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    executedPhase1.add(req.taskId().value());
                    if (req.taskId().equals(t1.id())) {
                        assertThat(engineRef.get().pause(runId)).isTrue();
                    }
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );
        engineRef.set(engine1);

        WorkflowRunResult pausedResult = engine1.execute(
                WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId)
                        .withListeners(List.of(events::add)));

        assertThat(pausedResult.finalStatus()).isEqualTo("PAUSED");
        assertThat(pausedResult.completedCount()).isEqualTo(1);
        assertThat(executedPhase1).containsExactly("TASK-001");
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(f.tasks.findTaskExecution(runId, t2.id()).orElseThrow().status()).isEqualTo(TaskStatus.PAUSED);
        assertThat(f.tasks.findTaskExecution(runId, t3.id()).orElseThrow().status()).isEqualTo(TaskStatus.PENDING);
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
        assertThat(events).anyMatch(e -> e.type() == ExecutionEventType.RUN_PAUSED);

        // Fresh engine instance reconstructs from SQLite checkpoint and resumes only unfinished tasks
        List<String> executedPhase2 = new ArrayList<>();
        List<ExecutionEvent> resumeEvents = new ArrayList<>();
        DefaultWorkflowEngine engine2 = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    executedPhase2.add(req.taskId().value());
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("resumed", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        WorkflowRunResult resumedResult = engine2.resume(
                WorkflowResumeRequest.of(runId, workflow, graph, tempDir, "owner-2")
                        .withListeners(List.of(resumeEvents::add)));

        assertThat(resumedResult.finalStatus()).isEqualTo("COMPLETED");
        assertThat(resumedResult.completedCount()).isEqualTo(3);
        assertThat(executedPhase2).containsExactly("TASK-002", "TASK-003");
        assertThat(resumeEvents).anyMatch(e -> e.type() == ExecutionEventType.RUN_RESUMED);
        assertThat(resumeEvents).anyMatch(e -> e.type() == ExecutionEventType.RUN_COMPLETED);
        assertThat(f.audits.findByRunId(runId))
                .anyMatch(a -> "CHECKPOINT_RECOVERED".equals(a.eventType()));
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void recoversStaleRunningSubmittedAndVerifyingStatesWithMonotonicAttemptNumbers(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", List.of("TASK-001"));
        TaskDefinition t3 = task("TASK-003", "PHASE-01", List.of("TASK-002"));
        TaskDefinition t4 = task("TASK-004", "PHASE-01", List.of("TASK-003"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2, t3, t4));
        RunId runId = new RunId("run-crash-recovery");

        f.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", workflow.workflowId(), ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.of(t2.id()), Optional.of("dead-worker"), Optional.of(T0.minusSeconds(60)),
                T0.minusSeconds(120), T0.minusSeconds(120), Optional.empty()));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t1.id(), t1.phase(), TaskStatus.COMPLETED, 1, 0, Optional.empty(), T0));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t2.id(), t2.phase(), TaskStatus.RUNNING, 1, 0, Optional.empty(), T0));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t3.id(), t3.phase(), TaskStatus.SUBMITTED, 1, 0, Optional.empty(), T0));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t4.id(), t4.phase(), TaskStatus.VERIFYING, 1, 0, Optional.empty(), T0));

        f.tasks.registerAttempt(new TaskExecutionRepository.AttemptRecord(
                "open-att-t2", runId, t2.id(), 1, runId.value() + ":TASK-002:1", "default-adapter",
                "hash-old-2", Optional.empty(), Optional.empty(), 0, T0, Optional.empty()));
        f.tasks.registerAttempt(new TaskExecutionRepository.AttemptRecord(
                "open-att-t3", runId, t3.id(), 1, runId.value() + ":TASK-003:1", "default-adapter",
                "hash-old-3", Optional.empty(), Optional.empty(), 0, T0, Optional.empty()));

        List<String> executed = new ArrayList<>();
        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                req -> {
                    executed.add(req.taskId().value() + "#" + req.prompt().attemptNumber());
                    return new AgentDispatchResult("default-adapter",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        WorkflowRunResult result = engine.resume(
                WorkflowResumeRequest.of(runId, workflow, graph, tempDir, "recovery-worker"));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.completedCount()).isEqualTo(4);
        assertThat(executed).containsExactly("TASK-002#2", "TASK-003#2", "TASK-004#2");

        List<TaskExecutionRepository.AttemptRecord> t2Attempts = f.tasks.findAttempts(runId, t2.id());
        assertThat(t2Attempts).hasSize(2);
        assertThat(t2Attempts.get(0).agentStatus()).contains("CANCELLED");
        assertThat(t2Attempts.get(1).agentStatus()).contains("SUCCESS");
    }

    @Test
    void stopsActiveRunCancellingHandleAndSupportsOfflineStopAndRefusesStoppedResume(
            @TempDir Path tempDir) throws Exception {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition workflow = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", List.of("TASK-001"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2));
        RunId activeRunId = new RunId("run-active-stop");

        CountDownLatch startedLatch = new CountDownLatch(1);
        CompletableFuture<AgentOutcome> handleFuture = new CompletableFuture<>();
        AtomicBoolean cancelledInvoked = new AtomicBoolean();
        List<ExecutionEvent> events = new ArrayList<>();

        AgentDispatcher dispatcher = new AgentDispatcher() {
            @Override
            public AgentDispatchResult submit(ExecutionRequest request) {
                startedLatch.countDown();
                return new AgentDispatchResult("mock", new ExecutionHandle() {
                    @Override
                    public String handleId() {
                        return "h-stop";
                    }

                    @Override
                    public TaskId taskId() {
                        return request.taskId();
                    }

                    @Override
                    public AgentOutcome awaitCompletion() {
                        return handleFuture.join();
                    }

                    @Override
                    public boolean isDone() {
                        return handleFuture.isDone();
                    }
                });
            }

            @Override
            public void cancel(ExecutionHandle handle) {
                cancelledInvoked.set(true);
                handleFuture.complete(new AgentOutcome.Cancelled("Stopped by operator"));
            }
        };

        DefaultWorkflowEngine engine = f.newEngine(
                defaultPromptAssembler(),
                dispatcher,
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok"))))
        );

        try (ExecutorService runner = Executors.newSingleThreadExecutor()) {
            Future<WorkflowRunResult> future = runner.submit(() -> engine.execute(
                    WorkflowRunRequest.of(workflow, graph, tempDir, "flowpilot", "owner-1")
                            .withRunId(activeRunId)
                            .withListeners(List.of(events::add))));

            assertThat(startedLatch.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(engine.stop(activeRunId)).isTrue();

            WorkflowRunResult stoppedResult = future.get(3, TimeUnit.SECONDS);
            assertThat(cancelledInvoked.get()).isTrue();
            assertThat(stoppedResult.finalStatus()).isEqualTo("STOPPED");
            assertThat(stoppedResult.haltedTaskId()).contains(t1.id());
            assertThat(f.tasks.findTaskExecution(activeRunId, t1.id()).orElseThrow().status())
                    .isEqualTo(TaskStatus.STOPPED);
            assertThat(f.tasks.findTaskExecution(activeRunId, t2.id()).orElseThrow().status())
                    .isEqualTo(TaskStatus.PENDING);
            assertThat(f.runs.findById(activeRunId).orElseThrow().leaseOwner()).isEmpty();
            assertThat(events).anyMatch(e -> e.type() == ExecutionEventType.RUN_STOPPED);
        }

        // Terminal STOPPED run cannot be resumed
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(activeRunId, workflow, graph, tempDir, "owner-2")))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("terminal");

        // Offline stop transitions PAUSED checkpoint directly to STOPPED
        RunId pausedRunId = new RunId("run-offline-stop");
        f.runs.save(new RunRepository.RunRecord(
                pausedRunId, "flowpilot", workflow.workflowId(), ExecutionMode.AUTOMATIC, "PAUSED",
                Optional.of(t2.id()), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                pausedRunId, t1.id(), t1.phase(), TaskStatus.COMPLETED, 1, 0, Optional.empty(), T0));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                pausedRunId, t2.id(), t2.phase(), TaskStatus.PAUSED, 0, 0, Optional.empty(), T0));

        assertThat(engine.stop(pausedRunId)).isTrue();
        assertThat(f.runs.findById(pausedRunId).orElseThrow().status()).isEqualTo("STOPPED");
        assertThat(f.tasks.findTaskExecution(pausedRunId, t2.id()).orElseThrow().status())
                .isEqualTo(TaskStatus.STOPPED);
        assertThat(engine.stop(pausedRunId)).isFalse();
        assertThat(engine.pause(new RunId("unknown-run"))).isFalse();
        assertThat(engine.stop(new RunId("unknown-run"))).isFalse();
    }

    @Test
    void enforcesLeaseProtectionAndForceClaimAndPausedForInterventionResume(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition manualOnceWf = new WorkflowDefinition(
                "wf-manual-once",
                "Manual Once",
                Optional.of("1.0"),
                Optional.empty(),
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.MANUAL, Optional.of(ExecutionMode.MANUAL),
                        true, true, false, false, 0, Optional.empty(), true, Optional.empty(), Optional.empty()),
                new RetryPolicy(0, BackoffStrategy.NONE, 0, 1.0, false, false, List.of()),
                new TimeoutPolicy(30, 30, Optional.empty(), 0, TimeoutAction.PAUSE_FOR_INTERVENTION),
                new TaskDependenciesPolicy("tasks", List.of(), List.of(), true, true, true),
                new CompletionConditions(true, true, true, true),
                new FailureHandlingPolicy(
                        Optional.of("PAUSE_FOR_INTERVENTION"), Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty(), true)
        );
        TaskDefinition t1 = new TaskDefinition(
                new TaskId("TASK-001"), "Task 1", "PHASE-01", Priority.HIGH,
                List.of(), ExecutionMode.MANUAL, 0, 30,
                "Obj", List.of("README.md"), List.of("Crit"), List.of("mvn test"), Map.of());
        TaskGraph graph = TaskGraph.of(List.of(t1));
        RunId runId = new RunId("run-intervention-resume");

        AtomicInteger approvalCalls = new AtomicInteger();
        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                defaultPromptAssembler(),
                req -> new AgentDispatchResult("mock",
                        completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero()))),
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok")))),
                req -> approvalCalls.incrementAndGet() == 1
                        ? ApprovalDecision.reject("operator", "Need fix first", T0)
                        : ApprovalDecision.approve("operator", "Fixed now", T0),
                f.clock
        );

        WorkflowRunResult first = engine.execute(
                WorkflowRunRequest.of(manualOnceWf, graph, tempDir, "flowpilot", "owner-1").withRunId(runId));
        assertThat(first.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().status())
                .isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);

        // Active unexpired lease protects run even when forceClaim=true
        assertThat(f.leaseService.acquireLease(runId, "other-holder", java.time.Duration.ofMinutes(5))).isTrue();
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(runId, manualOnceWf, graph, tempDir, "owner-2")))
                .isInstanceOf(LeaseConflictException.class);
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(runId, manualOnceWf, graph, tempDir, "owner-2").withForceClaim(true)))
                .isInstanceOf(LeaseConflictException.class);

        f.leaseService.releaseLease(runId, "other-holder");
        WorkflowRunResult second = engine.resume(
                WorkflowResumeRequest.of(runId, manualOnceWf, graph, tempDir, "owner-2"));
        assertThat(second.finalStatus()).isEqualTo("COMPLETED");
        assertThat(second.completedCount()).isEqualTo(1);

        // Stale lease with NULL expiry rejects normal resume (forceClaim=false) but recovers with forceClaim=true
        RunId staleRun = new RunId("run-stale-lease");
        f.runs.save(new RunRepository.RunRecord(
                staleRun, "flowpilot", manualOnceWf.workflowId(), ExecutionMode.MANUAL, "PAUSED_FOR_INTERVENTION",
                Optional.of(t1.id()), Optional.of("stale-owner"), Optional.empty(), T0, T0, Optional.empty()));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                staleRun, t1.id(), t1.phase(), TaskStatus.PAUSED_FOR_INTERVENTION, 0, 0, Optional.empty(), T0));
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(staleRun, manualOnceWf, graph, tempDir, "owner-2")))
                .isInstanceOf(LeaseConflictException.class);

        WorkflowRunResult recoveredStale = engine.resume(
                WorkflowResumeRequest.of(staleRun, manualOnceWf, graph, tempDir, "owner-2")
                        .withForceClaim(true));
        assertThat(recoveredStale.finalStatus()).isEqualTo("COMPLETED");
        assertThat(recoveredStale.completedCount()).isEqualTo(1);

        // Completed run or unknown run cannot be resumed
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(runId, manualOnceWf, graph, tempDir, "owner-3")))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> engine.resume(
                WorkflowResumeRequest.of(new RunId("missing-run"), manualOnceWf, graph, tempDir, "owner-3")))
                .isInstanceOf(ConfigurationException.class);
    }
}
