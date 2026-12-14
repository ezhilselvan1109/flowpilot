package dev.flowpilot.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.cli.FlowpilotCli;
import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.persistence.state.LeaseAndIdempotencyService;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/**
 * End-to-end crash-recovery, lease-fencing, idempotency, and SQLite WAL integrity tests (TASK-092).
 */
class CrashRecoveryE2ETest {

    private static final Instant T0 = Instant.parse("2026-12-14T20:00:00Z");

    @Test
    void crashRecoveryFromKilledChildJvmNeverResubmitsCompletedTasksAndPassesIntegrityCheck(@TempDir Path tempDir)
            throws Exception {
        Path ws = tempDir.resolve("child-crash-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Task 1", "[]", "out1.txt", "java -version");
        writeTask(ws, "phase-01", "TASK-002", "Task 2", "[\"TASK-001\"]", "out2.txt", "java -version");
        writeTask(ws, "phase-01", "TASK-003", "Task 3", "[\"TASK-002\"]", "out3.txt", "java -version");

        String runId = "run-child-crash-01";
        Process process = startCrashWorkerProcess(ws, runId);
        try (BufferedReader stdout = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            boolean reachedTask2 = waitForLine(stdout, "TASK_002_RUNNING", 20);
            assertThat(reachedTask2).as("Child worker must reach TASK-002 before forced crash").isTrue();
        } finally {
            // Simulate hard SIGKILL / JVM crash before shutdown hook runs.
            process.destroyForcibly();
            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
        }

        ProjectConfig config = new ProjectManager().loadProject(ws);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        assertWalMode(cm);
        assertSqliteIntegrityOk(cm);

        TransactionManager tm = new TransactionManager(cm);
        SqliteRunRepository runRepo = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);

        RunRepository.RunRecord crashedRun = runRepo.findById(new RunId(runId)).orElseThrow();
        assertThat(crashedRun.status()).isEqualTo("RUNNING");
        assertThat(crashedRun.leaseOwner()).isPresent();
        assertThat(taskRepo.findTaskExecution(new RunId(runId), new TaskId("TASK-001")).orElseThrow().status())
                .isEqualTo(TaskStatus.COMPLETED);
        assertThat(taskRepo.findTaskExecution(new RunId(runId), new TaskId("TASK-002")).orElseThrow().status())
                .isEqualTo(TaskStatus.RUNNING);
        assertThat(taskRepo.findTaskExecution(new RunId(runId), new TaskId("TASK-003")).orElseThrow().status())
                .isEqualTo(TaskStatus.PENDING);

        List<TaskExecutionRepository.AttemptRecord> task2PreCrashAttempts =
                taskRepo.findAttempts(new RunId(runId), new TaskId("TASK-002"));
        assertThat(task2PreCrashAttempts).hasSize(1);
        assertThat(task2PreCrashAttempts.getFirst().agentStatus()).isEmpty();
        assertThat(task2PreCrashAttempts.getFirst().finishedAt()).isEmpty();

