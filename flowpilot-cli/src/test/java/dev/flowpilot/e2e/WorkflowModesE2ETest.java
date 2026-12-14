package dev.flowpilot.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.cli.FlowpilotCli;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/**
 * End-to-end verification of MANUAL, AUTOMATIC, and HYBRID execution modes, checkpoints, approvals,
 * reporting, and SQLite database integrity (TASK-092).
 */
class WorkflowModesE2ETest {

    private static final Instant T0 = Instant.parse("2026-12-14T20:10:00Z");

    @Test
    void manualModeEnforcesApprovalGateAtEachTaskAcrossCheckpointsAndCompletes(@TempDir Path tempDir)
            throws Exception {
        Path ws = tempDir.resolve("manual-e2e-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "First manual", "HIGH", "AUTOMATIC", "[]", "m1.txt");
        writeTask(ws, "phase-01", "TASK-002", "Second manual", "MEDIUM", "AUTOMATIC", "[\"TASK-001\"]", "m2.txt");

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("M1 ok", Map.of("m1.txt", "one")))
                .scriptTask(new TaskId("TASK-002"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("M2 ok", Map.of("m2.txt", "two")));

        CliRuntimeOptions nonIntOpts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        // 1. Initial non-interactive run stops before TASK-001 awaiting approval
        String runId = "run-manual-e2e";
        CliInvocation pause1 = runCli(nonIntOpts,
                "run", "--workspace", ws.toString(), "--run", runId,
                "--mode", "MANUAL", "--adapter", "mock", "--non-interactive");
        assertThat(pause1.exitCode()).isEqualTo(ExitCode.PAUSED_FOR_INPUT);
        assertThat(mock.recordedRequests()).isEmpty();

        // 2. Approve TASK-001 and resume non-interactively -> completes TASK-001 and gates before TASK-002
        assertThat(runCli(nonIntOpts,
                "approve", "--workspace", ws.toString(), "--run", runId,
                "--task", "TASK-001", "--by", "qa-lead").exitCode()).isEqualTo(ExitCode.OK);

        CliInvocation pause2 = runCli(nonIntOpts,
                "resume", "--workspace", ws.toString(), "--run", runId,
                "--adapter", "mock", "--non-interactive");
        assertThat(pause2.exitCode()).isEqualTo(ExitCode.PAUSED_FOR_INPUT);
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-001");

        // 3. Approve TASK-002 interactively via resume -> completes without re-running TASK-001
        CliRuntimeOptions interactiveOpts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withStdin(new BufferedReader(new StringReader("y\n")))
                .withClock(Clock.fixed(T0.plusSeconds(30), ZoneOffset.UTC));
        CliInvocation done = runCli(interactiveOpts,
                "resume", "--workspace", ws.toString(), "--run", runId, "--adapter", "mock");
        assertThat(done.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(done.out()).contains("status COMPLETED (completed=2");
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-001", "TASK-002");

        ProjectConfig config = new ProjectManager().loadProject(ws);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        CrashRecoveryE2ETest.assertSqliteIntegrityOk(cm);
        TransactionManager tm = new TransactionManager(cm);
        List<AuditEventRepository.AuditEventRecord> events =
                new SqliteAuditEventRepository(tm).findByRunId(new RunId(runId));
        assertThat(events)
                .extracting(AuditEventRepository.AuditEventRecord::eventType)
                .contains("TASK_PRE_APPROVED", "APPROVAL_DECIDED", "RUN_RESUMED", "RUN_COMPLETED");
        List<TaskExecutionRepository.ApprovalRecord> approvals =
                new SqliteTaskExecutionRepository(tm).findApprovalsByRun(new RunId(runId));
        assertThat(approvals)
                .extracting(TaskExecutionRepository.ApprovalRecord::decision)
                .contains("PRE_APPROVED", "APPROVED");
    }

    @Test
    void automaticModeExecutesFullDagWithoutPromptsAndGeneratesReports(@TempDir Path tempDir) throws Exception {
        Path ws = tempDir.resolve("automatic-e2e-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);
        writeTask(ws, "phase-01", "TASK-001", "Auto 1", "HIGH", "MANUAL", "[]", "a1.txt");
        writeTask(ws, "phase-01", "TASK-002", "Auto 2", "CRITICAL", "MANUAL", "[\"TASK-001\"]", "a2.txt");
        writeTask(ws, "phase-01", "TASK-003", "Auto 3", "LOW", "MANUAL", "[\"TASK-002\"]", "a3.txt");

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("A1 ok", Map.of("a1.txt", "1")))
                .scriptTask(new TaskId("TASK-002"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("A2 ok", Map.of("a2.txt", "2")))
                .scriptTask(new TaskId("TASK-003"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("A3 ok", Map.of("a3.txt", "3")));

        CliRuntimeOptions opts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        String runId = "run-auto-e2e";
        CliInvocation runRes = runCli(opts,
                "run", "--workspace", ws.toString(), "--run", runId,
                "--mode", "AUTOMATIC", "--adapter", "mock", "--non-interactive");
        assertThat(runRes.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(runRes.out()).contains("status COMPLETED (completed=3, skipped=0, failed=0)");
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-001", "TASK-002", "TASK-003");

        CliInvocation statusRes = runCli(opts, "status", "--workspace", ws.toString(), "--run", runId);
        assertThat(statusRes.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(statusRes.out()).contains("COMPLETED");

        CliInvocation mdReport = runCli(opts,
                "report", "--workspace", ws.toString(), "--run", runId, "--format", "markdown");
        assertThat(mdReport.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(mdReport.out()).contains(runId).contains("COMPLETED");

        CliInvocation jsonReport = runCli(opts,
                "report", "--workspace", ws.toString(), "--run", runId, "--format", "json");
        assertThat(jsonReport.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(jsonReport.out()).contains(runId).contains("COMPLETED");

        ProjectConfig config = new ProjectManager().loadProject(ws);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        CrashRecoveryE2ETest.assertSqliteIntegrityOk(cm);
        TransactionManager tm = new TransactionManager(cm);
        List<AuditEventRepository.AuditEventRecord> events =
                new SqliteAuditEventRepository(tm).findByRunId(new RunId(runId));
        assertThat(events)
                .extracting(AuditEventRepository.AuditEventRecord::eventType)
                .contains("APPROVAL_DECIDED", "RUN_COMPLETED");
        List<TaskExecutionRepository.ApprovalRecord> approvals =
                new SqliteTaskExecutionRepository(tm).findApprovalsByRun(new RunId(runId));
        assertThat(approvals)
                .extracting(TaskExecutionRepository.ApprovalRecord::decision)
                .contains("AUTO_APPROVED");
    }

    @Test
    void hybridModeAutoApprovesLowRiskTasksAndGatesCriticalAndManualTasks(@TempDir Path tempDir) throws Exception {
        Path ws = tempDir.resolve("hybrid-e2e-ws");
        assertThat(runCli(CliRuntimeOptions.defaults(), "init", "--workspace", ws.toString()).exitCode())
                .isEqualTo(ExitCode.OK);

        // Starter hybrid.yaml evaluates execution_mode_is & priority_in without forcing mode override
        writeTask(ws, "phase-01", "TASK-001", "Auto high task", "HIGH", "AUTOMATIC", "[]", "h1.txt");
        writeTask(ws, "phase-01", "TASK-002", "Critical auto task", "CRITICAL", "AUTOMATIC", "[\"TASK-001\"]", "h2.txt");
        writeTask(ws, "phase-01", "TASK-003", "Manual medium task", "MEDIUM", "MANUAL", "[\"TASK-002\"]", "h3.txt");
        writeTask(ws, "phase-01", "TASK-004", "Auto trailing task", "LOW", "AUTOMATIC", "[\"TASK-003\"]", "h4.txt");

        MockAgentAdapter mock = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("H1", Map.of("h1.txt", "1")))
                .scriptTask(new TaskId("TASK-002"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("H2", Map.of("h2.txt", "2")))
                .scriptTask(new TaskId("TASK-003"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("H3", Map.of("h3.txt", "3")))
                .scriptTask(new TaskId("TASK-004"),
                        MockAgentAdapter.ScriptedBehavior.generateFiles("H4", Map.of("h4.txt", "4")));

        CliRuntimeOptions opts = CliRuntimeOptions.defaults()
                .withAdapters(List.of(mock))
                .withClock(Clock.fixed(T0, ZoneOffset.UTC));

        String runId = "run-hybrid-e2e";
        // 1. Run non-interactively with hybrid.yaml -> TASK-001 auto-completes, pauses before CRITICAL TASK-002
        CliInvocation firstRun = runCli(opts,
                "run", "--workspace", ws.toString(), "--run", runId,
                "--workflow", "workflows/hybrid.yaml", "--adapter", "mock", "--non-interactive");
        assertThat(firstRun.exitCode()).isEqualTo(ExitCode.PAUSED_FOR_INPUT);
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-001");

        // 2. Approve CRITICAL TASK-002 and resume -> completes TASK-002 (not TASK-001) and pauses at MANUAL TASK-003
        assertThat(runCli(opts,
                "approve", "--workspace", ws.toString(), "--run", runId,
                "--task", "TASK-002", "--by", "sec-reviewer").exitCode()).isEqualTo(ExitCode.OK);
        CliInvocation secondResume = runCli(opts,
                "resume", "--workspace", ws.toString(), "--run", runId,
                "--workflow", "workflows/hybrid.yaml", "--adapter", "mock", "--non-interactive");
        assertThat(secondResume.exitCode()).isEqualTo(ExitCode.PAUSED_FOR_INPUT);
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-001", "TASK-002");

        // 3. Approve MANUAL TASK-003 and resume -> completes TASK-003 AND auto-approves TASK-004 to completion
        assertThat(runCli(opts,
                "approve", "--workspace", ws.toString(), "--run", runId,
                "--task", "TASK-003", "--by", "tech-lead").exitCode()).isEqualTo(ExitCode.OK);
        CliInvocation finalResume = runCli(opts,
                "resume", "--workspace", ws.toString(), "--run", runId,
                "--workflow", "workflows/hybrid.yaml", "--adapter", "mock", "--non-interactive");
        assertThat(finalResume.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(finalResume.out()).contains("status COMPLETED (completed=4, skipped=0, failed=0)");
        assertThat(mock.recordedRequests())
                .extracting(r -> r.taskId().value())
                .containsExactly("TASK-001", "TASK-002", "TASK-003", "TASK-004");

        ProjectConfig config = new ProjectManager().loadProject(ws);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        CrashRecoveryE2ETest.assertSqliteIntegrityOk(cm);
        TransactionManager tm = new TransactionManager(cm);
        SqliteRunRepository runRepo = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);

        assertThat(runRepo.findById(new RunId(runId)).orElseThrow().status()).isEqualTo("COMPLETED");
        assertThat(taskRepo.findTaskExecutionsByRun(new RunId(runId)))
                .allSatisfy(rec -> assertThat(rec.status()).isEqualTo(TaskStatus.COMPLETED));
    }

    private static void writeTask(
            Path workspace,
            String phaseDir,
            String id,
            String title,
            String priority,
            String mode,
            String depsYaml,
            String expectedFile
    ) throws IOException {
        Path dir = workspace.resolve("tasks").resolve(phaseDir);
        Files.createDirectories(dir);
        String content = """
                ---
                id: %s
                title: %s
                phase: PHASE-01
                priority: %s
                status: PENDING
                dependencies: %s
                execution_mode: %s
                max_retries: 1
                ---

                # Objective
                Verify workflow mode handling for %s.

                # Expected Files
                - %s

                # Verification Commands
                - java -version
                """.formatted(id, title, priority, depsYaml, mode, id, expectedFile);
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
