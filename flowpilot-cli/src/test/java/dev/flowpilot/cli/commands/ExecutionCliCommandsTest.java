package dev.flowpilot.cli.commands;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.cli.FlowpilotCli;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class ExecutionCliCommandsTest {

    private static final Instant T0 = Instant.parse("2026-12-14T19:15:00Z");

    @Test
    void nonInteractiveAutomaticRunSupportsFromTaskModeOverrideAndShutdownHookRegistration(@TempDir Path tempDir)
            throws IOException {
        Path ws = tempDir.resolve("auto-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "First step", "PHASE-01", "HIGH", "MANUAL", "[]", "step1.txt", "java -version");
        writeTask(ws, "phase-01", "TASK-002", "Second step", "PHASE-01", "HIGH", "MANUAL", "[\"TASK-001\"]", "step2.txt", "java -version");

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-002"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Done step 2", Map.of("step2.txt", "verified-output")));

        AtomicReference<Thread> capturedHook = new AtomicReference<>();
        CliRuntimeOptions options = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withClock(Clock.fixed(T0, ZoneOffset.UTC))
                .withShutdownHookObserver(capturedHook::set);

        CliInvocation unknownFrom = runCli(options,
                "run", "--workspace", ws.toString(), "--from-task", "TASK-999", "--non-interactive");
        assertThat(unknownFrom.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);

        CliInvocation runResult = runCli(options,
                "run",
                "--workspace", ws.toString(),
                "--run", "run-auto-from2",
                "--mode", "AUTOMATIC",
                "--adapter", "mock",
                "--from-task", "TASK-002",
                "--non-interactive");

        assertThat(runResult.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(runResult.out()).contains("status COMPLETED (completed=1");
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-002");
        assertThat(capturedHook.get()).isNotNull();
        // Shutdown hook was deregistered cleanly upon normal completion
        assertThat(Runtime.getRuntime().removeShutdownHook(capturedHook.get())).isFalse();
    }

    @Test
    void nonInteractiveManualGateExits3ApproveAndResumeCompletesWithoutBlockingStdin(@TempDir Path tempDir)
            throws IOException {
        Path ws = tempDir.resolve("nonint-approve-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Manual gated task", "PHASE-01", "HIGH", "MANUAL", "[]", "out.txt", "java -version");

        // Reader that throws AssertionError if non-interactive mode ever touches stdin
        BufferedReader poisonStdin = new BufferedReader(new StringReader("")) {
            @Override
            public String readLine() {
                throw new AssertionError("stdin must never be read in --non-interactive mode");
            }
        };

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Completed manually", Map.of("out.txt", "approved-output")));

        CliRuntimeOptions options = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withStdin(poisonStdin)
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        // 1. Run non-interactive in MANUAL mode -> exit code 3 without blocking
        CliInvocation paused = runCli(options,
                "run",
                "--workspace", ws.toString(),
                "--run", "run-ci-gate",
                "--mode", "MANUAL",
                "--adapter", "mock",
                "--non-interactive");
        assertThat(paused.exitCode()).isEqualTo(ExitCode.PAUSED_FOR_INPUT);
        assertThat(paused.out()).contains("PAUSED_FOR_INTERVENTION").contains("flowpilot approve");
        assertThat(mock.recordedRequests()).isEmpty();

        // 2. Explicit operator approval via CLI
        CliInvocation approve = runCli(options,
                "approve",
                "--workspace", ws.toString(),
                "--run", "run-ci-gate",
                "--task", "TASK-001",
                "--by", "release-lead",
                "--comment", "Approved for CI");
        assertThat(approve.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(approve.out()).contains("PRE_APPROVED").contains("TASK-001");

        // Reject approving unknown task cleanly
        CliInvocation badApprove = runCli(options,
                "approve", "--workspace", ws.toString(), "--run", "run-ci-gate", "--task", "TASK-999");
        assertThat(badApprove.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);

        // 3. Resume non-interactively consumes pre-approval and completes with exit code 0
        CliInvocation resumed = runCli(options,
                "resume",
                "--workspace", ws.toString(),
                "--run", "run-ci-gate",
                "--adapter", "mock",
                "--non-interactive");
        assertThat(resumed.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(resumed.out()).contains("COMPLETED");
        assertThat(mock.recordedRequests()).hasSize(1);
    }

    @Test
    void interactiveManualApprovalSupportsPromptModificationAndCompletes(@TempDir Path tempDir) throws IOException {
        Path ws = tempDir.resolve("interactive-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Interactive task", "PHASE-01", "HIGH", "MANUAL", "[]", "artifact.txt", "java -version");

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Done interactively", Map.of("artifact.txt", "interactive-output")));

        BufferedReader interactiveInput = new BufferedReader(new StringReader(
                "e\nCustom verified instruction from operator\nEND_PROMPT\n"));

        CliRuntimeOptions options = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withStdin(interactiveInput)
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        CliInvocation result = runCli(options,
                "run",
                "--workspace", ws.toString(),
                "--run", "run-interactive-1",
                "--mode", "MANUAL",
                "--adapter", "mock");

        assertThat(result.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(result.out())
                .contains("Approval Required: TASK-001")
                .contains("Rendered Prompt Preview")
                .contains("COMPLETED");
        assertThat(mock.recordedRequests()).singleElement().satisfies(req ->
                assertThat(req.prompt().content()).isEqualTo("Custom verified instruction from operator"));
    }

    @Test
    void pauseResumeForceClaimStopAndShutdownHookReleaseLeasesSafely(@TempDir Path tempDir) throws IOException {
        Path ws = tempDir.resolve("control-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Controlled task", "PHASE-01", "HIGH", "AUTOMATIC", "[]", "done.txt", "java -version");

        ProjectConfig config = new ProjectManager().loadProject(ws);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        new MigrationRunner(cm).migrate();
        TransactionManager tm = new TransactionManager(cm);
        SqliteRunRepository runRepo = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);

        // Seed stale lease with NULL expiry to exercise pause, force-claim, shutdown hook, and stop
        RunId staleRun = new RunId("run-stale-cli");
        runRepo.save(new RunRepository.RunRecord(
                staleRun, config.project().id(), "WF-HYBRID-001", ExecutionMode.AUTOMATIC,
                "PAUSED_FOR_INTERVENTION", Optional.of(new TaskId("TASK-001")),
                Optional.of("dead-process"), Optional.empty(), T0, T0, Optional.empty()));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                staleRun, new TaskId("TASK-001"), "PHASE-01", TaskStatus.PAUSED_FOR_INTERVENTION,
                1, 2, Optional.of("Interrupted"), T0));

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles(
                                "Recovered", Map.of("done.txt", "ok")));
        CliRuntimeOptions options = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        // Without --force-claim, stale lease owner rejects resume
        CliInvocation blocked = runCli(options,
                "resume", "--workspace", ws.toString(), "--run", staleRun.value(), "--adapter", "mock", "--non-interactive");
        assertThat(blocked.exitCode()).isEqualTo(ExitCode.FAILURE);
        assertThat(blocked.err()).contains("lease");

        // With --force-claim, recovers cleanly and completes
        CliInvocation recovered = runCli(options,
                "resume", "--workspace", ws.toString(), "--run", staleRun.value(),
                "--force-claim", "--adapter", "mock", "--non-interactive");
        assertThat(recovered.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(runRepo.findById(staleRun).orElseThrow().leaseOwner()).isEmpty();

        // Offline pause & stop lifecycle
        RunId activeRun = new RunId("run-pause-stop");
        runRepo.save(new RunRepository.RunRecord(
                activeRun, config.project().id(), "WF-HYBRID-001", ExecutionMode.AUTOMATIC,
                "RUNNING", Optional.of(new TaskId("TASK-001")),
                Optional.of("worker-1"), Optional.of(T0.plusSeconds(300)), T0, T0, Optional.empty()));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                activeRun, new TaskId("TASK-001"), "PHASE-01", TaskStatus.READY,
                0, 2, Optional.empty(), T0));

        CliInvocation paused = runCli(options, "pause", "--workspace", ws.toString(), "--run", activeRun.value());
        assertThat(paused.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(runRepo.findById(activeRun).orElseThrow().status()).isEqualTo("PAUSED");
        assertThat(runRepo.findById(activeRun).orElseThrow().leaseOwner()).isEmpty();

        CliInvocation stopped = runCli(options, "stop", "--workspace", ws.toString(), "--run", activeRun.value());
        assertThat(stopped.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(runRepo.findById(activeRun).orElseThrow().status()).isEqualTo("STOPPED");

        // Test shutdown hook behavior directly (simulating SIGINT mid-run with active lease)
        RunId sigintRun = new RunId("run-sigint");
        runRepo.save(new RunRepository.RunRecord(
                sigintRun, config.project().id(), "WF-HYBRID-001", ExecutionMode.AUTOMATIC,
                "RUNNING", Optional.of(new TaskId("TASK-001")),
                Optional.of("sigint-owner"), Optional.of(T0.plusSeconds(600)), T0, T0, Optional.empty()));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                sigintRun, new TaskId("TASK-001"), "PHASE-01", TaskStatus.READY,
                0, 2, Optional.empty(), T0));

        CliSupport.PersistenceBundle bundle =
                CliSupport.openPersistence(config, null, options.clock());
        List<Thread> hooks = new ArrayList<>();
        CliRuntimeOptions hookOpts = options.withShutdownHookObserver(hooks::add);
        Thread hook = CliEngineContext.registerShutdownHook(
                CliEngineContext.createControlEngine(bundle, hookOpts),
                bundle,
                sigintRun,
                "sigint-owner",
                hookOpts);
        assertThat(hook).isNotNull();
        try {
            hook.run();
            assertThat(runRepo.findById(sigintRun).orElseThrow().leaseOwner()).isEmpty();
            assertThat(runRepo.findById(sigintRun).orElseThrow().status()).isEqualTo("STOPPED");
        } finally {
            CliEngineContext.deregisterShutdownHookSafely(hook);
        }
    }

    @Test
    void standaloneVerifyEnforcesFileAndSecurityPolicies(@TempDir Path tempDir) throws IOException {
        Path ws = tempDir.resolve("verify-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Valid verify", "PHASE-01", "HIGH", "AUTOMATIC", "[]", "report.txt", "java -version");
        writeTask(ws, "phase-01", "TASK-002", "Unsafe command", "PHASE-01", "HIGH", "AUTOMATIC", "[]", "report.txt", "rm -rf /");

        // Missing file -> exit code 1
        CliInvocation missingFile = runCli(CliRuntimeOptions.defaults(),
                "verify", "--workspace", ws.toString(), "--task", "TASK-001");
        assertThat(missingFile.exitCode()).isEqualTo(ExitCode.FAILURE);

        // Present file + safe command -> exit code 0
        Files.writeString(ws.resolve("report.txt"), "non-empty verified content", StandardCharsets.UTF_8);
        CliInvocation passed = runCli(CliRuntimeOptions.defaults(),
                "verify", "--workspace", ws.toString(), "--task", "TASK-001");
        assertThat(passed.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(passed.out()).contains("[PASS] TASK-001");

        // Denylisted command blocked cleanly by SecurityPolicyEnforcer
        CliInvocation unsafe = runCli(CliRuntimeOptions.defaults(),
                "verify", "--workspace", ws.toString(), "--task", "TASK-002");
        assertThat(unsafe.exitCode()).isEqualTo(ExitCode.FAILURE);
        assertThat(unsafe.out()).contains("[FAIL] TASK-002").contains("SECURITY_VIOLATION");
    }

    private static void writeTask(
            Path workspace,
            String phaseDir,
            String id,
            String title,
            String phase,
            String priority,
            String mode,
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
                phase: %s
                priority: %s
                status: PENDING
                dependencies: %s
                execution_mode: %s
                max_retries: 1
                ---

                # Objective
                Execute %s.

                # Expected Files
                - %s

                # Verification Commands
                - %s
                """.formatted(id, title, phase, priority, depsYaml, mode, id, expectedFile, verifyCmd);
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
}
