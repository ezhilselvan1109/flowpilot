package dev.flowpilot.prompt.context;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Redacted, line-normalized structured prompt context split across template variables and priority
 * sections for downstream token budgeting and deterministic rendering (DOC-501, TASK-052, TASK-053).
 */
public record AssembledPromptContext(
        RunId runId,
        TaskId taskId,
        int attemptNumber,
        int maxAttempts,
        String workspaceRoot,
        String taskObjective,
        String taskScope,
        String taskInstructions,
        String taskTechnicalRequirements,
        String taskConstraints,
        List<String> activeRuleEntries,
        List<String> dependencySummaryEntries,
        String retryFailureDetails,
        String expectedFiles,
        String verificationCommands
) {

    public AssembledPromptContext {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber must be >= 1");
        }
        if (maxAttempts < attemptNumber) {
            throw new IllegalArgumentException("maxAttempts must be >= attemptNumber");
        }
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Objects.requireNonNull(taskObjective, "taskObjective must not be null");
        Objects.requireNonNull(taskScope, "taskScope must not be null");
        Objects.requireNonNull(taskInstructions, "taskInstructions must not be null");
        Objects.requireNonNull(taskTechnicalRequirements, "taskTechnicalRequirements must not be null");
        Objects.requireNonNull(taskConstraints, "taskConstraints must not be null");
        activeRuleEntries = List.copyOf(Objects.requireNonNull(activeRuleEntries, "activeRuleEntries must not be null"));
        dependencySummaryEntries = List.copyOf(
                Objects.requireNonNull(dependencySummaryEntries, "dependencySummaryEntries must not be null"));
        Objects.requireNonNull(retryFailureDetails, "retryFailureDetails must not be null");
        Objects.requireNonNull(expectedFiles, "expectedFiles must not be null");
        Objects.requireNonNull(verificationCommands, "verificationCommands must not be null");
    }

    /**
     * Converts this assembled context into the full 14-variable placeholder map expected by
     * {@code .flowpilot/templates/prompt-template.md}.
     */
    public Map<String, String> toTemplateVariables() {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("run_id", runId.value());
        vars.put("task_id", taskId.value());
        vars.put("attempt_number", Integer.toString(attemptNumber));
        vars.put("max_attempts", Integer.toString(maxAttempts));
        vars.put("workspace_root", workspaceRoot);
        vars.put("task_objective", taskObjective);
        vars.put("task_scope", taskScope);
        vars.put("task_instructions", taskInstructions);
        vars.put("task_technical_requirements", taskTechnicalRequirements);
        vars.put("task_constraints", taskConstraints);
        vars.put("active_rules", formatActiveRules());
        vars.put("prior_context_and_failures", formatPriorContextAndFailures());
        vars.put("expected_files", expectedFiles);
        vars.put("verification_commands", verificationCommands);
        return Map.copyOf(vars);
    }

    /**
     * Formats {@code active_rules} placeholder text from the current rule entries.
     */
    public String formatActiveRules() {
        if (activeRuleEntries.isEmpty()) {
            return "No active project rules configured.";
        }
        return String.join("\n\n", activeRuleEntries);
    }

    /**
     * Formats {@code prior_context_and_failures} from completed dependency summaries and retry failure context.
     */
    public String formatPriorContextAndFailures() {
        StringBuilder sb = new StringBuilder();
        sb.append("### Completed Direct Dependencies\n");
        if (dependencySummaryEntries.isEmpty()) {
            sb.append("None.");
        } else {
            sb.append(String.join("\n", dependencySummaryEntries));
        }

        if (!retryFailureDetails.isBlank()) {
            sb.append("\n\n### Previous Attempt Failure Diagnostics\n");
            sb.append(retryFailureDetails);
        }
        return sb.toString();
    }
}
