package dev.flowpilot.persistence.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExecutionStateManagerTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:15:00Z");

    @Test
    void transitionValidatorShouldEnforceCompleteDoc302MatrixExhaustively() {
        TaskStateMachineValidator validator = new TaskStateMachineValidator();

        Map<TaskStatus, Set<TaskStatus>> expectedAllowed = new EnumMap<>(TaskStatus.class);
        expectedAllowed.put(TaskStatus.PENDING, EnumSet.of(TaskStatus.READY, TaskStatus.SKIPPED));
        expectedAllowed.put(TaskStatus.READY, EnumSet.of(
                TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.SUBMITTED, TaskStatus.PAUSED));
        expectedAllowed.put(TaskStatus.WAITING_FOR_APPROVAL, EnumSet.of(
                TaskStatus.SUBMITTED, TaskStatus.PAUSED_FOR_INTERVENTION, TaskStatus.STOPPED));
        expectedAllowed.put(TaskStatus.SUBMITTED, EnumSet.of(TaskStatus.RUNNING, TaskStatus.FAILED));
        expectedAllowed.put(TaskStatus.RUNNING, EnumSet.of(
                TaskStatus.VERIFYING, TaskStatus.FAILED, TaskStatus.STOPPED));
        expectedAllowed.put(TaskStatus.VERIFYING, EnumSet.of(TaskStatus.COMPLETED, TaskStatus.FAILED));
        expectedAllowed.put(TaskStatus.COMPLETED, EnumSet.noneOf(TaskStatus.class));
        expectedAllowed.put(TaskStatus.FAILED, EnumSet.of(
                TaskStatus.RETRYING, TaskStatus.PAUSED_FOR_INTERVENTION));
        expectedAllowed.put(TaskStatus.RETRYING, EnumSet.of(TaskStatus.RUNNING));
        expectedAllowed.put(TaskStatus.PAUSED_FOR_INTERVENTION, EnumSet.of(TaskStatus.READY, TaskStatus.STOPPED));
        expectedAllowed.put(TaskStatus.PAUSED, EnumSet.of(TaskStatus.READY, TaskStatus.STOPPED));
        expectedAllowed.put(TaskStatus.STOPPED, EnumSet.noneOf(TaskStatus.class));
        expectedAllowed.put(TaskStatus.SKIPPED, EnumSet.noneOf(TaskStatus.class));

        for (TaskStatus from : TaskStatus.values()) {
            Set<TaskStatus> allowedForFrom = expectedAllowed.get(from);
            assertThat(validator.allowedTargets(from)).isEqualTo(allowedForFrom);
            for (TaskStatus to : TaskStatus.values()) {
                if (allowedForFrom.contains(to)) {
                    assertThat(validator.isAllowed(from, to)).isTrue();
                    assertThatCode(() -> validator.validateTransition(from, to)).doesNotThrowAnyException();
                } else {
                    assertThat(validator.isAllowed(from, to)).isFalse();
                    assertThatThrownBy(() -> validator.validateTransition(from, to))
                            .isInstanceOf(IllegalStateTransitionException.class)
                            .satisfies(ex -> {
                                IllegalStateTransitionException illegal = (IllegalStateTransitionException) ex;
                                assertThat(illegal.getFromStatus()).isEqualTo(from);
                                assertThat(illegal.getToStatus()).isEqualTo(to);
                            });
                }
            }
        }

        // Explicit rejection checks for critical forbidden transitions and terminal states
        assertThatThrownBy(() -> validator.validateTransition(TaskStatus.RUNNING, TaskStatus.COMPLETED))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("VERIFYING");
        assertThatThrownBy(() -> validator.validateTransition(TaskStatus.PENDING, TaskStatus.SUBMITTED))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("READY");
        assertThatThrownBy(() -> validator.validateTransition(TaskStatus.COMPLETED, TaskStatus.READY))
                .isInstanceOf(IllegalStateTransitionException.class)
                .hasMessageContaining("terminal");
        assertThatThrownBy(() -> validator.validateTransition(null, TaskStatus.READY))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> validator.validateTransition(TaskStatus.PENDING, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void transitionTaskShouldPersistStateAndChronologicalAuditEventsAndRejectForbiddenTransitions(
            @TempDir Path tempDir) {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        RunId runId = new RunId("run-state-01");
        TaskId taskId = new TaskId("TASK-023");
        seedRunAndTask(fixture, runId, taskId, "PHASE-02", TaskStatus.PENDING, T0);

        // Blank reason and forbidden transition leave DB state and audit log untouched
        assertThatThrownBy(() -> fixture.manager.transitionTask(runId, taskId, TaskStatus.READY, "  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.manager.transitionTask(
                runId, taskId, TaskStatus.SUBMITTED, "Skip READY attempt", T0.plusSeconds(1)))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThat(fixture.tasks.findTaskExecution(runId, taskId)).get()
                .extracting(TaskExecutionRepository.TaskRecord::status)
                .isEqualTo(TaskStatus.PENDING);
        assertThat(fixture.audits.findByRunIdAndTaskId(runId, taskId)).isEmpty();

        // Legal full lifecycle chain: PENDING -> READY -> SUBMITTED -> RUNNING -> VERIFYING -> COMPLETED
        Instant t1 = T0.plusSeconds(1);
        Instant t2 = T0.plusSeconds(2);
        Instant t3 = T0.plusSeconds(3);
        Instant t4 = T0.plusSeconds(4);
        Instant t5 = T0.plusSeconds(5);

        fixture.manager.transitionTask(runId, taskId, TaskStatus.READY, "Dependencies completed", t1);
        fixture.manager.transitionTask(runId, taskId, TaskStatus.SUBMITTED, "Auto-approved", t2);
        fixture.manager.transitionTask(runId, taskId, TaskStatus.RUNNING, "Adapter accepted", t3);

        // RUNNING -> COMPLETED must fail cleanly before VERIFYING
        assertThatThrownBy(() -> fixture.manager.transitionTask(
                runId, taskId, TaskStatus.COMPLETED, "Premature completion", t3.plusMillis(500)))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThat(fixture.tasks.findTaskExecution(runId, taskId)).get()
                .extracting(TaskExecutionRepository.TaskRecord::status)
                .isEqualTo(TaskStatus.RUNNING);

        fixture.manager.transitionTask(runId, taskId, TaskStatus.VERIFYING, "Agent finished", t4);
        TaskExecutionRepository.TaskRecord finalState = fixture.manager.transitionTask(
                runId, taskId, TaskStatus.COMPLETED, "Verification passed", t5);

        assertThat(finalState.status()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(finalState.updatedAt()).isEqualTo(t5);
        assertThat(fixture.tasks.findTaskExecution(runId, taskId)).contains(finalState);

        List<AuditEventRepository.AuditEventRecord> events = fixture.audits.findByRunIdAndTaskId(runId, taskId);
        assertThat(events).hasSize(5);
        assertThat(events)
                .extracting(AuditEventRepository.AuditEventRecord::eventType)
                .containsOnly(ExecutionStateManager.EVENT_TYPE_TRANSITION);
        assertThat(events.get(4).createdAt()).isEqualTo(t5);
        assertThat(events.get(4).payloadJson())
                .contains("\"runId\":\"run-state-01\"")
                .contains("\"taskId\":\"TASK-023\"")
                .contains("\"fromStatus\":\"VERIFYING\"")
                .contains("\"toStatus\":\"COMPLETED\"")
                .contains("\"reason\":\"Verification passed\"")
                .contains("\"timestamp\":\"" + t5 + "\"");
    }

    @Test
    void transitionTaskShouldRemainAtomicAcrossAuditFailureStateFailureNestedTxAndSharedConnection(
            @TempDir Path tempDir) {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        RunId runId = new RunId("run-atomic");
        TaskId taskId = new TaskId("TASK-023");
        seedRunAndTask(fixture, runId, taskId, "PHASE-02", TaskStatus.PENDING, T0);

        // 1. Audit failure rolls back state update and preserves original exception
        RuntimeException simulatedAuditFailure = new IllegalStateException("Audit disk full");
        AuditEventRepository failingAuditRepo = new AuditEventRepository() {
            @Override
            public void append(AuditEventRecord event) {
                throw simulatedAuditFailure;
            }

            @Override
            public List<AuditEventRecord> findByRunId(RunId r) {
                return fixture.audits.findByRunId(r);
            }

            @Override
            public List<AuditEventRecord> findByRunIdAndTaskId(RunId r, TaskId t) {
                return fixture.audits.findByRunIdAndTaskId(r, t);
            }
        };

        ExecutionStateManager auditFailureManager = new ExecutionStateManager(
                fixture.tx, fixture.tasks, failingAuditRepo);

        assertThatThrownBy(() -> auditFailureManager.transitionTask(
                runId, taskId, TaskStatus.READY, "Should roll back", T0.plusSeconds(1)))
                .isSameAs(simulatedAuditFailure);
        assertThat(fixture.tasks.findTaskExecution(runId, taskId)).get()
                .extracting(TaskExecutionRepository.TaskRecord::status)
                .isEqualTo(TaskStatus.PENDING);
        assertThat(fixture.audits.findByRunId(runId)).isEmpty();

        // 2. State update failure leaves zero audit events
        FlowpilotException stateFailure = new FlowpilotException("DB_WRITE_FAIL", "State save failed");
        TaskExecutionRepository failingSaveRepo = new TaskExecutionRepository() {
            @Override
            public void saveTaskExecution(TaskRecord taskExecution) {
                throw stateFailure;
            }

            @Override
            public Optional<TaskRecord> findTaskExecution(RunId r, TaskId t) {
                return fixture.tasks.findTaskExecution(r, t);
            }

            @Override
            public List<TaskRecord> findTaskExecutionsByRun(RunId r) {
                return fixture.tasks.findTaskExecutionsByRun(r);
            }

            @Override
            public void registerAttempt(AttemptRecord attempt) {
                fixture.tasks.registerAttempt(attempt);
            }

            @Override
            public void completeAttempt(String attemptId, dev.flowpilot.domain.model.AgentOutcome outcome,
                                        Instant finishedAt) {
                fixture.tasks.completeAttempt(attemptId, outcome, finishedAt);
            }

            @Override
            public List<AttemptRecord> findAttempts(RunId r, TaskId t) {
                return fixture.tasks.findAttempts(r, t);
            }

            @Override
            public void saveVerificationReport(String reportId, String attemptId,
                                               dev.flowpilot.domain.model.VerificationReport report) {
                fixture.tasks.saveVerificationReport(reportId, attemptId, report);
            }

            @Override
            public List<dev.flowpilot.domain.model.VerificationReport> findVerificationReports(RunId r, TaskId t) {
                return fixture.tasks.findVerificationReports(r, t);
            }

            @Override
            public void saveApprovalDecision(ApprovalRecord approval) {
                fixture.tasks.saveApprovalDecision(approval);
            }

            @Override
            public List<ApprovalRecord> findApprovalsByRun(RunId r) {
                return fixture.tasks.findApprovalsByRun(r);
            }
        };

        ExecutionStateManager stateFailureManager = new ExecutionStateManager(
                fixture.tx, failingSaveRepo, fixture.audits);
        assertThatThrownBy(() -> stateFailureManager.transitionTask(
                runId, taskId, TaskStatus.READY, "State fails", T0.plusSeconds(2)))
                .isSameAs(stateFailure);
        assertThat(fixture.audits.findByRunId(runId)).isEmpty();

        // 3. Nested transaction reuses exact bound Connection and rolls back only failed savepoint
        AtomicReference<Connection> outerConnectionRef = new AtomicReference<>();
        AtomicReference<Connection> innerAuditConnectionRef = new AtomicReference<>();
        AuditEventRepository connectionSpyAuditRepo = new AuditEventRepository() {
            @Override
            public void append(AuditEventRecord event) {
                innerAuditConnectionRef.set(fixture.tx.withConnection(conn -> conn));
                fixture.audits.append(event);
            }

            @Override
            public List<AuditEventRecord> findByRunId(RunId r) {
                return fixture.audits.findByRunId(r);
            }

            @Override
            public List<AuditEventRecord> findByRunIdAndTaskId(RunId r, TaskId t) {
                return fixture.audits.findByRunIdAndTaskId(r, t);
            }
        };
        ExecutionStateManager spyManager = new ExecutionStateManager(
                fixture.tx, fixture.tasks, connectionSpyAuditRepo);

        fixture.tx.inTransactionVoid(outerConn -> {
            outerConnectionRef.set(outerConn);
            spyManager.transitionTask(runId, taskId, TaskStatus.READY, "Outer transition", T0.plusSeconds(3));
            assertThatThrownBy(() -> spyManager.transitionTask(
                    runId, taskId, TaskStatus.COMPLETED, "Forbidden inner transition", T0.plusSeconds(4)))
                    .isInstanceOf(IllegalStateTransitionException.class);
        });

        assertThat(innerAuditConnectionRef.get()).isSameAs(outerConnectionRef.get());
        assertThat(fixture.tasks.findTaskExecution(runId, taskId)).get()
                .extracting(TaskExecutionRepository.TaskRecord::status)
                .isEqualTo(TaskStatus.READY);
        assertThat(fixture.audits.findByRunId(runId)).hasSize(1);
    }

    @Test
    void checkpointRecoveryShouldReconstructLatestStatesDeterministically(@TempDir Path tempDir) {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        RunId missingRun = new RunId("run-nonexistent");
        assertThat(fixture.manager.loadLatestCheckpoint(missingRun)).isEmpty();

        RunId emptyRun = new RunId("run-empty-tasks");
        fixture.runs.save(new RunRepository.RunRecord(
                emptyRun, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
        assertThat(fixture.manager.loadLatestCheckpoint(emptyRun)).isEmpty();

        RunId runId = new RunId("run-ckpt");
        TaskId t2 = new TaskId("TASK-022");
        TaskId t1 = new TaskId("TASK-021");
        fixture.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.of(t2), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
        fixture.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t2, "PHASE-02", TaskStatus.PENDING, 0, 2, Optional.empty(), T0));
        fixture.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t1, "PHASE-02", TaskStatus.PENDING, 0, 2, Optional.empty(), T0));

        fixture.manager.transitionTask(runId, t1, TaskStatus.READY, "Deps satisfied", T0.plusSeconds(1));
        fixture.manager.transitionTask(runId, t1, TaskStatus.SUBMITTED, "Submitted", T0.plusSeconds(2));
        fixture.manager.transitionTask(runId, t2, TaskStatus.READY, "T2 ready", T0.plusSeconds(5));

        ExecutionStateManager.WorkflowCheckpoint checkpoint =
                fixture.manager.loadLatestCheckpoint(runId).orElseThrow();

        assertThat(checkpoint.runId()).isEqualTo(runId);
        assertThat(checkpoint.checkpointedAt()).isEqualTo(T0.plusSeconds(5));
        assertThat(checkpoint.taskStates())
                .extracting(TaskExecutionRepository.TaskRecord::taskId)
                .containsExactly(t1, t2);
        assertThat(checkpoint.stateOf(t1)).get()
                .extracting(TaskExecutionRepository.TaskRecord::status)
                .isEqualTo(TaskStatus.SUBMITTED);
        assertThat(checkpoint.stateOf(t2)).get()
                .extracting(TaskExecutionRepository.TaskRecord::status)
                .isEqualTo(TaskStatus.READY);
        assertThat(checkpoint.stateOf(new TaskId("TASK-999"))).isEmpty();
        assertThatThrownBy(() -> checkpoint.taskStates().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void transitionAuditPayloadsShouldPreserveJsonValidityAfterSecretRedaction(@TempDir Path tempDir) {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        RunId runId = new RunId("run-redact");
        TaskId taskId = new TaskId("TASK-023");
        seedRunAndTask(fixture, runId, taskId, "PHASE-02", TaskStatus.PENDING, T0);

        String bearer = "eyJsynthetic.state.token999";
        String nestedPass = "synthetic\"StatePass\\1";
        String escapedReasonPass = nestedPass.replace("\\", "\\\\").replace("\"", "\\\"");
        String reasonWithSecrets = "Auth failed: Bearer " + bearer
                + " config={\"password\":\"" + escapedReasonPass
                + "\",\"api_key\":\"sk-syntheticStateKey123456\"}";

        fixture.manager.transitionTask(runId, taskId, TaskStatus.READY, reasonWithSecrets, T0.plusSeconds(1));

        List<AuditEventRepository.AuditEventRecord> events = fixture.audits.findByRunIdAndTaskId(runId, taskId);
        assertThat(events).singleElement().satisfies(event -> {
            String json = event.payloadJson();
            assertThat(json)
                    .withFailMessage("A synthetic secret leaked in state transition audit JSON")
                    .doesNotContain(bearer)
                    .doesNotContain("sk-syntheticStateKey123456")
                    .doesNotContain("StatePass");
            assertThat(json)
                    .contains("Bearer " + SecretRedactor.REDACTION_MARKER)
                    .contains(SecretRedactor.REDACTION_MARKER)
                    .contains("\"runId\":\"run-redact\"")
                    .contains("\"taskId\":\"TASK-023\"")
                    .contains("\"fromStatus\":\"PENDING\"")
                    .contains("\"toStatus\":\"READY\"");

            // Confirm nested JSON appended through repository also passes intact redaction
            String nestedJsonPayload = "{\"nested\":{\"password\":\"" + nestedPass.replace("\\", "\\\\").replace("\"", "\\\"")
                    + "\",\"header\":\"Bearer " + bearer + "\"}}";
            fixture.audits.append(AuditEventRepository.AuditEventRecord.of(
                    runId, Optional.of(taskId), "NESTED_CHECK", nestedJsonPayload, T0.plusSeconds(2)));
        });

        List<AuditEventRepository.AuditEventRecord> allEvents = fixture.audits.findByRunIdAndTaskId(runId, taskId);
        assertThat(allEvents).hasSize(2);
        String nestedStored = allEvents.get(1).payloadJson();
        assertThat(nestedStored)
                .doesNotContain(bearer)
                .doesNotContain("StatePass")
                .isEqualTo("{\"nested\":{\"password\":\"" + SecretRedactor.REDACTION_MARKER
                        + "\",\"header\":\"Bearer " + SecretRedactor.REDACTION_MARKER + "\"}}");
    }

    private static void seedRunAndTask(
            Fixture fixture,
            RunId runId,
            TaskId taskId,
            String phase,
            TaskStatus initialStatus,
            Instant timestamp
    ) {
        fixture.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.of(taskId), Optional.empty(), Optional.empty(), timestamp, timestamp, Optional.empty()));
        fixture.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, taskId, phase, initialStatus, 0, 2, Optional.empty(), timestamp));
    }

    private static Fixture createFixture(Path tempDir, Clock clock) {
        SqliteConnectionManager connectionManager = SqliteConnectionManager.forWorkspace(tempDir);
        new MigrationRunner(connectionManager).migrate();
        TransactionManager tx = new TransactionManager(connectionManager);
        SqliteRunRepository runs = new SqliteRunRepository(tx);
        SqliteTaskExecutionRepository tasks = new SqliteTaskExecutionRepository(tx);
        SqliteAuditEventRepository audits = new SqliteAuditEventRepository(tx, new SecretRedactor());
        ExecutionStateManager manager = new ExecutionStateManager(
                tx, tasks, audits, new TaskStateMachineValidator(), clock);
        return new Fixture(tx, runs, tasks, audits, manager);
    }

    private record Fixture(
            TransactionManager tx,
            RunRepository runs,
            TaskExecutionRepository tasks,
            AuditEventRepository audits,
            ExecutionStateManager manager
    ) {
    }
}
