package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.task.TaskGraph;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Validates semantic invariants and workspace/{@link TaskGraph} references of a {@link WorkflowDefinition}
 * (DOC-310, TASK-041).
 */
public class WorkflowValidator {

    private static final Set<String> SUPPORTED_EXECUTION_STRATEGIES = Set.of(
            "SEQUENTIAL_DAG",
            "STRICT_SEQUENTIAL_DAG",
            "SEQUENTIAL",
            "MANUAL",
            "AUTOMATIC",
            "HYBRID"
    );

    /**
     * Validates standalone workflow policy constraints.
     *
     * @param workflow parsed workflow definition
     * @throws ConfigurationException if any policy value is unsupported or inconsistent
     */
    public void validate(WorkflowDefinition workflow) {
        if (workflow == null) {
            throw new ConfigurationException("workflow must not be null");
        }

        ExecutionStrategy strategy = workflow.executionStrategy();
        String normalizedStrategy = strategy.type().trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_EXECUTION_STRATEGIES.contains(normalizedStrategy)) {
            throw new ConfigurationException(
                    "Unsupported execution_strategy.type: " + strategy.type());
        }

        RetryPolicy retry = workflow.retryPolicy();
        if (retry.maxRetries() < 0) {
            throw new ConfigurationException("retry_policy.max_retries must be >= 0");
        }

        TimeoutPolicy timeout = workflow.timeoutPolicy();
        timeout.maxTotalRunSeconds().ifPresent(total -> {
            if (total < timeout.defaultTaskTimeoutSeconds()) {
                throw new ConfigurationException(
                        "timeout_policy.max_total_run_seconds (" + total
                                + ") must be >= default_task_timeout_seconds ("
                                + timeout.defaultTaskTimeoutSeconds() + ")");
            }
        });
    }

    /**
     * Validates a workflow definition against a loaded {@link TaskGraph}, ensuring every referenced
     * phase and task identifier exists in the graph.
     *
     * @param workflow  parsed workflow definition
     * @param taskGraph loaded and DAG-validated task graph
     * @throws ConfigurationException if any workflow policy or phase/task reference is invalid
     */
    public void validateAgainstTaskGraph(WorkflowDefinition workflow, TaskGraph taskGraph) {
        validate(workflow);
        Objects.requireNonNull(taskGraph, "taskGraph must not be null");

        TaskDependenciesPolicy deps = workflow.taskDependencies();
        Set<String> availablePhases = taskGraph.phases();
        for (String phase : deps.includePhases()) {
            if (!availablePhases.contains(phase)) {
                throw new ConfigurationException(
                        "Workflow '" + workflow.workflowId()
                                + "' references unknown phase in task_dependencies.include_phases: " + phase);
            }
        }

        for (String rawTaskId : deps.includeTasks()) {
            TaskId taskId = parseTaskId(workflow.workflowId(), rawTaskId);
            if (!taskGraph.contains(taskId)) {
                throw new ConfigurationException(
                        "Workflow '" + workflow.workflowId()
                                + "' references unknown task ID in task_dependencies.include_tasks: "
                                + taskId.value());
            }
        }

        if ((!deps.includePhases().isEmpty() || !deps.includeTasks().isEmpty())
                && resolveTasks(workflow, taskGraph).isEmpty()) {
            throw new ConfigurationException(
                    "Workflow '" + workflow.workflowId()
                            + "' task_dependencies filters match zero tasks in the task graph");
        }
    }

    /**
     * Validates workflow semantics, workspace path containment for {@code task_dependencies.source_dir},
     * and {@link TaskGraph} references.
     *
     * @param workflow  parsed workflow definition
     * @param config    loaded project configuration
     * @param taskGraph loaded task graph
     */
    public void validateWithProject(WorkflowDefinition workflow, ProjectConfig config, TaskGraph taskGraph) {
        Objects.requireNonNull(config, "config must not be null");
        validateAgainstTaskGraph(workflow, taskGraph);
        config.resolvePath(workflow.taskDependencies().sourceDir());
    }

    /**
     * Resolves the ordered list of tasks selected by {@code workflow.taskDependencies()}
     * in deterministic {@link TaskGraph} topological order.
     *
     * @param workflow  validated workflow definition
     * @param taskGraph loaded task graph
     * @return immutable list of selected {@link TaskDefinition} instances
     */
    public List<TaskDefinition> resolveTasks(WorkflowDefinition workflow, TaskGraph taskGraph) {
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(taskGraph, "taskGraph must not be null");

        TaskDependenciesPolicy deps = workflow.taskDependencies();
        Set<String> includedPhases = Set.copyOf(deps.includePhases());
        Set<TaskId> includedTasks = new LinkedHashSet<>();
        for (String raw : deps.includeTasks()) {
            includedTasks.add(parseTaskId(workflow.workflowId(), raw));
        }

        return taskGraph.orderedTasks().stream()
                .filter(task -> includedPhases.isEmpty() || includedPhases.contains(task.phase()))
                .filter(task -> includedTasks.isEmpty() || includedTasks.contains(task.id()))
                .toList();
    }

    private static TaskId parseTaskId(String workflowId, String rawTaskId) {
        try {
            return new TaskId(rawTaskId);
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException(
                    "Workflow '" + workflowId
                            + "' contains invalid task ID in task_dependencies.include_tasks: " + rawTaskId,
                    ex);
        }
    }
}
