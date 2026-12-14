package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.workflow.ApprovalManager;
import dev.flowpilot.engine.workflow.ApprovalRequest;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowParser;
import dev.flowpilot.engine.workflow.WorkflowValidator;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot plan} computing and rendering the topologically ordered task execution
 * plan and effective approval gates for a selected workflow (TASK-081, ADR-012).
 */
@Command(
        name = "plan",
        mixinStandardHelpOptions = true,
        description = "Display the topologically sorted task execution plan and approval gates for a workflow."
)
public class PlanCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--workflow", description = "Workspace-relative workflow YAML path (defaults to project.yaml default).")
    private String workflowPath;

    @Option(names = "--json", description = "Emit execution plan as machine-readable JSON.")
    private boolean json;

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
            WorkflowDefinition workflow = new WorkflowParser().parse(config, targetWorkflow);
            WorkflowValidator validator = new WorkflowValidator();
            validator.validateWithProject(workflow, config, taskGraph);

            List<TaskDefinition> plannedTasks = validator.resolveTasks(workflow, taskGraph);
            ApprovalManager approvalEvaluator = readOnlyApprovalEvaluator();

            if (json) {
                printJson(out, workflow, targetWorkflow, plannedTasks, approvalEvaluator);
            } else {
                printTable(out, workflow, targetWorkflow, plannedTasks, approvalEvaluator);
            }
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        } catch (IOException ex) {
            err.println("Failed rendering JSON plan: " + CliSupport.redact(ex.getMessage()));
            return ExitCode.FAILURE;
        }
    }

    private static void printTable(
            PrintWriter out,
            WorkflowDefinition workflow,
            String workflowPath,
            List<TaskDefinition> plannedTasks,
            ApprovalManager approvalEvaluator
    ) {
        out.printf("Workflow Plan: %s (%s) [%s, approval=%s]%n",
                workflow.workflowId(), workflow.workflowName(), workflowPath, workflow.approvalPolicy().mode());
        if (plannedTasks.isEmpty()) {
            out.println("No tasks selected by workflow.");
            return;
        }
        out.printf("%-4s %-10s %-9s %-8s %-9s %-8s %-20s %s%n",
                "#", "TASK", "PHASE", "PRIORITY", "MODE", "APPROVAL", "DEPENDS ON", "TITLE");
        for (int i = 0; i < plannedTasks.size(); i++) {
            TaskDefinition task = plannedTasks.get(i);
            boolean gate = approvalEvaluator.requiresHumanApproval(task, workflow);
            String deps = task.dependencies().isEmpty()
                    ? "-"
                    : task.dependencies().stream().map(TaskId::value).collect(Collectors.joining(","));
            out.printf("%-4d %-10s %-9s %-8s %-9s %-8s %-20s %s%n",
                    i + 1,
                    task.id().value(),
                    task.phase(),
                    task.priority(),
                    task.executionMode(),
                    gate ? "REQUIRED" : "AUTO",
                    deps,
                    CliSupport.redact(task.title()));
        }
    }

    private static void printJson(
            PrintWriter out,
            WorkflowDefinition workflow,
            String workflowPath,
            List<TaskDefinition> plannedTasks,
            ApprovalManager approvalEvaluator
    ) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("workflowId", workflow.workflowId());
        root.put("workflowName", workflow.workflowName());
        root.put("workflowPath", workflowPath);
        root.put("approvalMode", workflow.approvalPolicy().mode().name());
        root.put("totalTasks", plannedTasks.size());

        List<Map<String, Object>> steps = new ArrayList<>(plannedTasks.size());
        for (int i = 0; i < plannedTasks.size(); i++) {
            TaskDefinition task = plannedTasks.get(i);
            boolean gate = approvalEvaluator.requiresHumanApproval(task, workflow);
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("order", i + 1);
            step.put("taskId", task.id().value());
            step.put("title", CliSupport.redact(task.title()));
            step.put("phase", task.phase());
            step.put("priority", task.priority().name());
            step.put("executionMode", task.executionMode().name());
            step.put("approvalRequired", gate);
            step.put("dependencies", task.dependencies().stream().map(TaskId::value).toList());
            steps.add(step);
        }
        root.put("tasks", steps);
        out.println(CliSupport.jsonMapper().writeValueAsString(root));
    }

    private static ApprovalManager readOnlyApprovalEvaluator() {
        TaskExecutionRepository noOpTasks = new TaskExecutionRepository() {
            @Override
            public void saveTaskExecution(TaskRecord taskExecution) {
                throw new UnsupportedOperationException("Read-only plan evaluator");
            }

            @Override
            public Optional<TaskRecord> findTaskExecution(RunId runId, TaskId taskId) {
                return Optional.empty();
            }

            @Override
            public List<TaskRecord> findTaskExecutionsByRun(RunId runId) {
                return List.of();
            }

            @Override
            public void registerAttempt(AttemptRecord attempt) {
                throw new UnsupportedOperationException("Read-only plan evaluator");
            }

            @Override
            public void completeAttempt(String attemptId, dev.flowpilot.domain.model.AgentOutcome outcome,
                    java.time.Instant finishedAt) {
                throw new UnsupportedOperationException("Read-only plan evaluator");
            }

            @Override
            public List<AttemptRecord> findAttempts(RunId runId, TaskId taskId) {
                return List.of();
            }

            @Override
            public void saveVerificationReport(String reportId, String attemptId,
                    dev.flowpilot.domain.model.VerificationReport report) {
                throw new UnsupportedOperationException("Read-only plan evaluator");
            }

            @Override
            public List<dev.flowpilot.domain.model.VerificationReport> findVerificationReports(
                    RunId runId, TaskId taskId) {
                return List.of();
            }

            @Override
            public void saveApprovalDecision(ApprovalRecord approval) {
                throw new UnsupportedOperationException("Read-only plan evaluator");
            }

            @Override
            public List<ApprovalRecord> findApprovalsByRun(RunId runId) {
                return List.of();
            }
        };
        AuditEventRepository noOpAudits = new AuditEventRepository() {
            @Override
            public void append(AuditEventRecord event) {
                throw new UnsupportedOperationException("Read-only plan evaluator");
            }

            @Override
            public List<AuditEventRecord> findByRunId(RunId runId) {
                return List.of();
            }

            @Override
            public List<AuditEventRecord> findByRunIdAndTaskId(RunId runId, TaskId taskId) {
                return List.of();
            }
        };
        return new ApprovalManager(
                noOpTasks,
                noOpAudits,
                (ApprovalRequest req) -> {
                    throw new UnsupportedOperationException("Read-only plan evaluator");
                },
                Clock.systemUTC());
    }
}
