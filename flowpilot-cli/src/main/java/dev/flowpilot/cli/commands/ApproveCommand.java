package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot approve --run <id> --task <id>} persisting explicit operator approval
 * via {@link dev.flowpilot.engine.workflow.ApprovalManager} for non-interactive/resumable gates
 * (TASK-082, ADR-012).
 */
@Command(
        name = "approve",
        mixinStandardHelpOptions = true,
        description = "Record explicit operator approval for a task in a workflow run."
)
public class ApproveCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database override.")
    private Path databaseOverride;

    @Option(names = "--run", required = true, description = "Target workflow run ID.")
    private String runIdOption;

    @Option(names = "--task", required = true, description = "Target task ID.")
    private String taskIdOption;

    @Option(names = "--by", defaultValue = "cli-operator", description = "Approver identity recorded in audit.")
    private String approver;

    @Option(names = "--comment", defaultValue = "Approved via flowpilot approve", description = "Approval rationale.")
    private String comment;

    public ApproveCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public ApproveCommand(CliRuntimeOptions runtimeOptions) {
        this.runtimeOptions = Objects.requireNonNull(runtimeOptions, "runtimeOptions must not be null");
    }

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectConfig config = new ProjectManager().loadProject(root);
            CliSupport.PersistenceBundle persistence = CliSupport.openExistingPersistenceIfPresent(
                    config, databaseOverride, runtimeOptions.clock());
            if (persistence == null) {
                throw new ConfigurationException(
                        "Cannot approve task '" + taskIdOption + "': state database does not exist yet.");
            }

            RunId runId = CliSupport.parseRunId(runIdOption.trim());
            TaskId taskId = new TaskId(taskIdOption.trim());
            if (persistence.runRepository().findById(runId).isEmpty()) {
                throw new ConfigurationException("Run not found: " + runId.value());
            }

            DefaultWorkflowEngine controlEngine = CliEngineContext.createControlEngine(persistence, runtimeOptions);
            TaskExecutionRepository.ApprovalRecord record = controlEngine.approvalManager()
                    .recordExplicitApproval(runId, taskId, approver, comment);

            out.printf("Recorded approval %s (%s) for run %s task %s by %s%n",
                    record.approvalId(),
                    record.decision(),
                    runId.value(),
                    taskId.value(),
                    record.decidedBy());
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        }
    }
}
