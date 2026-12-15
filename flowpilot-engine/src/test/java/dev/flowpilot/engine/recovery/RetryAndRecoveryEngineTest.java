package dev.flowpilot.engine.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.workflow.BackoffStrategy;
import dev.flowpilot.engine.workflow.RetryPolicy;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import dev.flowpilot.persistence.state.TaskStateMachineValidator;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RetryAndRecoveryEngineTest {

    private static final Instant T0 = Instant.parse("2026-12-14T17:00:00Z");

    @Test
    void computesLinearAndExponentialBackoffWithMaximumDelayCap(@TempDir Path tempDir) {
        Fixture f = Fixture.create(tempDir, d -> { }, Duration.ofSeconds(30));

        RetryPolicy linearPolicy = new RetryPolicy(
                4, BackoffStrategy.LINEAR, 5, 1.0, true, false, List.of());
        assertThat(f.engine.computeCappedDelay(linearPolicy, 1)).isEqualTo(Duration.ofSeconds(5));
        assertThat(f.engine.computeCappedDelay(linearPolicy, 2)).isEqualTo(Duration.ofSeconds(10));
        assertThat(f.engine.computeCappedDelay(linearPolicy, 3)).isEqualTo(Duration.ofSeconds(15));

        RetryPolicy exponentialPolicy = new RetryPolicy(
                5, BackoffStrategy.EXPONENTIAL, 4, 2.0, true, false, List.of());
        assertThat(f.engine.computeCappedDelay(exponentialPolicy, 1)).isEqualTo(Duration.ofSeconds(4));
        assertThat(f.engine.computeCappedDelay(exponentialPolicy, 2)).isEqualTo(Duration.ofSeconds(8));
        assertThat(f.engine.computeCappedDelay(exponentialPolicy, 3)).isEqualTo(Duration.ofSeconds(16));
        // Capped at maxDelayCap (30s) rather than 32s or 64s
        assertThat(f.engine.computeCappedDelay(exponentialPolicy, 4)).isEqualTo(Duration.ofSeconds(30));
        assertThat(f.engine.computeCappedDelay(exponentialPolicy, 5)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void executesRetriesUpToMaxRetriesThenExhaustsIntoPausedForInterventionWithPersistedTransitions(
            @TempDir Path tempDir) throws Exception {
        List<Duration> slept = new ArrayList<>();
        Fixture f = Fixture.create(tempDir, slept::add, Duration.ofMinutes(5));
        RunId runId = new RunId("run-retry-exhaust");
        TaskId taskId = new TaskId("TASK-073");
        f.seedTask(runId, taskId, TaskStatus.RUNNING, 2);

        RetryPolicy policy = new RetryPolicy(
                2, BackoffStrategy.EXPONENTIAL, 5, 2.0, true, false, List.of());
        VerificationReport failedVerify = VerificationReport.fromChecks(
                taskId,
                1,
                List.of(CheckResult.fail("mvn-test", "Test failed with Bearer sk-secretTest1234567890abcd")),
                T0);

        // Attempt 1: VERIFYING -> FAILED -> RETRYING -> RUNNING
        f.stateManager.transitionTask(runId, taskId, TaskStatus.VERIFYING, "Verifying attempt 1", T0);
        f.stateManager.transitionTask(runId, taskId, TaskStatus.FAILED, "Verify failed", T0);
        RetryDecision r1 = f.engine.applyRecoveryTransition(
                runId, taskId, RetryAndRecoveryEngine.FailureSignal.fromVerificationFailure(failedVerify),
                policy, 1, 2);

        assertThat(r1.shouldRetry()).isTrue();
        assertThat(r1.nextAttemptNumber()).isEqualTo(2);
        assertThat(r1.backoffDelay()).isEqualTo(Duration.ofSeconds(5));
        assertThat(r1.targetStatus()).isEqualTo(TaskStatus.RETRYING);
        assertThat(r1.sanitizedFailureSummary()).doesNotContain("sk-secretTest1234567890abcd");
        assertThat(r1.lastVerificationReport()).contains(failedVerify);
        assertThat(f.tasks.findTaskExecution(runId, taskId).orElseThrow().status()).isEqualTo(TaskStatus.RETRYING);

        // Attempt 2: RETRYING -> RUNNING -> VERIFYING -> FAILED -> RETRYING
        f.stateManager.transitionTask(runId, taskId, TaskStatus.RUNNING, "Running attempt 2", T0);
        f.stateManager.transitionTask(runId, taskId, TaskStatus.VERIFYING, "Verifying attempt 2", T0);
        f.stateManager.transitionTask(runId, taskId, TaskStatus.FAILED, "Verify failed 2", T0);
        RetryDecision r2 = f.engine.applyRecoveryTransition(
                runId, taskId, RetryAndRecoveryEngine.FailureSignal.fromVerificationFailure(failedVerify),
                policy, 2, 2);

        assertThat(r2.shouldRetry()).isTrue();
        assertThat(r2.nextAttemptNumber()).isEqualTo(3);
        assertThat(r2.backoffDelay()).isEqualTo(Duration.ofSeconds(10));
        assertThat(slept).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(10));

        // Attempt 3: retriesUsed=2 == maxRetries=2 -> escalates immediately to PAUSED_FOR_INTERVENTION
        f.stateManager.transitionTask(runId, taskId, TaskStatus.RUNNING, "Running attempt 3", T0);
        f.stateManager.transitionTask(runId, taskId, TaskStatus.VERIFYING, "Verifying attempt 3", T0);
        f.stateManager.transitionTask(runId, taskId, TaskStatus.FAILED, "Verify failed 3", T0);
        RetryDecision r3 = f.engine.applyRecoveryTransition(
                runId, taskId, RetryAndRecoveryEngine.FailureSignal.fromVerificationFailure(failedVerify),
                policy, 3, 2);

        assertThat(r3.shouldRetry()).isFalse();
        assertThat(r3.targetStatus()).isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);
        assertThat(f.tasks.findTaskExecution(runId, taskId).orElseThrow().status())
                .isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);
        assertThat(f.audits.findByRunIdAndTaskId(runId, taskId))
                .extracting(AuditEventRepository.AuditEventRecord::eventType)
                .contains("RETRY_SCHEDULED", "RETRY_ESCALATED_TO_INTERVENTION");
    }

    @Test
    void shortCircuitsImmediatelyOnSecurityViolationMissingBinaryAndInvalidConfiguration(
            @TempDir Path tempDir) throws Exception {
        Fixture f = Fixture.create(tempDir, d -> {
            throw new AssertionError("Sleeper must never be invoked for non-retryable failures");
        }, Duration.ofSeconds(60));
        RetryPolicy policy = new RetryPolicy(
                5, BackoffStrategy.EXPONENTIAL, 5, 2.0, true, false, List.of());

        // 1. SECURITY_VIOLATION via verification check detail
        RunId secRun = new RunId("run-nonretry-sec");
        TaskId taskId = new TaskId("TASK-073");
        f.seedTask(secRun, taskId, TaskStatus.FAILED, 5);
        VerificationReport secReport = VerificationReport.fromChecks(
                taskId, 1,
                List.of(CheckResult.fail("cmd", "SECURITY_VIOLATION: Command rejected by denylist")),
                T0);
        RetryDecision secDecision = f.engine.applyRecoveryTransition(
                secRun, taskId, RetryAndRecoveryEngine.FailureSignal.fromVerificationFailure(secReport),
                policy, 1, 5);
        assertThat(secDecision.shouldRetry()).isFalse();
        assertThat(secDecision.category()).isEqualTo(FailureCategory.SECURITY_VIOLATION);
        assertThat(secDecision.targetStatus()).isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);

        // 2. SECURITY_VIOLATION via SecurityPolicyException cause
        RetryDecision secCause = f.engine.evaluateRetry(
                RetryAndRecoveryEngine.FailureSignal.fromExecutionError(
                        "ERR", "Blocked", true, Optional.of(new SecurityPolicyException("Denylisted"))),
                policy, 1, 5);
        assertThat(secCause.shouldRetry()).isFalse();
        assertThat(secCause.category()).isEqualTo(FailureCategory.SECURITY_VIOLATION);

        // 3. MISSING_BINARY
        RunId binRun = new RunId("run-nonretry-bin");
        f.seedTask(binRun, taskId, TaskStatus.FAILED, 5);
        RetryDecision binDecision = f.engine.applyRecoveryTransition(
                binRun, taskId,
                RetryAndRecoveryEngine.FailureSignal.fromExecutionError(
                        "MISSING_BINARY", "Executable mvn not found", true, Optional.empty()),
                policy, 1, 5);
        assertThat(binDecision.shouldRetry()).isFalse();
        assertThat(binDecision.category()).isEqualTo(FailureCategory.MISSING_BINARY);
        assertThat(f.tasks.findTaskExecution(binRun, taskId).orElseThrow().status())
                .isEqualTo(TaskStatus.PAUSED_FOR_INTERVENTION);

        // 4. INVALID_CONFIGURATION
        RetryDecision cfgDecision = f.engine.evaluateRetry(
                RetryAndRecoveryEngine.FailureSignal.fromExecutionError(
                        "ERR", "Bad yaml", true, Optional.of(new ConfigurationException("Missing key"))),
                policy, 1, 5);
        assertThat(cfgDecision.shouldRetry()).isFalse();
        assertThat(cfgDecision.category()).isEqualTo(FailureCategory.INVALID_CONFIGURATION);
    }

    @Test
    void preservesThreadInterruptFlagWhenRetryBackoffSleepIsInterrupted(@TempDir Path tempDir) {
        Fixture f = Fixture.create(tempDir, duration -> {
            throw new InterruptedException("Simulated sleep interruption");
        }, Duration.ofSeconds(60));
        RunId runId = new RunId("run-sleep-interrupt");
        TaskId taskId = new TaskId("TASK-073");
        f.seedTask(runId, taskId, TaskStatus.FAILED, 2);

        RetryPolicy policy = new RetryPolicy(2, BackoffStrategy.FIXED, 5, 1.0, false, false, List.of());

        try {
            assertThatThrownBy(() -> f.engine.applyRecoveryTransition(
                    runId, taskId,
                    RetryAndRecoveryEngine.FailureSignal.fromExecutionError("TRANSIENT", "retry", true, Optional.empty()),
                    policy, 1, 2))
                    .isInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private record Fixture(
            RunRepository runs,
            TaskExecutionRepository tasks,
            AuditEventRepository audits,
            ExecutionStateManager stateManager,
            RetryAndRecoveryEngine engine
    ) {
        static Fixture create(
                Path tempDir,
                RetryAndRecoveryEngine.Sleeper sleeper,
                Duration maxCap
        ) {
            SqliteConnectionManager cm = SqliteConnectionManager.forWorkspace(tempDir);
            new MigrationRunner(cm).migrate();
            TransactionManager tm = new TransactionManager(cm);
            SqliteRunRepository runs = new SqliteRunRepository(tm);
            SqliteTaskExecutionRepository tasks = new SqliteTaskExecutionRepository(tm);
            SqliteAuditEventRepository audits = new SqliteAuditEventRepository(tm, new SecretRedactor());
            Clock fixedClock = Clock.fixed(T0, ZoneOffset.UTC);
            ExecutionStateManager sm = new ExecutionStateManager(
                    tm, tasks, audits, new TaskStateMachineValidator(), fixedClock);
            RetryAndRecoveryEngine engine = new RetryAndRecoveryEngine(
                    sm, audits, new SecretRedactor(), sleeper, maxCap, fixedClock);
            return new Fixture(runs, tasks, audits, sm, engine);
        }

        void seedTask(RunId runId, TaskId taskId, TaskStatus initialStatus, int maxRetries) {
            runs.save(new RunRepository.RunRecord(
                    runId, "flowpilot", "wf", ExecutionMode.AUTOMATIC, "RUNNING",
                    Optional.of(taskId), Optional.empty(), Optional.empty(), T0, T0, Optional.empty()));
            tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                    runId, taskId, "PHASE-07", initialStatus, 0, maxRetries, Optional.empty(), T0));
        }
    }
}
