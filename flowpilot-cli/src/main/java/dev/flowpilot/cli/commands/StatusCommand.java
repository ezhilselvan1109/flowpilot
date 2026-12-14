package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot status} querying SQLite run and task state repositories and rendering
 * human-readable tables or predictable machine-readable JSON (TASK-081, ADR-012).
 */
@Command(
        name = "status",
        mixinStandardHelpOptions = true,
        description = "Inspect latest or specified workflow run status and task execution states from SQLite."
)
public class StatusCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database file override.")
    private Path databaseOverride;

    @Option(names = "--run", description = "Specific workflow run ID (defaults to latest recorded run).")
    private String runIdOption;

    @Option(names = "--json", description = "Emit run and task statuses as machine-readable JSON.")
    private boolean json;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectConfig config = new ProjectManager().loadProject(root);
            CliSupport.PersistenceBundle persistence =
                    CliSupport.openExistingPersistenceIfPresent(config, databaseOverride, Clock.systemUTC());

            if (persistence == null) {
                if (runIdOption != null && !runIdOption.isBlank()) {
                    throw new ConfigurationException(
                            "Run '" + runIdOption.trim() + "' not found (no state database exists yet).");
                }
                if (json) {
                    Map<String, Object> empty = new LinkedHashMap<>();
                    empty.put("found", false);
                    empty.put("run", null);
                    empty.put("tasks", List.of());
                    out.println(CliSupport.jsonMapper().writeValueAsString(empty));
                } else {
                    out.println("No workflow runs recorded yet.");
                }
                return ExitCode.OK;
            }

            Optional<RunRepository.RunRecord> runOpt;
            if (runIdOption != null && !runIdOption.isBlank()) {
                RunId targetId = CliSupport.parseRunId(runIdOption.trim());
                runOpt = persistence.runRepository().findById(targetId);
                if (runOpt.isEmpty()) {
                    throw new ConfigurationException("Run not found: " + targetId.value());
                }
            } else {
                runOpt = persistence.runRepository().findLatest();
            }

            if (runOpt.isEmpty()) {
                if (json) {
                    Map<String, Object> empty = new LinkedHashMap<>();
                    empty.put("found", false);
                    empty.put("run", null);
                    empty.put("tasks", List.of());
                    out.println(CliSupport.jsonMapper().writeValueAsString(empty));
                } else {
                    out.println("No workflow runs recorded yet.");
                }
                return ExitCode.OK;
            }

            RunRepository.RunRecord run = runOpt.get();
            List<TaskExecutionRepository.TaskRecord> tasks = persistence.taskExecutionRepository()
                    .findTaskExecutionsByRun(run.runId())
                    .stream()
                    .sorted(Comparator.comparing(TaskExecutionRepository.TaskRecord::phase)
                            .thenComparing(t -> t.taskId().value()))
                    .toList();

            if (json) {
                printJson(out, run, tasks);
            } else {
                printTable(out, run, tasks);
            }
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        } catch (IOException ex) {
            err.println("Failed rendering status output: " + CliSupport.redact(ex.getMessage()));
            return ExitCode.FAILURE;
        }
    }

    private static void printTable(
            PrintWriter out,
            RunRepository.RunRecord run,
            List<TaskExecutionRepository.TaskRecord> tasks
    ) {
        out.printf("Run:      %s (%s)%n", run.runId().value(), run.status());
        out.printf("Project:  %s | Workflow: %s | Mode: %s%n",
                run.projectId(), run.workflowId(), run.executionMode());
        out.printf("Current:  %s | Lease: %s%n",
                run.currentTaskId().map(id -> id.value()).orElse("-"),
                run.leaseOwner().orElse("-"));
        out.printf("Started:  %s | Updated: %s | Completed: %s%n",
                run.startedAt(),
                run.updatedAt(),
                run.completedAt().map(Object::toString).orElse("-"));
        if (tasks.isEmpty()) {
            out.println("No task records persisted for this run.");
            return;
        }
        out.printf("%-10s %-9s %-23s %-8s %-11s %s%n",
                "TASK", "PHASE", "STATUS", "ATTEMPTS", "MAX RETRIES", "LAST ERROR");
        for (TaskExecutionRepository.TaskRecord task : tasks) {
            String errSummary = task.lastError()
                    .map(CliSupport::redact)
                    .map(s -> s.replaceAll("\\s+", " ").trim())
                    .orElse("-");
            out.printf("%-10s %-9s %-23s %-8d %-11d %s%n",
                    task.taskId().value(),
                    task.phase(),
                    task.status(),
                    task.attemptCount(),
                    task.maxRetries(),
                    errSummary);
        }
    }

    private static void printJson(
            PrintWriter out,
            RunRepository.RunRecord run,
            List<TaskExecutionRepository.TaskRecord> tasks
    ) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("found", true);
        root.put("runId", run.runId().value());
        root.put("projectId", run.projectId());
        root.put("workflowId", run.workflowId());
        root.put("executionMode", run.executionMode().name());
        root.put("status", run.status());
        root.put("currentTaskId", run.currentTaskId().map(id -> id.value()).orElse(null));
        root.put("leaseOwner", run.leaseOwner().orElse(null));
        root.put("leaseExpiresAt", run.leaseExpiresAt().map(Object::toString).orElse(null));
        root.put("startedAt", run.startedAt().toString());
        root.put("updatedAt", run.updatedAt().toString());
        root.put("completedAt", run.completedAt().map(Object::toString).orElse(null));

        int completed = 0;
        int failed = 0;
        int skipped = 0;
        int paused = 0;
        List<Map<String, Object>> taskNodes = new ArrayList<>(tasks.size());
        for (TaskExecutionRepository.TaskRecord task : tasks) {
            if (task.status() == TaskStatus.COMPLETED) {
                completed++;
            } else if (task.status() == TaskStatus.FAILED) {
                failed++;
            } else if (task.status() == TaskStatus.SKIPPED) {
                skipped++;
            } else if (task.status() == TaskStatus.PAUSED
                    || task.status() == TaskStatus.PAUSED_FOR_INTERVENTION
                    || task.status() == TaskStatus.WAITING_FOR_APPROVAL) {
                paused++;
            }
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("taskId", task.taskId().value());
            t.put("phase", task.phase());
            t.put("status", task.status().name());
            t.put("attemptCount", task.attemptCount());
            t.put("maxRetries", task.maxRetries());
            t.put("lastError", task.lastError().map(CliSupport::redact).orElse(null));
            t.put("updatedAt", task.updatedAt().toString());
            taskNodes.add(t);
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("total", tasks.size());
        counts.put("completed", completed);
        counts.put("failed", failed);
        counts.put("skipped", skipped);
        counts.put("pausedOrWaiting", paused);
        root.put("summary", counts);
        root.put("tasks", taskNodes);

        out.println(CliSupport.jsonMapper().writeValueAsString(root));
    }
}
