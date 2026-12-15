package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.engine.workflow.ApprovalChannel;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowParser;
import dev.flowpilot.engine.workflow.WorkflowResumeRequest;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot resume} recovering from a checkpoint or human intervention pause
 * with lease protection, optional {@code --force-claim}, optional {@code --reset-retries}, and
 * graceful shutdown lease cleanup (TASK-082, ADR-012).
 */
@Command(
        name = "resume",
        mixinStandardHelpOptions = true,
        description = "Resume a paused, interrupted, or intervened workflow run from its SQLite checkpoint."
)
public class ResumeCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database override.")
    private Path databaseOverride;

    @Option(names = "--run", required = true, description = "Run ID to resume.")
    private String runIdOption;

    @Option(names = "--workflow", description = "Workspace-relative workflow YAML path.")
    private String workflowPath;

    @Option(names = "--adapter", description = "Preferred agent adapter ID override.")
    private String adapter;

    @Option(names = "--owner", description = "Explicit run lease owner ID.")
    private String ownerIdOption;

    @Option(names = "--force-claim", description = "Claim a stale lease lacking expiration metadata.")
    private boolean forceClaim;

    @Option(names = "--reset-retries", description = "Replenish retry budget for intervened tasks while preserving history.")
    private boolean resetRetries;

    @Option(names = "--note", description = "Operator remediation note recorded in audit events.")
    private String remediationNote;

    @Option(names = "--non-interactive", description = "Never block waiting for stdin approval prompts.")
    private boolean nonInteractive;

    public ResumeCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public ResumeCommand(CliRuntimeOptions runtimeOptions) {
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
            WorkflowDefinition baseWorkflow = new WorkflowParser().parse(config, targetWorkflow);

            CliSupport.PersistenceBundle persistence = CliSupport.openExistingPersistenceIfPresent(
                    config, databaseOverride, runtimeOptions.clock());
            if (persistence == null) {
                throw new ConfigurationException(
                        "Cannot resume run '" + runIdOption + "': state database does not exist yet.");
            }

            RunId runId = CliSupport.parseRunId(runIdOption.trim());
            WorkflowDefinition workflow = baseWorkflow;
            if (workflowPath == null || workflowPath.isBlank()) {
                workflow = persistence.runRepository().findById(runId)
                        .filter(existing -> !existing.executionMode().name().equals(
                                baseWorkflow.approvalPolicy().mode().name()))
                        .map(existing -> CliEngineContext.applyExecutionOverrides(
                                baseWorkflow, taskGraph, existing.executionMode(), null))
                        .orElse(baseWorkflow);
            }
            String ownerId = (ownerIdOption != null && !ownerIdOption.isBlank())
                    ? ownerIdOption.trim()
                    : CliEngineContext.generateOwnerId("resume");

            ApprovalChannel approvalChannel =
                    CliEngineContext.createApprovalChannel(out, nonInteractive, runtimeOptions);
            DefaultWorkflowEngine engine = CliEngineContext.createWorkflowEngine(
                    config, workflow, persistence, approvalChannel, adapter, runtimeOptions);

            WorkflowResumeRequest request = WorkflowResumeRequest.of(
                            runId,
                            workflow,
                            taskGraph,
                            config.workspaceRoot(),
                            ownerId)
                    .withForceClaim(forceClaim)
                    .withResetRetries(resetRetries)
                    .withInterventionListeners(List.of(CliEngineContext.printingInterventionListener(err)));
            if (remediationNote != null && !remediationNote.isBlank()) {
                request = request.withRemediationNote(remediationNote.trim());
            }

            Thread shutdownHook = CliEngineContext.registerShutdownHook(
                    engine, persistence, runId, ownerId, runtimeOptions);
            WorkflowRunResult result;
            try {
                result = engine.resume(request);
            } finally {
                CliEngineContext.deregisterShutdownHookSafely(shutdownHook);
            }

            out.printf("Resumed run %s finished with status %s (completed=%d, skipped=%d, failed=%d)%n",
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
