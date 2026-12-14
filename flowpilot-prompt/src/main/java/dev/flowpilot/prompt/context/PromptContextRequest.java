package dev.flowpilot.prompt.context;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.workspace.document.DocumentRecord;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable input specification for assembling prompt context via {@link PromptContextAssembler} (TASK-052).
 */
public record PromptContextRequest(
        RunId runId,
        TaskDefinition task,
        int attemptNumber,
        int maxAttempts,
        Path workspaceRoot,
        List<DocumentRecord> activeRules,
        List<DependencySummary> completedDependencies,
        Optional<VerificationReport> previousVerificationReport,
        Optional<String> previousFailureLog
) {

    public PromptContextRequest {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(task, "task must not be null");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber must be >= 1: " + attemptNumber);
        }
        if (maxAttempts < attemptNumber) {
            throw new IllegalArgumentException(
                    "maxAttempts (" + maxAttempts + ") must be >= attemptNumber (" + attemptNumber + ")");
        }
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        activeRules = List.copyOf(Objects.requireNonNull(activeRules, "activeRules must not be null"));
        completedDependencies = List.copyOf(Objects.requireNonNull(
                completedDependencies, "completedDependencies must not be null"));
        previousVerificationReport = Objects.requireNonNull(
                previousVerificationReport, "previousVerificationReport must not be null");
        previousFailureLog = Objects.requireNonNull(
                previousFailureLog, "previousFailureLog must not be null");
    }

    public static PromptContextRequest initial(
            RunId runId,
            TaskDefinition task,
            Path workspaceRoot,
            List<DocumentRecord> activeRules,
            List<DependencySummary> completedDependencies
    ) {
        return new PromptContextRequest(
                runId,
                task,
                1,
                task.maxRetries() + 1,
                workspaceRoot,
                activeRules,
                completedDependencies,
                Optional.empty(),
                Optional.empty()
        );
    }
}
