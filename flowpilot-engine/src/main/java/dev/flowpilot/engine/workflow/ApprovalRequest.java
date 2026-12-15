package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import java.time.Instant;
import java.util.Objects;

/**
 * UI-agnostic approval prompt payload submitted to an {@link ApprovalChannel} when governance
 * requires explicit operator review (ADR-012, TASK-044).
 */
public record ApprovalRequest(
        RunId runId,
        TaskDefinition task,
        RenderedPrompt prompt,
        boolean showRenderedPromptPreview,
        boolean allowPromptEditing,
        String approvalReason,
        Instant requestedAt
) {

    public ApprovalRequest {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(prompt, "prompt must not be null");
        if (approvalReason == null || approvalReason.isBlank()) {
            throw new IllegalArgumentException("approvalReason must not be null or blank");
        }
        Objects.requireNonNull(requestedAt, "requestedAt must not be null");
    }
}
