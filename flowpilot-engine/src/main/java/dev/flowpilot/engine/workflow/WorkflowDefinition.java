package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import java.util.Objects;
import java.util.Optional;

/**
 * Complete, immutable workflow definition parsed from a FLOWPILOT workflow YAML document (DOC-310, TASK-041).
 */
public record WorkflowDefinition(
        String workflowId,
        String workflowName,
        Optional<String> version,
        Optional<String> description,
        ExecutionStrategy executionStrategy,
        ApprovalPolicy approvalPolicy,
        RetryPolicy retryPolicy,
        TimeoutPolicy timeoutPolicy,
        TaskDependenciesPolicy taskDependencies,
        CompletionConditions completionConditions,
        FailureHandlingPolicy failureHandling
) {

    public WorkflowDefinition {
        if (workflowId == null || workflowId.isBlank()) {
            throw new ConfigurationException("workflow_id must not be null or blank");
        }
        workflowId = workflowId.trim();
        if (workflowName == null || workflowName.isBlank()) {
            throw new ConfigurationException("workflow_name must not be null or blank");
        }
        workflowName = workflowName.trim();
        version = Objects.requireNonNull(version, "version must not be null")
                .map(String::trim)
                .filter(s -> !s.isBlank());
        description = Objects.requireNonNull(description, "description must not be null")
                .map(String::trim)
                .filter(s -> !s.isBlank());
        Objects.requireNonNull(executionStrategy, "execution_strategy must not be null");
        Objects.requireNonNull(approvalPolicy, "approval_policy must not be null");
        Objects.requireNonNull(retryPolicy, "retry_policy must not be null");
        Objects.requireNonNull(timeoutPolicy, "timeout_policy must not be null");
        Objects.requireNonNull(taskDependencies, "task_dependencies must not be null");
        Objects.requireNonNull(completionConditions, "completion_conditions must not be null");
        Objects.requireNonNull(failureHandling, "failure_handling must not be null");
    }
}
