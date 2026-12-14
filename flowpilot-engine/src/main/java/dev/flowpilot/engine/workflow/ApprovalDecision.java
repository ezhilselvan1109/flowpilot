package dev.flowpilot.engine.workflow;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Operator approval response returned by {@link ApprovalChannel} (DOC-302, TASK-044).
 */
public record ApprovalDecision(
        ApprovalAction action,
        String decidedBy,
        Optional<String> modifiedPromptContent,
        Optional<String> comment,
        Instant decidedAt
) {

    public ApprovalDecision {
        Objects.requireNonNull(action, "action must not be null");
        if (decidedBy == null || decidedBy.isBlank()) {
            throw new IllegalArgumentException("decidedBy must not be null or blank");
        }
        decidedBy = decidedBy.trim();
        modifiedPromptContent = Objects.requireNonNull(
                modifiedPromptContent, "modifiedPromptContent must not be null");
        if (action == ApprovalAction.MODIFY_PROMPT
                && (modifiedPromptContent.isEmpty() || modifiedPromptContent.get().isBlank())) {
            throw new IllegalArgumentException(
                    "modifiedPromptContent must be non-blank when action is MODIFY_PROMPT");
        }
        comment = Objects.requireNonNull(comment, "comment must not be null");
        Objects.requireNonNull(decidedAt, "decidedAt must not be null");
    }

    public static ApprovalDecision approve(String decidedBy, String comment, Instant decidedAt) {
        return new ApprovalDecision(
                ApprovalAction.APPROVE,
                decidedBy,
                Optional.empty(),
                Optional.ofNullable(comment).filter(s -> !s.isBlank()),
                decidedAt
        );
    }

    public static ApprovalDecision reject(String decidedBy, String reason, Instant decidedAt) {
        return new ApprovalDecision(
                ApprovalAction.REJECT,
                decidedBy,
                Optional.empty(),
                Optional.ofNullable(reason).filter(s -> !s.isBlank()),
                decidedAt
        );
    }

    public static ApprovalDecision modifyPrompt(
            String decidedBy, String newPromptContent, String comment, Instant decidedAt) {
        return new ApprovalDecision(
                ApprovalAction.MODIFY_PROMPT,
                decidedBy,
                Optional.ofNullable(newPromptContent),
                Optional.ofNullable(comment).filter(s -> !s.isBlank()),
                decidedAt
        );
    }
}
