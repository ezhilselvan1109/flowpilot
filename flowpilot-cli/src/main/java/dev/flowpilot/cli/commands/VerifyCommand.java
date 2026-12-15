package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.engine.security.SecurityPolicyEnforcer;
import dev.flowpilot.engine.verification.DefaultVerificationEngine;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot verify} running independent verification checks against one or all
 * tasks in the workspace under strict {@link SecurityPolicyEnforcer} enforcement (TASK-082, ADR-009, ADR-010).
 */
@Command(
        name = "verify",
        mixinStandardHelpOptions = true,
        description = "Execute standalone independent verification checks using configured security policies."
)
public class VerifyCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--task", description = "Specific task ID to verify (defaults to all tasks in DAG).")
    private String taskIdOption;

    @Option(names = "--attempt", defaultValue = "1", description = "Attempt ordinal stamped onto VerificationReport.")
    private int attemptNumber;

    @Option(names = "--timeout-seconds", defaultValue = "120", description = "Per-command timeout in seconds.")
    private long timeoutSeconds;

    public VerifyCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public VerifyCommand(CliRuntimeOptions runtimeOptions) {
        this.runtimeOptions = Objects.requireNonNull(runtimeOptions, "runtimeOptions must not be null");
    }

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            if (attemptNumber < 1) {
                throw new ConfigurationException("--attempt must be >= 1");
            }
            if (timeoutSeconds < 1) {
                throw new ConfigurationException("--timeout-seconds must be >= 1");
            }

            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectConfig config = new ProjectManager().loadProject(root);
            TaskGraph taskGraph = new TaskManager().loadTaskGraph(config);

            List<TaskDefinition> targets;
            if (taskIdOption != null && !taskIdOption.isBlank()) {
                TaskId targetId = new TaskId(taskIdOption.trim());
                TaskDefinition task = taskGraph.findTask(targetId)
                        .orElseThrow(() -> new ConfigurationException(
                                "Task not found in task graph: " + targetId.value()));
                targets = List.of(task);
            } else {
                targets = taskGraph.orderedTasks();
            }

            if (targets.isEmpty()) {
                out.println("No tasks found to verify.");
                return ExitCode.OK;
            }

            SecurityPolicyEnforcer securityEnforcer =
                    SecurityPolicyEnforcer.fromProjectConfig(config, CliSupport.redactor());
            DefaultVerificationEngine verificationEngine = securityEnforcer.createVerificationEngine(
                    Duration.ofSeconds(timeoutSeconds), runtimeOptions.clock());

            boolean allPassed = true;
            for (TaskDefinition task : targets) {
                VerificationReport report = verificationEngine.verify(
                        task, attemptNumber, config.workspaceRoot());
                out.printf("[%s] %s (%d check(s))%n",
                        report.passed() ? "PASS" : "FAIL",
                        task.id().value(),
                        report.checks().size());
                for (CheckResult check : report.checks()) {
                    out.printf("  - [%s] %s: %s%n",
                            check.passed() ? "OK" : "FAIL",
                            CliSupport.redact(check.checkName()),
                            CliSupport.redact(check.details()));
                }
                if (!report.passed()) {
                    allPassed = false;
                }
            }

            return allPassed ? ExitCode.OK : ExitCode.FAILURE;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        }
    }
}
