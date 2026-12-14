package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable workflow approval policy parsed from {@code approval_policy} (DOC-310, TASK-041, TASK-044).
 */
public record ApprovalPolicy(
        ApprovalMode mode,
        Optional<ExecutionMode> defaultIfUnspecified,
        boolean requireApprovalForAllTasks,
        boolean showRenderedPromptPreview,
        boolean allowPromptEditing,
        boolean allowSkipAction,
        int approvalTimeoutSeconds,
        Optional<String> autoApproveAuditTag,
        boolean haltOnSecurityDenylistMatch,
        Optional<AutoApproveCondition> autoApproveWhen,
        Optional<RequireApprovalCondition> requireApprovalWhen
) {

    public ApprovalPolicy {
        Objects.requireNonNull(mode, "approval_policy.mode must not be null");
        defaultIfUnspecified = Objects.requireNonNull(defaultIfUnspecified, "defaultIfUnspecified must not be null");
        if (approvalTimeoutSeconds < 0) {
            throw new ConfigurationException(
                    "approval_policy.approval_timeout_seconds must be >= 0, got: " + approvalTimeoutSeconds);
        }
        autoApproveAuditTag = Objects.requireNonNull(autoApproveAuditTag, "autoApproveAuditTag must not be null");
        autoApproveWhen = Objects.requireNonNull(autoApproveWhen, "autoApproveWhen must not be null");
        requireApprovalWhen = Objects.requireNonNull(requireApprovalWhen, "requireApprovalWhen must not be null");
    }

    /**
     * Automatic approval predicate rules used in {@code HYBRID} or {@code AUTOMATIC} mode.
     *
     * @param executionModeIs required task execution mode values (empty if unconstrained)
     * @param priorityNotIn   priorities excluded from auto-approval
     */
    public record AutoApproveCondition(
            List<ExecutionMode> executionModeIs,
            List<Priority> priorityNotIn
    ) {
        public AutoApproveCondition {
            executionModeIs = List.copyOf(Objects.requireNonNull(executionModeIs, "executionModeIs must not be null"));
            priorityNotIn = List.copyOf(Objects.requireNonNull(priorityNotIn, "priorityNotIn must not be null"));
        }
    }

    /**
     * Explicit approval trigger predicate rules used primarily in {@code HYBRID} mode.
     *
     * @param executionModeIs task execution modes that trigger approval
     * @param priorityIn      priorities that trigger approval
     * @param phaseIn         phase identifiers that trigger approval
     */
    public record RequireApprovalCondition(
            List<ExecutionMode> executionModeIs,
            List<Priority> priorityIn,
            List<String> phaseIn
    ) {
        public RequireApprovalCondition {
            executionModeIs = List.copyOf(Objects.requireNonNull(executionModeIs, "executionModeIs must not be null"));
            priorityIn = List.copyOf(Objects.requireNonNull(priorityIn, "priorityIn must not be null"));
            Objects.requireNonNull(phaseIn, "phaseIn must not be null");
            phaseIn = phaseIn.stream()
                    .map(p -> {
                        if (p == null || p.isBlank()) {
                            throw new ConfigurationException("approval_policy.require_approval_when.phase_in entries must not be blank");
                        }
                        return p.trim();
                    })
                    .toList();
        }
    }
}
