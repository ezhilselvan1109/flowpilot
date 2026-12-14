package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.RunId;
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
 * CLI subcommand {@code flowpilot pause} delegating run checkpoint pausing to
 * {@link DefaultWorkflowEngine#pause(RunId)} (TASK-082, ADR-012).
 */
@Command(
        name = "pause",
        mixinStandardHelpOptions = true,
        description = "Pause an active or interrupted workflow run while preserving its checkpoint."
)
public class PauseCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database override.")
    private Path databaseOverride;

    @Option(names = "--run", required = true, description = "Target workflow run ID.")
    private String runIdOption;

    public PauseCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public PauseCommand(CliRuntimeOptions runtimeOptions) {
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
                throw new ConfigurationException("Run not found (state database missing): " + runIdOption);
            }

            RunId runId = CliSupport.parseRunId(runIdOption.trim());
            if (persistence.runRepository().findById(runId).isEmpty()) {
                throw new ConfigurationException("Run not found: " + runId.value());
            }

            DefaultWorkflowEngine controlEngine = CliEngineContext.createControlEngine(persistence, runtimeOptions);
            boolean paused = controlEngine.pause(runId);
            if (!paused) {
                err.printf("Run %s cannot be paused in its current state.%n", runId.value());
                return ExitCode.FAILURE;
            }
            out.printf("Paused workflow run %s (checkpoint preserved).%n", runId.value());
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        }
    }
}
