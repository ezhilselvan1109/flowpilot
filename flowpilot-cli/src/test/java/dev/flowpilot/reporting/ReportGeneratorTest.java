package dev.flowpilot.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.cli.FlowpilotCli;
import dev.flowpilot.domain.exception.SecurityPolicyException;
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
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class ReportGeneratorTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-14T20:00:00Z");

    @Test
    void generatesAccurateRedactedMarkdownAndJsonReportsFromPersistedSqliteMetrics(@TempDir Path tempDir)
            throws Exception {
        Path ws = tempDir.resolve("report-ws");
        ProjectConfig config = new ProjectManager().initProject(ws);
        SeededRun seeded = seedRichRun(config, new RunId("run-metrics-84"));

        ReportGenerator generator = new ReportGenerator(
                seeded.runs, seeded.tasks, seeded.audits, new SecretRedactor(), Clock.fixed(T0.plusSeconds(10), ZoneOffset.UTC));

        // 1. Markdown report formatting and redaction
        String markdown = generator.generateReport(new RunId("run-metrics-84"), ReportGenerator.ReportFormat.MARKDOWN);
        assertThat(markdown)
                .contains("# FLOWPILOT Execution Report: run-metrics-84")
                .contains("| Run ID | `run-metrics-84` |").doesNotContain("tok_secret_report_999")
                .contains("**Total Tasks:** 3")
                .contains("**Completed:** 1")
                .contains("**Failed:** 1")
                .contains("**Skipped:** 1")
                .contains("**Total Attempts:** 4")
                .contains("**Total Retries:** 2")
                .contains("**Total Tokens:** 600")
                .contains("| Duration | 2500 ms |")
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("sk-secretReportKey123456");

        // 2. Machine-readable JSON report metrics and structure
        String jsonText = generator.generateReport(new RunId("run-metrics-84"), ReportGenerator.ReportFormat.JSON);
        JsonNode root = JSON.readTree(jsonText);
        assertThat(root.get("runId").asText()).isEqualTo("run-metrics-84");
        assertThat(root.get("status").asText()).isEqualTo("FAILED");
        assertThat(root.get("durationMillis").asLong()).isEqualTo(2500L);
        assertThat(root.get("metrics").get("totalTasks").asInt()).isEqualTo(3);
        assertThat(root.get("metrics").get("completedTasks").asInt()).isEqualTo(1);
        assertThat(root.get("metrics").get("failedTasks").asInt()).isEqualTo(1);
        assertThat(root.get("metrics").get("skippedTasks").asInt()).isEqualTo(1);
        assertThat(root.get("metrics").get("totalAttempts").asInt()).isEqualTo(4);
        assertThat(root.get("metrics").get("totalRetries").asInt()).isEqualTo(2);
        assertThat(root.get("metrics").get("totalTokens").asLong()).isEqualTo(600L);
        assertThat(jsonText).doesNotContain("tok_secret_report_999", "sk-secretReportKey123456");
    }

    @Test
    void reportCliSupportsStdoutSafeWorkspaceOutputExternalAuthorizationAndInvalidArgs(@TempDir Path tempDir)
            throws Exception {
        Path ws = tempDir.resolve("cli-report-ws");
        ProjectConfig config = new ProjectManager().initProject(ws);
        seedRichRun(config, new RunId("run-cli-84"));

        CliRuntimeOptions options = CliRuntimeOptions.defaults().withClock(Clock.fixed(T0, ZoneOffset.UTC));

        // 1. Stdout JSON when --out is omitted
        CliInvocation stdoutJson = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-cli-84", "--format", "json");
        assertThat(stdoutJson.exitCode()).isEqualTo(ExitCode.OK);
        JsonNode parsed = JSON.readTree(stdoutJson.out());
        assertThat(parsed.get("metrics").get("totalTokens").asLong()).isEqualTo(600L);

        // 2. Safe workspace-contained --out Markdown file
        CliInvocation fileMd = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-cli-84",
                "--format", "markdown", "--out", "reports/run-cli-84.md");
        assertThat(fileMd.exitCode()).isEqualTo(ExitCode.OK);
        Path insideOut = ws.resolve("reports/run-cli-84.md");
        assertThat(Files.isRegularFile(insideOut)).isTrue();
        assertThat(Files.readString(insideOut, StandardCharsets.UTF_8))
                .contains("# FLOWPILOT Execution Report: run-cli-84")
                .doesNotContain("tok_secret_report_999");

        // 3. Relative workspace traversal escape is always rejected
        CliInvocation traversal = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-cli-84",
                "--out", "../escape-report.md");
        assertThat(traversal.exitCode()).isEqualTo(ExitCode.FAILURE);
        assertThat(Files.exists(tempDir.resolve("escape-report.md"))).isFalse();

        // 4. External absolute path blocked by default, permitted only when --allow-external-out is explicitly passed
        Path externalOut = tempDir.resolve("approved-external-report.json");
        CliInvocation unauthExternal = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-cli-84",
                "--format", "json", "--out", externalOut.toString());
        assertThat(unauthExternal.exitCode()).isEqualTo(ExitCode.FAILURE);
        assertThat(Files.exists(externalOut)).isFalse();

        CliInvocation authExternal = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-cli-84",
                "--format", "json", "--out", externalOut.toString(), "--allow-external-out");
        assertThat(authExternal.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(Files.isRegularFile(externalOut)).isTrue();
        assertThat(JSON.readTree(Files.readString(externalOut, StandardCharsets.UTF_8))
                .get("runId").asText()).isEqualTo("run-cli-84");

        // 5. Unsupported format or missing run ID returns ExitCode.CONFIG_ERROR (2)
        CliInvocation badFormat = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-cli-84", "--format", "xml");
        assertThat(badFormat.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);

        CliInvocation missingRun = runCli(options,
                "report", "--workspace", ws.toString(), "--run", "run-missing");
        assertThat(missingRun.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);

        // Direct API path validation fails closed on traversal
        ReportGenerator direct = new ReportGenerator(
                new SqliteRunRepository(new TransactionManager(new SqliteConnectionManager(config.resolvedDatabaseFile()))),
                new SqliteTaskExecutionRepository(new TransactionManager(new SqliteConnectionManager(config.resolvedDatabaseFile()))),
                new SqliteAuditEventRepository(new TransactionManager(new SqliteConnectionManager(config.resolvedDatabaseFile()))));
        assertThatThrownBy(() -> direct.validateOutputPath(config, Path.of("../bad.json"), true))
                .isInstanceOf(SecurityPolicyException.class);
    }

    private static SeededRun seedRichRun(ProjectConfig config, RunId runId) {
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        new MigrationRunner(cm).migrate();
        TransactionManager tm = new TransactionManager(cm);
        SqliteRunRepository runs = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository tasks = new SqliteTaskExecutionRepository(tm);
        SqliteAuditEventRepository audits = new SqliteAuditEventRepository(tm, new SecretRedactor());

        Instant end = T0.plusMillis(2500);
        runs.save(new RunRepository.RunRecord(
                runId, config.project().id(), "WF-HYBRID-001", ExecutionMode.HYBRID, "FAILED",
                Optional.of(new TaskId("TASK-002")), Optional.empty(), Optional.empty(), T0, end, Optional.of(end)));

        // Task 1: COMPLETED (1 attempt, 0 retries, 180 tokens)
        TaskId t1 = new TaskId("TASK-001");
        tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t1, "PHASE-01", TaskStatus.COMPLETED, 1, 2, Optional.empty(), T0.plusMillis(500)));
        tasks.registerAttempt(new TaskExecutionRepository.AttemptRecord(
                runId.value() + "-att-1", runId, t1, 1, runId.value() + ":TASK-001:1",
                "mock", "a".repeat(64), Optional.empty(), Optional.empty(), 0, T0, Optional.empty()));
        tasks.completeAttempt(runId.value() + "-att-1",
                new AgentOutcome.Success("Done", "ok", new TokenUsage(100, 80)), T0.plusMillis(450));
        tasks.saveVerificationReport(runId.value() + "-ver-1", runId.value() + "-att-1",
                VerificationReport.fromChecks(t1, 1, List.of(CheckResult.pass("file-exists", "ok")), T0.plusMillis(480)));

        // Task 2: FAILED (3 attempts -> 2 retries, 420 tokens, secret in failure text)
        TaskId t2 = new TaskId("TASK-002");
        tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t2, "PHASE-01", TaskStatus.FAILED, 3, 2,
                Optional.of("Failed auth with Authorization: Bearer tok_secret_report_999"),
                end));
        for (int a = 1; a <= 3; a++) {
            String attId = runId.value() + "-att-2-" + a;
            tasks.registerAttempt(new TaskExecutionRepository.AttemptRecord(
                    attId, runId, t2, a, runId.value() + ":TASK-002:" + a,
                    "mock", "b".repeat(64), Optional.empty(), Optional.empty(), 0,
                    T0.plusMillis(600L * a), Optional.empty()));
            tasks.completeAttempt(attId,
                    new AgentOutcome.Success("Ran attempt " + a, "ok", new TokenUsage(100, 40)),
                    T0.plusMillis(600L * a + 200));
            tasks.saveVerificationReport(runId.value() + "-ver-2-" + a, attId,
                    VerificationReport.fromChecks(t2, a,
                            List.of(CheckResult.fail("mvn-test", "Failed with sk-secretReportKey123456")),
                            T0.plusMillis(600L * a + 250)));
        }

        // Task 3: SKIPPED (0 attempts, 0 retries, 0 tokens)
        TaskId t3 = new TaskId("TASK-003");
        tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t3, "PHASE-02", TaskStatus.SKIPPED, 0, 2, Optional.empty(), end));

        return new SeededRun(runs, tasks, audits);
    }

    private record SeededRun(
            RunRepository runs,
            TaskExecutionRepository tasks,
            AuditEventRepository audits
    ) {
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
