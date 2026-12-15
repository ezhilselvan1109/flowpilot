package dev.flowpilot.engine.workflow;

import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.automaticWorkflow;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.completedHandle;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.defaultPromptAssembler;
import static dev.flowpilot.engine.workflow.WorkflowEngineLoopTest.verifier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ApprovalManagerTest {

    private static final Instant T0 = Instant.parse("2026-12-14T12:00:00Z");

    @Test
    void enforcesManualAutomaticHybridAndRespectModePolicyMatrix(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        ApprovalManager manager = new ApprovalManager(
                f.tasks, f.audits, req -> ApprovalDecision.approve("maintainer", "ok", T0), f.clock);

        TaskDefinition autoLowP1 = task("TASK-001", "PHASE-01", Priority.LOW, ExecutionMode.AUTOMATIC, List.of());
        TaskDefinition autoCriticalP1 = task("TASK-002", "PHASE-01", Priority.CRITICAL, ExecutionMode.AUTOMATIC, List.of());
        TaskDefinition autoMediumP4 = task("TASK-003", "PHASE-04", Priority.MEDIUM, ExecutionMode.AUTOMATIC, List.of());
        TaskDefinition manualMediumP1 = task("TASK-004", "PHASE-01", Priority.MEDIUM, ExecutionMode.MANUAL, List.of());

        WorkflowDefinition manualWf = workflowWithPolicy(
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.MANUAL, Optional.of(ExecutionMode.MANUAL), true, true, true, false,
                        0, Optional.empty(), true, Optional.empty(), Optional.empty()));
        assertThat(manager.requiresHumanApproval(autoLowP1, manualWf)).isTrue();

        WorkflowDefinition autoWf = automaticWorkflow();
        assertThat(manager.requiresHumanApproval(manualMediumP1, autoWf)).isFalse();

        WorkflowDefinition hybridWf = workflowWithPolicy(
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.HYBRID,
                        Optional.of(ExecutionMode.HYBRID),
                        false,
                        true,
                        true,
                        true,
                        0,
                        Optional.of("HYBRID_AUTO"),
                        true,
                        Optional.of(new ApprovalPolicy.AutoApproveCondition(
                                List.of(ExecutionMode.AUTOMATIC), List.of(Priority.CRITICAL))),
                        Optional.of(new ApprovalPolicy.RequireApprovalCondition(
                                List.of(ExecutionMode.MANUAL), List.of(Priority.CRITICAL), List.of("PHASE-04")))));

        // Low priority AUTOMATIC in PHASE-01 -> auto-approved
        assertThat(manager.requiresHumanApproval(autoLowP1, hybridWf)).isFalse();
        // CRITICAL priority -> matches priority_in / priority_not_in -> requires human approval
        assertThat(manager.requiresHumanApproval(autoCriticalP1, hybridWf)).isTrue();
        // PHASE-04 -> matches phase_in -> requires human approval
        assertThat(manager.requiresHumanApproval(autoMediumP4, hybridWf)).isTrue();
        // MANUAL task -> matches execution_mode_is -> requires human approval
        assertThat(manager.requiresHumanApproval(manualMediumP1, hybridWf)).isTrue();

        // Forced override turns AUTOMATIC task into MANUAL approval requirement under RESPECT_TASK_EXECUTION_MODE
        WorkflowDefinition forcedManual = workflowWithPolicy(
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", true,
                        Optional.of(ExecutionMode.MANUAL)),
                new ApprovalPolicy(
                        ApprovalMode.RESPECT_TASK_EXECUTION_MODE, Optional.of(ExecutionMode.HYBRID),
                        false, true, false, false, 0, Optional.empty(), true, Optional.empty(), Optional.empty()));
        assertThat(manager.requiresHumanApproval(autoLowP1, forcedManual)).isTrue();
    }

    @Test
    void manualModeSupportsApproveAndPromptModificationAndPersistsRecordsAndAudit(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition manualWf = workflowWithPolicy(
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.MANUAL, Optional.of(ExecutionMode.MANUAL),
                        true, true, true, false, 0, Optional.empty(), true, Optional.empty(), Optional.empty()));

        TaskDefinition t1 = task("TASK-001", "PHASE-01", Priority.HIGH, ExecutionMode.MANUAL, List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", Priority.HIGH, ExecutionMode.MANUAL, List.of("TASK-001"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2));

        List<ApprovalRequest> seenRequests = new ArrayList<>();
        List<String> dispatchedPrompts = new ArrayList<>();
        List<ExecutionEvent> events = new ArrayList<>();

        ApprovalChannel channel = req -> {
            seenRequests.add(req);
            if (req.task().id().equals(t1.id())) {
                return ApprovalDecision.approve("alice", "Looks good", T0);
            }
            return ApprovalDecision.modifyPrompt(
                    "bob",
                    "Edited prompt with strict instructions for TASK-002",
                    "Clarified scope",
                    T0);
        };

        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                defaultPromptAssembler(),
                req -> {
                    dispatchedPrompts.add(req.prompt().content());
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok")))),
                channel,
                f.clock
        );

        RunId runId = new RunId("run-manual-approve-modify");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(manualWf, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId)
                        .withListeners(List.of(events::add)));

        assertThat(result.finalStatus()).isEqualTo("COMPLETED");
        assertThat(result.completedCount()).isEqualTo(2);
        assertThat(seenRequests).hasSize(2);
        assertThat(seenRequests.get(0).showRenderedPromptPreview()).isTrue();
        assertThat(seenRequests.get(1).allowPromptEditing()).isTrue();
        assertThat(dispatchedPrompts).containsExactly(
                "Execute Task TASK-001",
                "Edited prompt with strict instructions for TASK-002");

        // Verify persisted approval records and modified SHA-256 prompt hash on attempt
        List<TaskExecutionRepository.ApprovalRecord> approvals = f.tasks.findApprovalsByRun(runId);
        assertThat(approvals).hasSize(2);
        assertThat(approvals.get(0).decision()).isEqualTo("APPROVED");
        assertThat(approvals.get(0).decidedBy()).isEqualTo("alice");
        assertThat(approvals.get(1).decision()).isEqualTo("MODIFIED_AND_APPROVED");
        assertThat(approvals.get(1).decidedBy()).isEqualTo("bob");

        TaskExecutionRepository.AttemptRecord t2Attempt = f.tasks.findAttempts(runId, t2.id()).getFirst();
        assertThat(t2Attempt.promptHash()).isNotEqualTo("sha256-TASK-002-1");
        assertThat(t2Attempt.promptHash()).hasSize(64);

        assertThat(events).anyMatch(e -> e.type() == ExecutionEventType.APPROVAL_REQUESTED);
        assertThat(events).anyMatch(e -> e.type() == ExecutionEventType.APPROVAL_DECIDED);
        List<AuditEventRepository.AuditEventRecord> auditEvents = f.audits.findByRunIdAndTaskId(runId, t2.id());
        assertThat(auditEvents).anyMatch(a -> "APPROVAL_DECIDED".equals(a.eventType()));
    }

    @Test
    void manualRejectionPausesForInterventionPreventsDispatchAndReleasesLease(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition manualWf = workflowWithPolicy(
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.MANUAL, Optional.of(ExecutionMode.MANUAL),
                        true, true, false, false, 0, Optional.empty(), true, Optional.empty(), Optional.empty()));

        TaskDefinition t1 = task("TASK-001", "PHASE-01", Priority.HIGH, ExecutionMode.MANUAL, List.of());
        TaskDefinition t2 = task("TASK-002", "PHASE-01", Priority.HIGH, ExecutionMode.MANUAL, List.of("TASK-001"));
        TaskGraph graph = TaskGraph.of(List.of(t1, t2));

        AtomicInteger dispatchCount = new AtomicInteger();
        DefaultWorkflowEngine engine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                defaultPromptAssembler(),
                req -> {
                    dispatchCount.incrementAndGet();
                    return new AgentDispatchResult("mock",
                            completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero())));
                },
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok")))),
                req -> ApprovalDecision.reject("reviewer", "Blocked: ghp_secretToken1234567890abcdef in prompt", T0),
                f.clock
        );

        RunId runId = new RunId("run-manual-reject");
        WorkflowRunResult result = engine.execute(
                WorkflowRunRequest.of(manualWf, graph, tempDir, "flowpilot", "owner-1")
                        .withRunId(runId));

        assertThat(result.finalStatus()).isEqualTo("PAUSED_FOR_INTERVENTION");
        assertThat(result.haltedTaskId()).contains(t1.id());
        assertThat(dispatchCount.get()).isZero();
        assertThat(f.tasks.findTaskExecution(runId, t1.id()).orElseThrow().status())
                .isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);
        assertThat(f.tasks.findTaskExecution(runId, t2.id()).orElseThrow().status())
                .isEqualTo(TaskStatus.PENDING);

        TaskExecutionRepository.ApprovalRecord approval = f.tasks.findApprovalsByRun(runId).getFirst();
        assertThat(approval.decision()).isEqualTo("REJECTED");
        assertThat(approval.comment()).isPresent();
        assertThat(approval.comment().get()).doesNotContain("ghp_secretToken1234567890abcdef");
        assertThat(f.runs.findById(runId).orElseThrow().leaseOwner()).isEmpty();
    }

    @Test
    void rejectsPromptModificationWhenPolicyDisallowsEditingAndRecordsAutoApprovals(@TempDir Path tempDir) {
        WorkflowEngineLoopTest.EngineFixture f = WorkflowEngineLoopTest.EngineFixture.create(tempDir);
        WorkflowDefinition autoWf = automaticWorkflow();
        TaskDefinition t1 = task("TASK-001", "PHASE-01", Priority.LOW, ExecutionMode.AUTOMATIC, List.of());

        AtomicBoolean channelInvoked = new AtomicBoolean();
        DefaultWorkflowEngine autoEngine = new DefaultWorkflowEngine(
                f.runs,
                f.tasks,
                f.audits,
                f.stateManager,
                f.leaseService,
                defaultPromptAssembler(),
                req -> new AgentDispatchResult("mock",
                        completedHandle(req.taskId(), new AgentOutcome.Success("ok", "ok", TokenUsage.zero()))),
                List.of(verifier("ok", (task, root) -> List.of(CheckResult.pass("ok", "ok")))),
                req -> {
                    channelInvoked.set(true);
                    return ApprovalDecision.approve("never-called", "no", T0);
                },
                f.clock
        );

        RunId autoRun = new RunId("run-auto-audit");
        WorkflowRunResult autoResult = autoEngine.execute(
                WorkflowRunRequest.of(autoWf, TaskGraph.of(List.of(t1)), tempDir, "flowpilot", "owner-1")
                        .withRunId(autoRun));

        assertThat(autoResult.finalStatus()).isEqualTo("COMPLETED");
        assertThat(channelInvoked.get()).isFalse();
        assertThat(f.tasks.findApprovalsByRun(autoRun)).singleElement().satisfies(rec -> {
            assertThat(rec.decision()).isEqualTo("AUTO");
            assertThat(rec.decidedBy()).isEqualTo("workflow-policy");
        });
        assertThat(f.audits.findByRunIdAndTaskId(autoRun, t1.id()))
                .anyMatch(a -> "APPROVAL_DECIDED".equals(a.eventType()));

        // Verify allow_prompt_editing = false rejects MODIFY_PROMPT
        WorkflowDefinition lockedEditWf = workflowWithPolicy(
                new ExecutionStrategy("SEQUENTIAL_DAG", 1, true, "PHASE_ASC_THEN_TASK_ID_ASC", false, Optional.empty()),
                new ApprovalPolicy(
                        ApprovalMode.MANUAL, Optional.of(ExecutionMode.MANUAL),
                        true, true, false, false, 0, Optional.empty(), true, Optional.empty(), Optional.empty()));
        ApprovalManager lockedManager = new ApprovalManager(
                f.tasks,
                f.audits,
                req -> ApprovalDecision.modifyPrompt("attacker", "Tampered", "sneaky", T0),
                f.clock);
        RunId lockedRun = new RunId("run-locked-edit");
        f.runs.save(new dev.flowpilot.domain.spi.RunRepository.RunRecord(
                lockedRun, "flowpilot", lockedEditWf.workflowId(), ExecutionMode.MANUAL, "RUNNING",
                Optional.of(t1.id()), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
        f.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                lockedRun, t1.id(), t1.phase(), TaskStatus.WAITING_FOR_APPROVAL, 0, 0, Optional.empty(), T0));
        assertThatThrownBy(() -> lockedManager.resolveApproval(
                lockedRun,
                lockedEditWf,
                t1,
                defaultPromptAssembler().assemble(t1, new PromptAssemblyContext(lockedRun, 1, Optional.empty(), Optional.empty())),
                null))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("allow_prompt_editing=false");
        assertThat(f.tasks.findApprovalsByRun(lockedRun)).singleElement()
                .satisfies(rec -> assertThat(rec.decision()).isEqualTo("REJECTED"));
    }

    private static TaskDefinition task(
            String id, String phase, Priority priority, ExecutionMode mode, List<String> deps) {
        return new TaskDefinition(
                new TaskId(id),
                "Task " + id,
                phase,
                priority,
                deps.stream().map(TaskId::new).toList(),
                mode,
                0,
                30,
                "Objective for " + id,
                List.of("README.md"),
                List.of("Criterion"),
                List.of("mvn test"),
                Map.of()
        );
    }

    private static WorkflowDefinition workflowWithPolicy(
            ExecutionStrategy strategy, ApprovalPolicy approvalPolicy) {
        return new WorkflowDefinition(
                "wf-approval",
                "Approval Workflow",
                Optional.of("1.0"),
                Optional.empty(),
                strategy,
                approvalPolicy,
                new RetryPolicy(0, BackoffStrategy.NONE, 0, 1.0, false, false, List.of()),
                new TimeoutPolicy(30, 30, Optional.empty(), 0, TimeoutAction.PAUSE_FOR_INTERVENTION),
                new TaskDependenciesPolicy("tasks", List.of(), List.of(), true, true, true),
                new CompletionConditions(true, true, true, true),
                new FailureHandlingPolicy(
                        Optional.of("PAUSE_FOR_INTERVENTION"),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        true
                )
        );
    }
}
