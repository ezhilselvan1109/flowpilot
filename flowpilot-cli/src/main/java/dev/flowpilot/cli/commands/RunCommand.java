package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.engine.workflow.ApprovalChannel;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowParser;
import dev.flowpilot.engine.workflow.WorkflowRunRequest;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot run} executing a workflow sequentially through
 * {@link DefaultWorkflowEngine} with graceful SIGINT shutdown lease cleanup (TASK-082, ADR-012).
 */
@Command(
        name = "run",
        mixinStandardHelpOptions = true,
        description = "Execute a FLOWPILOT workflow sequentially with independent verification and lease safety."
)
public class RunCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database override.")
    private Path databaseOverride;

    @Option(names = "--workflow", description = "Workspace-relative workflow YAML path.")
    private String workflowPath;

    @Option(names = "--mode", description = "Override execution mode: ${COMPLETION-CANDIDATES}.")
    private ExecutionMode mode;

    @Option(names = "--adapter", description = "Preferred agent adapter ID override (e.g., mock, antigravity-cli).")
    private String adapter;

    @Option(names = "--from-task", description = "Start workflow execution from this task ID.")
    private String fromTask;

    @Option(names = "--run", description = "Optional explicit run ID.")
    private String runIdOption;

    @Option(names = "--owner", description = "Explicit run lease owner ID.")
    private String ownerIdOption;

    @Option(names = "--non-interactive", description = "Never block on stdin for manual approval prompts.")
    private boolean nonInteractive;

    public RunCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public RunCommand(CliRuntimeOptions runtimeOptions) {
        this.runtimeOptions = Objects.requireNonNull(runtimeOptions, "runtimeOptions must not be null");
    }

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectConfig config = new ProjectManager().loadProject(root);
            TaskGraph taskGraph = new TaskManager().loadTaskGraph(config);

            String targetWorkflow = (workflowPath != null && !workflowPath.isBlank())
                    ? workflowPath.trim()
                    : config.defaults().workflow();
            WorkflowDefinition parsedWorkflow = new WorkflowParser().parse(config, targetWorkflow);
            WorkflowDefinition effectiveWorkflow =
                    CliEngineContext.applyExecutionOverrides(parsedWorkflow, taskGraph, mode, fromTask);

            CliSupport.PersistenceBundle persistence =
                    CliSupport.openPersistence(config, databaseOverride, runtimeOptions.clock());

            ApprovalChannel approvalChannel =
                    CliEngineContext.createApprovalChannel(out, nonInteractive, runtimeOptions);
            DefaultWorkflowEngine engine = CliEngineContext.createWorkflowEngine(
                    config, effectiveWorkflow, persistence, approvalChannel, adapter, runtimeOptions);

            RunId runId = (runIdOption != null && !runIdOption.isBlank())
                    ? CliSupport.parseRunId(runIdOption.trim())
                    : RunId.generate();
            String ownerId = (ownerIdOption != null && !ownerIdOption.isBlank())
                    ? ownerIdOption.trim()
                    : CliEngineContext.generateOwnerId("run");

            WorkflowRunRequest request = WorkflowRunRequest.of(
                            effectiveWorkflow,
                            taskGraph,
                            config.workspaceRoot(),
                            config.project().id(),
                            ownerId)
                    .withRunId(runId)
                    .withInterventionListeners(List.of(CliEngineContext.printingInterventionListener(err)));

            Thread shutdownHook = CliEngineContext.registerShutdownHook(
                    engine, persistence, runId, ownerId, runtimeOptions);
            WorkflowRunResult result;
            try {
                result = engine.execute(request);
            } finally {
                CliEngineContext.deregisterShutdownHookSafely(shutdownHook);
            }

            out.printf("Run %s finished with status %s (completed=%d, skipped=%d, failed=%d)%n",
                    result.runId().value(),
                    result.finalStatus(),
                    result.completedCount(),
                    result.skippedCount(),
                    result.failedCount());
            result.haltedTaskId().ifPresent(id -> out.printf("  Halted Task: %s%n", id.value()));
            result.failureReason().ifPresent(r -> out.printf("  Reason: %s%n", CliSupport.redact(r)));

            return CliEngineContext.mapRunResultToExitCode(result);
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        }
    }
}
