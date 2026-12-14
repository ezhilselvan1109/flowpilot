package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import java.util.List;
import java.util.Objects;

/**
 * Immutable dependency and task-scope policy parsed from {@code task_dependencies} (DOC-310, TASK-041).
 */
public record TaskDependenciesPolicy(
        String sourceDir,
        List<String> includePhases,
        List<String> includeTasks,
        boolean validateDagBeforeStart,
        boolean failOnCircularDependency,
        boolean failOnMissingDependency
) {

    public TaskDependenciesPolicy {
        if (sourceDir == null || sourceDir.isBlank()) {
            throw new ConfigurationException("task_dependencies.source_dir must not be null or blank");
        }
        sourceDir = sourceDir.trim();
        Objects.requireNonNull(includePhases, "includePhases must not be null");
        includePhases = includePhases.stream()
                .map(p -> {
                    if (p == null || p.isBlank()) {
                        throw new ConfigurationException("task_dependencies.include_phases entries must not be blank");
                    }
                    return p.trim();
                })
                .toList();
        Objects.requireNonNull(includeTasks, "includeTasks must not be null");
        includeTasks = includeTasks.stream()
                .map(t -> {
                    if (t == null || t.isBlank()) {
                        throw new ConfigurationException("task_dependencies.include_tasks entries must not be blank");
                    }
                    return t.trim();
                })
                .toList();
    }
}
