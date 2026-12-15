package dev.flowpilot.domain.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable definition of a sequential task parsed from project task specifications (DOC-203).
 *
 * @param id                   unique task identifier
 * @param title                short human-readable task title
 * @param phase                phase identifier (e.g., {@code PHASE-01})
 * @param priority             scheduling priority level
 * @param dependencies         upstream tasks that must complete before this task becomes ready
 * @param executionMode        approval and execution progression mode
 * @param maxRetries           maximum allowed retry attempts ({@code >= 0})
 * @param timeoutSeconds       execution timeout in seconds ({@code > 0})
 * @param objective            task objective statement
 * @param expectedFiles        workspace-relative paths expected after execution
 * @param acceptanceCriteria   objective acceptance statements for review and verification
 * @param verificationCommands commands executed independently to verify completion
 * @param metadata             additional immutable string metadata
 */
public record TaskDefinition(
        TaskId id,
        String title,
        String phase,
        Priority priority,
        List<TaskId> dependencies,
        ExecutionMode executionMode,
        int maxRetries,
        int timeoutSeconds,
        String objective,
        List<String> expectedFiles,
        List<String> acceptanceCriteria,
        List<String> verificationCommands,
        Map<String, String> metadata
) {

    /**
     * Enforces domain invariants and creates unmodifiable defensive copies of all collections.
     */
    public TaskDefinition {
        Objects.requireNonNull(id, "id must not be null");
        title = Validation.requireNonBlank(title, "title");
        phase = Validation.requireNonBlank(phase, "phase");
        Objects.requireNonNull(priority, "priority must not be null");
        dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies must not be null"));
        if (dependencies.contains(id)) {
            throw new IllegalArgumentException("Task cannot depend on itself: " + id.value());
        }
        Objects.requireNonNull(executionMode, "executionMode must not be null");
        Validation.requireNonNegative(maxRetries, "maxRetries");
        Validation.requirePositive(timeoutSeconds, "timeoutSeconds");
        objective = Validation.requireNonBlank(objective, "objective");
        expectedFiles = Validation.copyNonBlankStrings(expectedFiles, "expectedFiles");
        acceptanceCriteria = Validation.copyNonBlankStrings(acceptanceCriteria, "acceptanceCriteria");
        verificationCommands = Validation.copyNonBlankStrings(verificationCommands, "verificationCommands");
        metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
    }
}
