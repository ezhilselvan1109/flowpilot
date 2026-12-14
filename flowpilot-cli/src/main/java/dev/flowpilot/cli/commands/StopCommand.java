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
 * CLI subcommand {@code flowpilot stop} terminating an active or interrupted workflow run safely,
 * releasing active run leases, and preserving execution history (TASK-082, ADR-012).
 */
@Command(
        name = "stop",
        mixinStandardHelpOptions = true,
        description = "Stop a workflow run safely, release active leases, and preserve execution history."
)
public class StopCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database override.")
    private Path databaseOverride;

    @Option(names = "--run", required = true, description = "Target workflow run ID.")
    private String runIdOption;

    public StopCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public StopCommand(CliRuntimeOptions runtimeOptions) {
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
            boolean stopped = controlEngine.stop(runId);
            if (!stopped) {
                err.printf("Run %s is already stopped or completed.%n", runId.value());
                return ExitCode.FAILURE;
            }
            out.printf("Stopped workflow run %s cleanly and released any active lease.%n", runId.value());
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        }
    }
}