        MockAgentAdapter resumeMock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.failure(
                                "SHOULD_NOT_REEXECUTE", "TASK-001 must never run twice", false))
                .scriptTask(new TaskId("TASK-002"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Task 2 recovered", Map.of("out2.txt", "task2-recovered")))
                .scriptTask(new TaskId("TASK-003"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Task 3 completed", Map.of("out3.txt", "task3-completed")));

        // While unexpired (T0 + 30s < lease_expires_at), even --force-claim must respect live TTL
        CliRuntimeOptions unexpiredClockOpts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(resumeMock))
                .withClock(Clock.fixed(T0.plusSeconds(30), ZoneOffset.UTC));
        CliInvocation rejectedActiveLease = runCli(unexpiredClockOpts,
                "resume", "--workspace", ws.toString(), "--run", runId,
                "--force-claim", "--adapter", "mock", "--non-interactive");
        assertThat(rejectedActiveLease.exitCode()).isEqualTo(ExitCode.FAILURE);
        assertThat(rejectedActiveLease.err()).contains("lease");
        assertThat(resumeMock.recordedRequests()).isEmpty();

        // After crashed lease expiry (T0 + 1200s), --force-claim resumes Task 2 & Task 3 without re-running Task 1
        CliRuntimeOptions expiredLeaseOpts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(resumeMock))
                .withClock(Clock.fixed(T0.plusSeconds(1200), ZoneOffset.UTC));
        CliInvocation recovered = runCli(expiredLeaseOpts,
                "resume", "--workspace", ws.toString(), "--run", runId,
                "--force-claim", "--adapter", "mock", "--non-interactive");
        assertThat(recovered.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(recovered.out()).contains("status COMPLETED (completed=3");

        assertThat(resumeMock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-002", "TASK-003");
        assertThat(Files.readString(ws.resolve("out1.txt"), StandardCharsets.UTF_8)).isEqualTo("task1-done");
        assertThat(Files.readString(ws.resolve("out2.txt"), StandardCharsets.UTF_8)).isEqualTo("task2-recovered");
        assertThat(Files.readString(ws.resolve("out3.txt"), StandardCharsets.UTF_8)).isEqualTo("task3-completed");

        assertSqliteIntegrityOk(cm);
        LeaseAndIdempotencyService leaseService = new LeaseAndIdempotencyService(
                tm, runRepo, taskRepo, Clock.fixed(T0.plusSeconds(1250), ZoneOffset.UTC));

        RunRepository.RunRecord finalRun = runRepo.findById(new RunId(runId)).orElseThrow();
        assertThat(finalRun.status()).isEqualTo("COMPLETED");
        assertThat(finalRun.leaseOwner()).isEmpty();

        List<TaskExecutionRepository.AttemptRecord> t1Attempts =
                taskRepo.findAttempts(new RunId(runId), new TaskId("TASK-001"));
        List<TaskExecutionRepository.AttemptRecord> t2Attempts =
                taskRepo.findAttempts(new RunId(runId), new TaskId("TASK-002"));
        List<TaskExecutionRepository.AttemptRecord> t3Attempts =
                taskRepo.findAttempts(new RunId(runId), new TaskId("TASK-003"));

        assertThat(t1Attempts).hasSize(1);
        assertThat(t1Attempts.getFirst().idempotencyKey()).isEqualTo(runId + ":TASK-001:1");
        assertThat(t1Attempts.getFirst().agentStatus()).contains("SUCCESS");

        assertThat(t2Attempts).hasSize(2);
        assertThat(t2Attempts.get(0).idempotencyKey()).isEqualTo(runId + ":TASK-002:1");
        assertThat(t2Attempts.get(0).agentStatus()).contains("CANCELLED");
        assertThat(t2Attempts.get(1).idempotencyKey()).isEqualTo(runId + ":TASK-002:2");
        assertThat(t2Attempts.get(1).agentStatus()).contains("SUCCESS");

        assertThat(t3Attempts).hasSize(1);
        assertThat(t3Attempts.getFirst().idempotencyKey()).isEqualTo(runId + ":TASK-003:1");
        assertThat(t3Attempts.getFirst().agentStatus()).contains("SUCCESS");

        // Scenario B: Duplicate idempotency_key blocked atomically by SQLite UNIQUE constraint
        assertThatThrownBy(() -> leaseService.registerAttemptIdempotently(
                new RunId(runId), new TaskId("TASK-001"), 1, "mock", "hash-dup-1"))
                .isInstanceOf(DuplicateSubmissionException.class)
                .hasMessageContaining(runId + ":TASK-001:1");
        assertThatThrownBy(() -> leaseService.registerAttemptIdempotently(
                new RunId(runId), new TaskId("TASK-002"), 2, "mock", "hash-dup-2"))
                .isInstanceOf(DuplicateSubmissionException.class)
                .hasMessageContaining(runId + ":TASK-002:2");
        assertThat(taskRepo.findAttempts(new RunId(runId), new TaskId("TASK-001"))).hasSize(1);
        assertThat(taskRepo.findAttempts(new RunId(runId), new TaskId("TASK-002"))).hasSize(2);
        assertSqliteIntegrityOk(cm);
    }

    @Test
    void concurrentLatchInterruptionAndStaleNullExpiryForceClaimRecoverWithoutDuplicates(@TempDir Path tempDir)
            throws Exception {
        Path ws = tempDir.resolve("latch-recovery-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Step 1", "[]", "s1.txt", "java -version");
        writeTask(ws, "phase-01", "TASK-002", "Step 2", "[\"TASK-001\"]", "s2.txt", "java -version");
        writeTask(ws, "phase-01", "TASK-003", "Step 3", "[\"TASK-002\"]", "s3.txt", "java -version");

        CountDownLatch task2EnteredLatch = new CountDownLatch(1);
        CountDownLatch releaseTask2Latch = new CountDownLatch(1);
        AtomicInteger task1Calls = new AtomicInteger(0);

        MockAgentAdapter blockingMock = new MockAgentAdapter() {
            @Override
            public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
                if ("TASK-001".equals(request.taskId().value())) {
                    task1Calls.incrementAndGet();
                } else if ("TASK-002".equals(request.taskId().value())) {
                    task2EnteredLatch.countDown();
                    try {
                        if (!releaseTask2Latch.await(15, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Timed out awaiting releaseTask2Latch");
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.submit(request, listener);
            }
        }
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("Step 1 ok", Map.of("s1.txt", "1")))
                .scriptTask(new TaskId("TASK-002"), MockAgentAdapter.ScriptedBehavior.awaitCancel());

        CliRuntimeOptions runOpts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(blockingMock))
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            String runId = "run-latch-crash";
            Future<CliInvocation> workerFuture = executor.submit(() -> runCli(runOpts,
                    "run", "--workspace", ws.toString(), "--run", runId,
                    "--mode", "AUTOMATIC", "--adapter", "mock", "--owner", "live-worker", "--non-interactive"));

            assertThat(task2EnteredLatch.await(15, TimeUnit.SECONDS)).isTrue();

            // Stop active worker cleanly after Task 2 entered running state, then simulate a crashed stale NULL lease
            CliInvocation stopInvocation = runCli(CliRuntimeOptions.defaults(),
                    "stop", "--workspace", ws.toString(), "--run", runId);
            assertThat(stopInvocation.exitCode()).isEqualTo(ExitCode.OK);
            releaseTask2Latch.countDown();

            CliInvocation stoppedWorkerResult = workerFuture.get(15, TimeUnit.SECONDS);
            assertThat(stoppedWorkerResult.exitCode()).isNotEqualTo(ExitCode.OK);
            assertThat(task1Calls.get()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        // Now verify stale NULL-expiry crash checkpoint directly via CLI resume vs resume --force-claim
        String staleCrashRun = "run-null-expiry-crash";
        ProjectConfig config = new ProjectManager().loadProject(ws);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        new MigrationRunner(cm).migrate();
        TransactionManager tm = new TransactionManager(cm);
        SqliteRunRepository runRepo = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);
        LeaseAndIdempotencyService leaseService = new LeaseAndIdempotencyService(
                tm, runRepo, taskRepo, Clock.fixed(T0, ZoneOffset.UTC));

        runRepo.save(new RunRepository.RunRecord(
                new RunId(staleCrashRun),
                config.project().id(),
                "WF-HYBRID-001",
                ExecutionMode.AUTOMATIC,
                "RUNNING",
                Optional.of(new TaskId("TASK-002")),
                Optional.of("crashed-pid-777"),
                Optional.empty(),
                T0,
                T0,
                Optional.empty()));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                new RunId(staleCrashRun), new TaskId("TASK-001"), "PHASE-01",
                TaskStatus.COMPLETED, 1, 1, Optional.empty(), T0));
        TaskExecutionRepository.AttemptRecord staleT1 = leaseService.registerAttemptIdempotently(
                new RunId(staleCrashRun), new TaskId("TASK-001"), 1, "mock", "hash-1");
        taskRepo.completeAttempt(
                staleT1.attemptId(), new AgentOutcome.Success("Done", "Done", TokenUsage.zero()), T0);

        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                new RunId(staleCrashRun), new TaskId("TASK-002"), "PHASE-01",
                TaskStatus.RUNNING, 1, 1, Optional.empty(), T0));
        leaseService.registerAttemptIdempotently(new RunId(staleCrashRun), new TaskId("TASK-002"), 1, "mock", "hash-2");

        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                new RunId(staleCrashRun), new TaskId("TASK-003"), "PHASE-01",
                TaskStatus.PENDING, 0, 1, Optional.empty(), T0));
        assertSqliteIntegrityOk(cm);

        MockAgentAdapter recoveryMock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-002"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("Recovered 2", Map.of("s2.txt", "2")))
                .scriptTask(new TaskId("TASK-003"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("Finished 3", Map.of("s3.txt", "3")));

        CliRuntimeOptions recoveryOpts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(recoveryMock))
                .withClock(Clock.fixed(T0.plusSeconds(60), ZoneOffset.UTC));

        // Without --force-claim, stale lease with NULL expiry blocks resume
        CliInvocation withoutForceClaim = runCli(recoveryOpts,
                "resume", "--workspace", ws.toString(), "--run", staleCrashRun, "--adapter", "mock", "--non-interactive");
        assertThat(withoutForceClaim.exitCode()).isEqualTo(ExitCode.FAILURE);
        assertThat(withoutForceClaim.err()).contains("lease");
        assertThat(recoveryMock.recordedRequests()).isEmpty();

        // With --force-claim, resumes TASK-002 + TASK-003 without touching COMPLETED TASK-001
        CliInvocation forceClaimed = runCli(recoveryOpts,
                "resume", "--workspace", ws.toString(), "--run", staleCrashRun,
                "--force-claim", "--adapter", "mock", "--non-interactive");
        assertThat(forceClaimed.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(forceClaimed.out()).contains("status COMPLETED (completed=3");
        assertThat(recoveryMock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-002", "TASK-003");

        // Resuming terminal COMPLETED run must refuse cleanly without dispatching any task
        CliInvocation secondResume = runCli(recoveryOpts,
                "resume", "--workspace", ws.toString(), "--run", staleCrashRun,
                "--force-claim", "--adapter", "mock", "--non-interactive");
        assertThat(secondResume.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);
        assertThat(secondResume.err()).contains("COMPLETED");
        assertThat(recoveryMock.recordedRequests()).hasSize(2);

        assertSqliteIntegrityOk(cm);
    }

    private static Process startCrashWorkerProcess(Path workspace, String runId) throws IOException {
        Path javaBin = Path.of(
                System.getProperty("java.home"),
                "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
        String classpath = System.getProperty("java.class.path");
        return new ProcessBuilder(
                javaBin.toString(),
                "-cp",
                classpath,
                CrashChildMain.class.getName(),
                workspace.toString(),
                runId)
                .redirectErrorStream(true)
                .start();
    }

    private static boolean waitForLine(BufferedReader reader, String marker, int timeoutSeconds) throws IOException {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadlineNanos) {
            String line = reader.readLine();
            if (line == null) {
                return false;
            }
            if (line.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static void assertWalMode(SqliteConnectionManager cm) throws SQLException {
        try (Connection conn = cm.openConnection();
                PreparedStatement stmt = conn.prepareStatement("PRAGMA journal_mode");
                ResultSet rs = stmt.executeQuery()) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualToIgnoringCase("wal");
        }
    }

    static void assertSqliteIntegrityOk(SqliteConnectionManager cm) throws SQLException {
        try (Connection conn = cm.openConnection();
                PreparedStatement stmt = conn.prepareStatement("PRAGMA integrity_check");
                ResultSet rs = stmt.executeQuery()) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualTo("ok");
        }
    }

    private static void writeTask(
            Path workspace,
            String phaseDir,
            String id,
            String title,
            String depsYaml,
            String expectedFile,
            String verifyCmd
    ) throws IOException {
        Path dir = workspace.resolve("tasks").resolve(phaseDir);
        Files.createDirectories(dir);
        String content = """
                ---
                id: %s
                title: %s
                phase: PHASE-01
                priority: HIGH
                status: PENDING
                dependencies: %s
                execution_mode: AUTOMATIC
                max_retries: 2
                ---

                # Objective
                Execute %s deterministically.

                # Expected Files
                - %s

                # Verification Commands
                - %s
                """.formatted(id, title, depsYaml, id, expectedFile, verifyCmd);
        Files.writeString(dir.resolve(id + ".md"), content, StandardCharsets.UTF_8);
    }

    private static CliInvocation runCli(CliRuntimeOptions options, String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cmd = FlowpilotCli.createCommandLine(options)
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true));
        int exitCode = cmd.execute(args);
        return new CliInvocation(exitCode, out.toString(), err.toString());
    }

    private record CliInvocation(int exitCode, String out, String err) {
    }

    /**
     * Child-JVM harness executed in an isolated OS process so parent tests can terminate it
     * abruptly mid-task and validate SQLite WAL checkpoint + lease crash recovery.
     */
    public static final class CrashChildMain {

        private CrashChildMain() {
        }

        public static void main(String[] args) {
            Path workspace = Path.of(args[0]);
            String runId = args[1];

            MockAgentAdapter childAdapter = new MockAgentAdapter() {
                @Override
                public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
                    ExecutionHandle delegate = super.submit(request, listener);
                    if (!"TASK-002".equals(request.taskId().value())) {
                        return delegate;
                    }
                    return new ExecutionHandle() {
                        @Override
                        public String handleId() {
                            return delegate.handleId();
                        }

                        @Override
                        public TaskId taskId() {
                            return delegate.taskId();
                        }

                        @Override
                        public AgentOutcome awaitCompletion() {
                            System.out.println("TASK_002_RUNNING");
                            System.out.flush();
                            return delegate.awaitCompletion();
                        }

                        @Override
                        public boolean isDone() {
                            return delegate.isDone();
                        }
                    };
                }
            }
                    .scriptTask(new TaskId("TASK-001"),
                            MockAgentAdapter.ScriptedBehavior.generateFiles(
                                    "Task 1 done", Map.of("out1.txt", "task1-done")))
                    .scriptTask(new TaskId("TASK-002"), MockAgentAdapter.ScriptedBehavior.awaitCancel());

            CliRuntimeOptions options = CliRuntimeOptions.defaults()
                    .withAdapters(List.of(childAdapter))
                    .withClock(Clock.fixed(T0, ZoneOffset.UTC));

            CommandLine cmd = FlowpilotCli.createCommandLine(options);
            int code = cmd.execute(
                    "run",
                    "--workspace", workspace.toString(),
                    "--run", runId,
                    "--mode", "AUTOMATIC",
                    "--adapter", "mock",
                    "--owner", "child-jvm-worker",
                    "--non-interactive");
            System.exit(code);
        }
    }
}
