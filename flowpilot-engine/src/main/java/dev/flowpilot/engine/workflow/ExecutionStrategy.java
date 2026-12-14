package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable execution strategy policy defined under {@code execution_strategy} in a workflow YAML.
 *
 * @param type                        execution strategy identifier (e.g., {@code SEQUENTIAL})
 * @param maxParallelTasks            maximum concurrent task count ({@code >= 1})
 * @param stopOnFirstUnrecoveredFailure whether unrecovered task failure halts further progression
 * @param deterministicOrdering       whether tasks strictly follow topological DAG order
 * @param overrideTaskExecutionMode   whether {@code forcedMode} overrides per-task {@link ExecutionMode}
 * @param forcedMode                  optional forced {@link ExecutionMode} when overriding task settings
 */
public record ExecutionStrategy(
        String type,
        int maxParallelTasks,
        boolean stopOnFirstUnrecoveredFailure,
        String deterministicOrdering,
        boolean overrideTaskExecutionMode,
        Optional<ExecutionMode> forcedMode
) {

    public ExecutionStrategy {
        if (type == null || type.isBlank()) {
            throw new ConfigurationException("execution_strategy.type must not be null or blank");
        }
        type = type.trim();
        if (maxParallelTasks < 1) {
            throw new ConfigurationException("execution_strategy.max_parallel_tasks must be >= 1, got: " + maxParallelTasks);
        }
        if (deterministicOrdering == null || deterministicOrdering.isBlank()) {
            throw new ConfigurationException("execution_strategy.deterministic_ordering must not be null or blank");
        }
        deterministicOrdering = deterministicOrdering.trim();
        forcedMode = Objects.requireNonNull(forcedMode, "forcedMode must not be null");
        if (overrideTaskExecutionMode && forcedMode.isEmpty()) {
            throw new ConfigurationException(
                    "execution_strategy.forced_mode is required when override_task_execution_mode is true");
        }
    }
}
