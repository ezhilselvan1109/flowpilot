package dev.flowpilot.cli.commands;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.cli.FlowpilotCli;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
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
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class WorkspaceCliCommandsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-14T18:45:00Z");

    @Test
    void initAndValidateSucceedOnFreshWorkspaceAndProtectExistingFiles(@TempDir Path tempDir) throws IOException {
        Path workspace = tempDir.resolve("fresh-app");

        CliInvocation initResult = runCli("init", "--workspace", workspace.toString(), "--project-id", "fresh-app");
        assertThat(initResult.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(initResult.out()).contains("Initialized FLOWPILOT project 'fresh-app'");
        assertThat(Files.isRegularFile(workspace.resolve(".flowpilot/project.yaml"))).isTrue();
        assertThat(Files.isRegularFile(workspace.resolve(".flowpilot/rules/coding-standards.md"))).isTrue();
        assertThat(Files.isRegularFile(workspace.resolve(".flowpilot/templates/prompt-template.md"))).isTrue();
        assertThat(Files.isRegularFile(workspace.resolve("workflows/hybrid.yaml"))).isTrue();

        // Validate newly initialized workspace
        CliInvocation validateOk = runCli("validate", "--workspace", workspace.toString());
        assertThat(validateOk.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(validateOk.out()).contains("Validation PASSED for project 'fresh-app'");

        // Preserve user-customized files when re-running init without --force
        Path customRule = workspace.resolve(".flowpilot/rules/coding-standards.md");
        Files.writeString(customRule, "# User Customized Rule\n", StandardCharsets.UTF_8);

        CliInvocation initWithoutForce = runCli("init", "--workspace", workspace.toString());
        assertThat(initWithoutForce.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);
        assertThat(initWithoutForce.err()).contains("already exists");
        assertThat(Files.readString(customRule, StandardCharsets.UTF_8)).isEqualTo("# User Customized Rule\n");

        CliInvocation initWithForce = runCli("init", "--workspace", workspace.toString(), "--force", "--mode", "AUTOMATIC");
        assertThat(initWithForce.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(initWithForce.out()).contains("mode=AUTOMATIC");
    }

    @Test
    void validateReturnsExitCode2OnMissingConfigInvalidWorkflowAndCyclicDag(@TempDir Path tempDir) throws IOException {
        // 1. Missing configuration
        CliInvocation missingConfig = runCli("validate", "--workspace", tempDir.toString());
        assertThat(missingConfig.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);
        assertThat(missingConfig.err()).contains("Project configuration file not found");

        // 2. Cyclic DAG returns exit code 2
        Path cycleWs = tempDir.resolve("cycle-ws");
        assertThat(runCli("init", "--workspace", cycleWs.toString()).exitCode()).isEqualTo(ExitCode.OK);
        writeTask(cycleWs, "phase-01", "TASK-001", "First", "PHASE-01", "HIGH", "AUTOMATIC", "[\"TASK-002\"]");
        writeTask(cycleWs, "phase-01", "TASK-002", "Second", "PHASE-01", "HIGH", "AUTOMATIC", "[\"TASK-001\"]");

        CliInvocation cycleResult = runCli("validate", "--workspace", cycleWs.toString());
        assertThat(cycleResult.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);
        assertThat(cycleResult.err()).contains("Circular dependency");

        // 3. Invalid workflow YAML returns exit code 2
        Path badWfWs = tempDir.resolve("bad-wf-ws");
        assertThat(runCli("init", "--workspace", badWfWs.toString()).exitCode()).isEqualTo(ExitCode.OK);
        Files.writeString(badWfWs.resolve("workflows/broken.yaml"), "unknown_field: true\n", StandardCharsets.UTF_8);

        CliInvocation badWfResult = runCli("validate", "--workspace", badWfWs.toString());
        assertThat(badWfResult.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);
        assertThat(badWfResult.err()).isNotBlank();
    }

    @Test
    void planDisplaysTopologicalOrderAndApprovalGatesInTableAndJson(@TempDir Path tempDir) throws Exception {
        Path workspace = tempDir.resolve("plan-ws");
        assertThat(runCli("init", "--workspace", workspace.toString()).exitCode()).isEqualTo(ExitCode.OK);

        writeTask(workspace, "phase-01", "TASK-001", "Setup foundation", "PHASE-01", "HIGH", "AUTOMATIC", "[]");
        writeTask(workspace, "phase-01", "TASK-002", "Critical migration", "PHASE-01", "CRITICAL", "AUTOMATIC", "[\"TASK-001\"]");
        writeTask(workspace, "phase-02", "TASK-003", "Manual review", "PHASE-02", "MEDIUM", "MANUAL", "[\"TASK-001\"]");

        CliInvocation tablePlan = runCli(
                "plan", "--workspace", workspace.toString(), "--workflow", "workflows/hybrid.yaml");
        assertThat(tablePlan.exitCode()).isEqualTo(ExitCode.OK);
        String out = tablePlan.out();
        assertThat(out).contains("WF-HYBRID-001");
        assertThat(out.indexOf("TASK-001")).isLessThan(out.indexOf("TASK-002"));
        assertThat(out.indexOf("TASK-001")).isLessThan(out.indexOf("TASK-003"));
        assertThat(out).contains("AUTO").contains("REQUIRED");

        CliInvocation jsonPlan = runCli("plan", "--workspace", workspace.toString(), "--json");
        assertThat(jsonPlan.exitCode()).isEqualTo(ExitCode.OK);
        JsonNode root = JSON.readTree(jsonPlan.out());
        assertThat(root.get("workflowId").asText()).isEqualTo("WF-HYBRID-001");
        assertThat(root.get("totalTasks").asInt()).isEqualTo(3);
        assertThat(root.get("tasks").get(0).get("taskId").asText()).isEqualTo("TASK-001");
        assertThat(root.get("tasks").get(0).get("approvalRequired").asBoolean()).isFalse();
        assertThat(root.get("tasks").get(1).get("approvalRequired").asBoolean()).isTrue();
    }

    @Test
    void statusQueriesSqliteForLatestAndExplicitRunsWithJsonAndSecretRedaction(@TempDir Path tempDir)
            throws Exception {
        Path workspace = tempDir.resolve("status-ws");
        assertThat(runCli("init", "--workspace", workspace.toString()).exitCode()).isEqualTo(ExitCode.OK);

        // No database/runs yet
        CliInvocation emptyStatus = runCli("status", "--workspace", workspace.toString());
        assertThat(emptyStatus.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(emptyStatus.out()).contains("No workflow runs recorded yet");

        CliInvocation missingExplicit = runCli("status", "--workspace", workspace.toString(), "--run", "run-does-not-exist");
        assertThat(missingExplicit.exitCode()).isEqualTo(ExitCode.CONFIG_ERROR);

        // Seed two runs into SQLite via existing repositories
        ProjectConfig config = new ProjectManager().loadProject(workspace);
        SqliteConnectionManager cm = new SqliteConnectionManager(config.resolvedDatabaseFile());
        new MigrationRunner(cm).migrate();
        TransactionManager tm = new TransactionManager(cm);
        SqliteRunRepository runRepo = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);

        RunId run1 = new RunId("run-101");
        runRepo.save(new RunRepository.RunRecord(
                run1, "status-ws", "WF-HYBRID-001", ExecutionMode.HYBRID, "COMPLETED",
                Optional.empty(), Optional.empty(), Optional.empty(), T0, T0.plusSeconds(10), Optional.of(T0.plusSeconds(10))));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                run1, new TaskId("TASK-001"), "PHASE-01", TaskStatus.COMPLETED, 1, 2, Optional.empty(), T0.plusSeconds(10)));

        RunId run2 = new RunId("run-102");
        runRepo.save(new RunRepository.RunRecord(
                run2, "status-ws", "WF-HYBRID-001", ExecutionMode.HYBRID, "PAUSED_FOR_INTERVENTION",
                Optional.of(new TaskId("TASK-002")), Optional.empty(), Optional.empty(),
                T0.plusSeconds(20), T0.plusSeconds(35), Optional.empty()));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                run2, new TaskId("TASK-001"), "PHASE-01", TaskStatus.COMPLETED, 1, 2, Optional.empty(), T0.plusSeconds(25)));
        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                run2, new TaskId("TASK-002"), "PHASE-01", TaskStatus.PAUSED_FOR_INTERVENTION, 3, 2,
                Optional.of("Verification failed with Authorization: Bearer secret_status_token_123"),
                T0.plusSeconds(35)));

        // Latest run table output
        CliInvocation latestTable = runCli("status", "--workspace", workspace.toString());
        assertThat(latestTable.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(latestTable.out())
                .contains("run-102")
                .contains("PAUSED_FOR_INTERVENTION")
                .contains("TASK-002")
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("secret_status_token_123");

        // Explicit run in JSON format
        CliInvocation explicitJson = runCli("status", "--workspace", workspace.toString(), "--run", "run-101", "--json");
        assertThat(explicitJson.exitCode()).isEqualTo(ExitCode.OK);
        JsonNode json = JSON.readTree(explicitJson.out());
        assertThat(json.get("found").asBoolean()).isTrue();
        assertThat(json.get("runId").asText()).isEqualTo("run-101");
        assertThat(json.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(json.get("summary").get("completed").asInt()).isEqualTo(1);
        assertThat(json.get("tasks")).hasSize(1);
    }

    private static void writeTask(
            Path workspace,
            String phaseDir,
            String id,
            String title,
            String phase,
            String priority,
            String mode,
            String depsYaml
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
                max_retries: 2
                ---

                # Objective
                Execute %s.

                # Expected Files
                - README.md

                # Verification Commands
                - java -version
                """.formatted(id, title, phase, priority, depsYaml, mode, id);
        Files.writeString(dir.resolve(id + ".md"), content, StandardCharsets.UTF_8);
    }

    private static CliInvocation runCli(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cmd = FlowpilotCli.createCommandLine()
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true));
        int exitCode = cmd.execute(args);
        return new CliInvocation(exitCode, out.toString(), err.toString());
    }

    private record CliInvocation(int exitCode, String out, String err) {
    }
}
