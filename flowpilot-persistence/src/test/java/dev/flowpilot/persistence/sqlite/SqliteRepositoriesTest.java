package dev.flowpilot.persistence.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteRepositoriesTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00Z");

    @Test
    void runRepositoryShouldSaveQueryUpdateStatusAndEnforceLeaseLifecycle(@TempDir Path tempDir) {
        TestFixture fixture = createFixture(tempDir);
        RunId run1 = new RunId("run-001");
        RunId run2 = new RunId("run-002");

        RunRepository.RunRecord initial1 = new RunRepository.RunRecord(
                run1, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty());
        RunRepository.RunRecord initial2 = new RunRepository.RunRecord(
                run2, "flowpilot", "hybrid", ExecutionMode.HYBRID, "RUNNING",
                Optional.of(new TaskId("TASK-021")), Optional.empty(), Optional.empty(),
                T0.plusSeconds(10), T0.plusSeconds(10), Optional.empty());

        fixture.runs.save(initial1);
        fixture.runs.save(initial2);

        assertThat(fixture.runs.findById(run1)).contains(initial1);
        assertThat(fixture.runs.findById(new RunId("missing-run"))).isEmpty();
        assertThat(fixture.runs.findLatest()).map(RunRepository.RunRecord::runId).contains(run2);
        assertThat(fixture.runs.findAll())
                .extracting(RunRepository.RunRecord::runId)
                .containsExactly(run2, run1);

        fixture.runs.updateStatus(
                run1, "COMPLETED", Optional.empty(), T0.plusSeconds(20), Optional.of(T0.plusSeconds(20)));
        assertThat(fixture.runs.findLatest()).map(RunRepository.RunRecord::runId).contains(run1);
        assertThat(fixture.runs.findById(run1))
                .get()
                .satisfies(updated -> {
                    assertThat(updated.status()).isEqualTo("COMPLETED");
                    assertThat(updated.completedAt()).contains(T0.plusSeconds(20));
                });

        // Lease acquisition, active conflict, expiry recovery, release, and force-claim
        Instant leaseStart = T0.plusSeconds(30);
        Instant leaseExpiry = leaseStart.plusSeconds(60);
        assertThat(fixture.runs.tryAcquireLease(run2, "pid-A", leaseStart, leaseExpiry, false)).isTrue();
        assertThat(fixture.runs.tryAcquireLease(run2, "pid-A", leaseStart.plusSeconds(5), leaseExpiry.plusSeconds(5), false))
                .isTrue();
        assertThat(fixture.runs.tryAcquireLease(run2, "pid-B", leaseStart.plusSeconds(10), leaseExpiry.plusSeconds(20), false))
                .isFalse();

        // Expired lease is recoverable automatically without force-claim
        Instant afterExpiry = leaseExpiry.plusSeconds(10);
        assertThat(fixture.runs.tryAcquireLease(run2, "pid-B", afterExpiry, afterExpiry.plusSeconds(60), false))
                .isTrue();
        assertThat(fixture.runs.findById(run2)).get()
                .extracting(RunRepository.RunRecord::leaseOwner)
                .isEqualTo(Optional.of("pid-B"));

        // Non-owner cannot release another process's active lease
        fixture.runs.releaseLease(run2, "pid-A");
        assertThat(fixture.runs.findById(run2)).get()
                .extracting(RunRepository.RunRecord::leaseOwner)
                .isEqualTo(Optional.of("pid-B"));

        // Force-claim NEVER steals an unexpired active lease held by pid-B
        Instant stealAttempt = afterExpiry.plusSeconds(5);
        assertThat(fixture.runs.tryAcquireLease(run2, "pid-C", stealAttempt, stealAttempt.plusSeconds(90), true))
                .isFalse();
        assertThat(fixture.runs.findById(run2)).get()
                .satisfies(active -> {
                    assertThat(active.leaseOwner()).isEqualTo(Optional.of("pid-B"));
                    assertThat(active.leaseExpiresAt()).isEqualTo(Optional.of(afterExpiry.plusSeconds(60)));
                });

        fixture.runs.releaseLease(run2, "pid-B");
        assertThat(fixture.runs.findById(run2)).get()
                .satisfies(released -> {
                    assertThat(released.leaseOwner()).isEmpty();
                    assertThat(released.leaseExpiresAt()).isEmpty();
                });

        // Stale lease with NULL expiry is rejected by normal acquisition, recovered only via forceClaim=true
        RunId staleRun = new RunId("run-stale-repo");
        fixture.runs.save(new RunRepository.RunRecord(
                staleRun, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.empty(), Optional.of("crashed-pid"), Optional.empty(), T0, T0, Optional.empty()));
        assertThat(fixture.runs.tryAcquireLease(staleRun, "pid-C", stealAttempt, stealAttempt.plusSeconds(90), false))
                .isFalse();
        assertThat(fixture.runs.tryAcquireLease(staleRun, "pid-C", stealAttempt, stealAttempt.plusSeconds(90), true))
                .isTrue();
        assertThat(fixture.runs.findById(staleRun)).get()
                .satisfies(recovered -> {
                    assertThat(recovered.leaseOwner()).isEqualTo(Optional.of("pid-C"));
                    assertThat(recovered.leaseExpiresAt()).isEqualTo(Optional.of(stealAttempt.plusSeconds(90)));
                });
    }

    @Test
    void taskExecutionRepositoryShouldPersistTasksAttemptsOutcomesReportsApprovalsAndForeignKeys(
            @TempDir Path tempDir) {
        TestFixture fixture = createFixture(tempDir);
        RunId runId = new RunId("run-100");
        TaskId task1 = new TaskId("TASK-021");
        TaskId task2 = new TaskId("TASK-022");

        fixture.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.of(task1), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));

        // Save and upsert task_execution
        TaskExecutionRepository.TaskRecord initialTask = new TaskExecutionRepository.TaskRecord(
                runId, task1, "PHASE-02", TaskStatus.READY, 0, 2, Optional.empty(), T0);
        fixture.tasks.saveTaskExecution(initialTask);

        TaskExecutionRepository.TaskRecord updatedTask = new TaskExecutionRepository.TaskRecord(
                runId, task1, "PHASE-02", TaskStatus.COMPLETED, 1, 2, Optional.of("cleared"), T0.plusSeconds(5));
        fixture.tasks.saveTaskExecution(updatedTask);
        fixture.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, task2, "PHASE-02", TaskStatus.RUNNING, 1, 2, Optional.empty(), T0.plusSeconds(6)));

        assertThat(fixture.tasks.findTaskExecution(runId, task1)).contains(updatedTask);
        assertThat(fixture.tasks.findTaskExecutionsByRun(runId))
                .extracting(TaskExecutionRepository.TaskRecord::taskId)
                .containsExactly(task1, task2);

        // Register attempts, reject duplicate idempotency_key, and complete all 3 AgentOutcome variants
        TaskExecutionRepository.AttemptRecord a1 = new TaskExecutionRepository.AttemptRecord(
                "att-1", runId, task1, 1, "run-100:TASK-021:1", "mock",
                "hash-1", Optional.of("preview-1"), Optional.empty(), 0, T0.plusSeconds(1), Optional.empty());
        fixture.tasks.registerAttempt(a1);

        TaskExecutionRepository.AttemptRecord duplicateKeyAttempt = new TaskExecutionRepository.AttemptRecord(
                "att-1-dup", runId, task1, 1, "run-100:TASK-021:1", "mock",
                "hash-1", Optional.empty(), Optional.empty(), 0, T0.plusSeconds(2), Optional.empty());
        assertThatThrownBy(() -> fixture.tasks.registerAttempt(duplicateKeyAttempt))
                .isInstanceOf(DuplicateSubmissionException.class);

        TaskExecutionRepository.AttemptRecord a2 = new TaskExecutionRepository.AttemptRecord(
                "att-2", runId, task2, 1, "run-100:TASK-022:1", "agy-cli",
                "hash-2", Optional.empty(), Optional.empty(), 0, T0.plusSeconds(3), Optional.empty());
        TaskExecutionRepository.AttemptRecord a3 = new TaskExecutionRepository.AttemptRecord(
                "att-3", runId, task2, 2, "run-100:TASK-022:2", "agy-cli",
                "hash-3", Optional.empty(), Optional.empty(), 0, T0.plusSeconds(4), Optional.empty());
        fixture.tasks.registerAttempt(a2);
        fixture.tasks.registerAttempt(a3);

        fixture.tasks.completeAttempt("att-1",
                new AgentOutcome.Success("Done", "raw", new TokenUsage(120, 80)),
                T0.plusSeconds(10));
        fixture.tasks.completeAttempt("att-2",
                new AgentOutcome.Failure("TIMEOUT", "Timed out", true),
                T0.plusSeconds(11));
        fixture.tasks.completeAttempt("att-3",
                new AgentOutcome.Cancelled("Stopped by operator"),
                T0.plusSeconds(12));

        assertThat(fixture.tasks.findAttempts(runId, task1))
                .singleElement()
                .satisfies(completed -> {
                    assertThat(completed.agentStatus()).contains("SUCCESS");
                    assertThat(completed.tokenTotal()).isEqualTo(200);
                    assertThat(completed.finishedAt()).contains(T0.plusSeconds(10));
                });

        assertThat(fixture.tasks.findAttempts(runId, task2))
                .extracting(a -> a.agentStatus().orElseThrow())
                .containsExactly("FAILURE", "CANCELLED");

        // Save and reconstruct VerificationReport including escaped characters in details
        VerificationReport report = VerificationReport.fromChecks(
                task1,
                1,
                List.of(
                        new CheckResult("file-exists:pom.xml", true, "Found \"pom.xml\" at D:\\repo", 12L),
                        CheckResult.pass("mvn-test", "75 passed\nline 2")),
                T0.plusSeconds(15));
        fixture.tasks.saveVerificationReport("rep-1", "att-1", report);
        assertThat(fixture.tasks.findVerificationReports(runId, task1)).containsExactly(report);

        // Save and query ApprovalRecord
        TaskExecutionRepository.ApprovalRecord approval = new TaskExecutionRepository.ApprovalRecord(
                "app-1", runId, task1, "APPROVED", "maintainer", Optional.of("Verified clean"), T0.plusSeconds(16));
        fixture.tasks.saveApprovalDecision(approval);
        assertThat(fixture.tasks.findApprovalsByRun(runId)).containsExactly(approval);

        // Enforce SQLite foreign-key constraints
        TaskExecutionRepository.TaskRecord orphanTask = new TaskExecutionRepository.TaskRecord(
                new RunId("missing-run"), task1, "PHASE-02", TaskStatus.PENDING, 0, 2, Optional.empty(), T0);
        assertThatThrownBy(() -> fixture.tasks.saveTaskExecution(orphanTask))
                .isInstanceOf(FlowpilotException.class)
                .hasCauseInstanceOf(SQLException.class);
    }

    @Test
    void auditEventRepositoryShouldAppendInOrderAndRedactNestedJsonPayloadsWithoutCorruption(
            @TempDir Path tempDir) {
        TestFixture fixture = createFixture(tempDir);
        RunId runId = new RunId("run-audit");
        TaskId taskId = new TaskId("TASK-022");

        String googleSecret = "AIzaSySyntheticAuditKey1234567890";
        String openaiSecret = "sk-proj-syntheticAudit1234567890";
        String githubSecret = "ghp_SyntheticAuditPat1234567890";
        String bearerSecret = "eyJsynthetic.audit.jwt123";
        String quotedEscapePass = "escaped\"secret\\pass";

        String nestedPayload = "{"
                + "\"event\":\"AGENT_SUBMITTED\","
                + "\"nested\":{"
                + "\"password\":\"" + quotedEscapePass + "\","
                + "\"Client_Secret\":\"cliSecSynthetic1\","
                + "\"logs\":[\"header Bearer " + bearerSecret + "\",\"key=" + googleSecret + "\",\"pwd=rawSecret_9\"],"
                + "\"tokens\":{\"openai\":\"" + openaiSecret + "\",\"github\":\"" + githubSecret + "\"},"
                + "\"taskId\":\"TASK-022\","
                + "\"count\":3"
                + "}"
                + "}";

        fixture.audits.append(AuditEventRepository.AuditEventRecord.of(
                runId, Optional.empty(), "RUN_STARTED", "{\"mode\":\"AUTOMATIC\"}", T0));
        fixture.audits.append(AuditEventRepository.AuditEventRecord.of(
                runId, Optional.of(taskId), "AGENT_SUBMITTED", nestedPayload, T0.plusNanos(500)));

        List<AuditEventRepository.AuditEventRecord> allEvents = fixture.audits.findByRunId(runId);
        assertThat(allEvents).hasSize(2);
        assertThat(allEvents.get(0).eventId()).isPresent();
        assertThat(allEvents.get(1).eventId().orElseThrow())
                .isGreaterThan(allEvents.get(0).eventId().orElseThrow());
        assertThat(allEvents)
                .extracting(AuditEventRepository.AuditEventRecord::eventType)
                .containsExactly("RUN_STARTED", "AGENT_SUBMITTED");

        List<AuditEventRepository.AuditEventRecord> taskEvents = fixture.audits.findByRunIdAndTaskId(runId, taskId);
        assertThat(taskEvents).hasSize(1);
        String persistedJson = taskEvents.get(0).payloadJson();

        // Confirm valid JSON structure preserved after redaction and zero synthetic secrets remain
        for (String secret : List.of(googleSecret, openaiSecret, githubSecret, bearerSecret, quotedEscapePass,
                "cliSecSynthetic1", "rawSecret_9")) {
            assertThat(persistedJson)
                    .withFailMessage("A synthetic secret leaked in persisted audit payload")
                    .doesNotContain(secret);
        }
        assertThat(persistedJson)
                .contains("\"password\":\"" + SecretRedactor.REDACTION_MARKER + "\"")
                .contains("\"Client_Secret\":\"" + SecretRedactor.REDACTION_MARKER + "\"")
                .contains("Bearer " + SecretRedactor.REDACTION_MARKER)
                .contains("pwd=" + SecretRedactor.REDACTION_MARKER)
                .contains("\"taskId\":\"TASK-022\"")
                .contains("\"count\":3");

        // Ensure valid JSON round-trip parse does not throw
        String reSanitized = PersistenceJson.redactJsonPayload(persistedJson, new SecretRedactor());
        assertThat(reSanitized).isEqualTo(persistedJson);
    }

    @Test
    void transactionManagerShouldCommitRollBackPreserveExceptionsAndSupportNestedSavepoints(
            @TempDir Path tempDir) {
        TestFixture fixture = createFixture(tempDir);
        RunId runCommitted = new RunId("run-tx-commit");
        RunId runRolledBack = new RunId("run-tx-rollback");
        RunId runOuter = new RunId("run-tx-outer");
        RunId runInnerFail = new RunId("run-tx-inner-fail");

        // Top-level commit spans multiple repositories atomically
        fixture.tx.inTransactionVoid(ignored -> {
            fixture.runs.save(new RunRepository.RunRecord(
                    runCommitted, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                    Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
            fixture.audits.append(AuditEventRepository.AuditEventRecord.of(
                    runCommitted, Optional.empty(), "RUN_CREATED", "{\"ok\":true}", T0));
        });
        assertThat(fixture.runs.findById(runCommitted)).isPresent();
        assertThat(fixture.audits.findByRunId(runCommitted)).hasSize(1);

        // Failure rolls back entire top-level transaction and preserves original domain exception
        FlowpilotException expectedException = new FlowpilotException("SIMULATED_FAILURE", "Simulated atomic failure");
        assertThatThrownBy(() -> fixture.tx.inTransactionVoid(ignored -> {
            fixture.runs.save(new RunRepository.RunRecord(
                    runRolledBack, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                    Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
            throw expectedException;
        })).isSameAs(expectedException);
        assertThat(fixture.runs.findById(runRolledBack)).isEmpty();

        // Nested savepoint failure caught inside outer transaction rolls back ONLY inner insert
        fixture.tx.inTransactionVoid(ignored -> {
            fixture.runs.save(new RunRepository.RunRecord(
                    runOuter, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                    Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));

            try {
                fixture.tx.inTransactionVoid(nested -> {
                    fixture.runs.save(new RunRepository.RunRecord(
                            runInnerFail, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                            Optional.empty(), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
                    throw new IllegalStateException("Inner savepoint failure");
                });
            } catch (IllegalStateException expectedInner) {
                fixture.audits.append(AuditEventRepository.AuditEventRecord.of(
                        runOuter, Optional.empty(), "RECOVERED_INNER", "{\"status\":\"ok\"}", T0.plusSeconds(1)));
            }
        });

        assertThat(fixture.runs.findById(runOuter)).isPresent();
        assertThat(fixture.runs.findById(runInnerFail)).isEmpty();
        assertThat(fixture.audits.findByRunId(runOuter))
                .extracting(AuditEventRepository.AuditEventRecord::eventType)
                .containsExactly("RECOVERED_INNER");
    }

    private static TestFixture createFixture(Path tempDir) {
        SqliteConnectionManager connectionManager = SqliteConnectionManager.forWorkspace(tempDir);
        MigrationRunner migrationRunner = new MigrationRunner(connectionManager);
        migrationRunner.migrate();
        TransactionManager tx = new TransactionManager(connectionManager);
        return new TestFixture(
                tx,
                new SqliteRunRepository(tx),
                new SqliteTaskExecutionRepository(tx),
                new SqliteAuditEventRepository(tx, new SecretRedactor()));
    }

    private record TestFixture(
            TransactionManager tx,
            RunRepository runs,
            TaskExecutionRepository tasks,
            AuditEventRepository audits
    ) {
    }
}
