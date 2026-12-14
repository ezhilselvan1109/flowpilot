package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.exception.LeaseConflictException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.recovery.InterventionCoordinator;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import dev.flowpilot.persistence.state.LeaseAndIdempotencyService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Reconstructs interrupted, paused, or failed workflow runs from durable SQLite checkpoints and
 * safely reconciles task states into resumable DOC-302 lifecycle states without re-executing
 * completed work or duplicating attempt submissions (DOC-205, DOC-302, DOC-303, TASK-045).
 */
public class CheckpointRecoveryService {

    private final RunRepository runRepository;
    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final ExecutionStateManager stateManager;
    private final LeaseAndIdempotencyService leaseService;
    private final InterventionCoordinator interventionCoordinator;
    private final Clock clock;

    public CheckpointRecoveryService(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            Clock clock
    ) {
        this(
                runRepository,
                taskExecutionRepository,
                auditEventRepository,
                stateManager,
                leaseService,
                new InterventionCoordinator(taskExecutionRepository, auditEventRepository, stateManager, clock),
                clock
        );
    }

    public CheckpointRecoveryService(
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService,
            InterventionCoordinator interventionCoordinator,
            Clock clock
    ) {
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository must not be null");
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.stateManager = Objects.requireNonNull(stateManager, "stateManager must not be null");
        this.leaseService = Objects.requireNonNull(leaseService, "leaseService must not be null");
        this.interventionCoordinator = Objects.requireNonNull(
                interventionCoordinator, "interventionCoordinator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Reconstructed checkpoint state ready for resumed execution inside {@link WorkflowEngine}.
     */
    public record RecoveryPlan(
            RunRepository.RunRecord runRecord,
            List<TaskDefinition> orderedTasks,
            Map<TaskId, TaskStatus> taskStatuses
    ) {
    }

    /**
     * Loads and validates the persisted run, acquires the run lease (honoring {@code forceClaim}),
     * reconciles any crashed/interrupted/paused task states along legal DOC-302 transitions, and
     * returns the reconstructed {@link RecoveryPlan}.
     *
     * @throws LeaseConflictException if lease acquisition fails; caller only releases lease once this returns
     */
    public RecoveryPlan acquireLeaseAndRecover(
            WorkflowResumeRequest request,
            List<TaskDefinition> orderedTasks
    ) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(orderedTasks, "orderedTasks must not be null");

        RunId runId = request.runId();
        RunRepository.RunRecord run = runRepository.findById(runId)
                .orElseThrow(() -> new ConfigurationException("Run not found for resume: " + runId.value()));

        if ("COMPLETED".equals(run.status()) || "STOPPED".equals(run.status())) {
            throw new IllegalStateTransitionException(
                    TaskStatus.STOPPED,
                    TaskStatus.READY,
                    "Cannot resume terminal workflow run " + runId.value() + " with status " + run.status());
        }

        boolean acquired = leaseService.acquireLease(
                runId, request.ownerId(), request.leaseTtl(), request.forceClaim());
        if (!acquired) {
            throw new LeaseConflictException(
                    "Cannot resume run " + runId.value()
                            + ": active lease held by another owner and forceClaim=" + request.forceClaim());
        }

        try {
            return reconstructCheckpoint(run, request, orderedTasks);
        } catch (RuntimeException ex) {
            try {
                leaseService.releaseLease(runId, request.ownerId());
            } catch (RuntimeException releaseFailure) {
                ex.addSuppressed(releaseFailure);
            }
            throw ex;
        }
    }

    private RecoveryPlan reconstructCheckpoint(
            RunRepository.RunRecord run,
            WorkflowResumeRequest request,
            List<TaskDefinition> orderedTasks
    ) {
        WorkflowDefinition workflow = request.workflow();
        RunId runId = run.runId();
        Instant now = clock.instant();
        Optional<ExecutionStateManager.WorkflowCheckpoint> checkpointOpt = stateManager.loadLatestCheckpoint(runId);

        Map<TaskId, TaskStatus> recoveredStatuses = new LinkedHashMap<>(orderedTasks.size() * 2);

        for (TaskDefinition task : orderedTasks) {
            Optional<TaskExecutionRepository.TaskRecord> savedOpt =
                    checkpointOpt.flatMap(cp -> cp.stateOf(task.id()));
            if (savedOpt.isEmpty()) {
                int effectiveMaxRetries = Math.min(task.maxRetries(), workflow.retryPolicy().maxRetries());
                taskExecutionRepository.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                        runId,
                        task.id(),
                        task.phase(),
                        TaskStatus.PENDING,
                        0,
                        effectiveMaxRetries,
                        Optional.empty(),
                        now
                ));
                recoveredStatuses.put(task.id(), TaskStatus.PENDING);
                continue;
            }

            TaskExecutionRepository.TaskRecord saved = savedOpt.get();
            TaskStatus reconciled;
            if (saved.status() == TaskStatus.PAUSED_FOR_INTERVENTION) {
                int baseMaxRetries = Math.min(task.maxRetries(), workflow.retryPolicy().maxRetries());
                interventionCoordinator.prepareForRemediationResume(
                        runId,
                        task.id(),
                        request.resetRetries(),
                        baseMaxRetries,
                        request.remediationNote().orElse(""));
                reconciled = TaskStatus.READY;
            } else {
                reconciled = reconcileTaskStatus(runId, task.id(), saved.status(), now);
            }
            recoveredStatuses.put(task.id(), reconciled);
        }

        auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                runId,
                Optional.empty(),
                "CHECKPOINT_RECOVERED",
                "{\"message\":\"Recovered checkpoint from run status " + run.status() + "\"}",
                now
        ));

        return new RecoveryPlan(run, List.copyOf(orderedTasks), recoveredStatuses);
    }

    private TaskStatus reconcileTaskStatus(
            RunId runId, TaskId taskId, TaskStatus status, Instant now) {
        return switch (status) {
            case COMPLETED, SKIPPED, PENDING, READY -> status;
            case STOPPED -> throw new IllegalStateTransitionException(
                    TaskStatus.STOPPED,
                    TaskStatus.READY,
                    "Task " + taskId.value() + " is in terminal STOPPED state and cannot resume");
            case PAUSED -> {
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Resumed from PAUSED checkpoint", now);
                yield TaskStatus.READY;
            }
            case PAUSED_FOR_INTERVENTION -> {
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Resumed after intervention pause", now);
                yield TaskStatus.READY;
            }
            case WAITING_FOR_APPROVAL -> {
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION,
                        "Recovered interrupted approval wait", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Re-queued approval wait for resume", now);
                yield TaskStatus.READY;
            }
            case SUBMITTED -> {
                closeOpenAttemptsSafely(runId, taskId, "Interrupted in SUBMITTED state before crash", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.FAILED, "Recovered interrupted SUBMITTED state", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION,
                        "Escalated interrupted SUBMITTED state for resume", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Ready for fresh attempt after recovery", now);
                yield TaskStatus.READY;
            }
            case RUNNING -> {
                closeOpenAttemptsSafely(runId, taskId, "Interrupted in RUNNING state before crash", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.FAILED, "Recovered stale RUNNING task after crash", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION,
                        "Stale RUNNING task transitioned to intervention for safe resume", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Ready for fresh attempt after crash recovery", now);
                yield TaskStatus.READY;
            }
            case VERIFYING -> {
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.FAILED, "Recovered interrupted VERIFYING task", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION,
                        "Interrupted verification prepared for resume", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Ready for fresh attempt after verification crash", now);
                yield TaskStatus.READY;
            }
            case FAILED -> {
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION,
                        "Prepared failed task for resumed retry", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Re-queued failed task on resume", now);
                yield TaskStatus.READY;
            }
            case RETRYING -> {
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.RUNNING, "Closing interrupted retry transition", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.FAILED, "Recovered interrupted RETRYING task", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.PAUSED_FOR_INTERVENTION,
                        "Prepared interrupted retry for resume", now);
                stateManager.transitionTask(
                        runId, taskId, TaskStatus.READY, "Ready for fresh attempt after retry crash", now);
                yield TaskStatus.READY;
            }
        };
    }

    private void closeOpenAttemptsSafely(RunId runId, TaskId taskId, String reason, Instant now) {
        List<TaskExecutionRepository.AttemptRecord> attempts = taskExecutionRepository.findAttempts(runId, taskId);
        for (TaskExecutionRepository.AttemptRecord attempt : attempts) {
            if (attempt.finishedAt().isEmpty()) {
                taskExecutionRepository.completeAttempt(
                        attempt.attemptId(),
                        new AgentOutcome.Cancelled(reason),
                        now);
            }
        }
    }
}
