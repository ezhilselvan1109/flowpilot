package dev.flowpilot.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable deterministic prompt payload assembled for a specific task attempt (DOC-203).
 *
 * @param promptId        unique identifier for the rendered prompt
 * @param taskId          target task identifier
 * @param attemptNumber   1-based execution attempt number
 * @param content         rendered prompt content
 * @param sha256Hash      SHA-256 digest of the prompt content
 * @param estimatedTokens estimated token count for budget tracking ({@code >= 0})
 * @param createdAt       creation timestamp in UTC
 */
public record RenderedPrompt(
        String promptId,
        TaskId taskId,
        int attemptNumber,
        String content,
        String sha256Hash,
        int estimatedTokens,
        Instant createdAt
) {

    /**
     * Validates invariants for a rendered prompt.
     */
    public RenderedPrompt {
        promptId = Validation.requireNonBlank(promptId, "promptId");
        Objects.requireNonNull(taskId, "taskId must not be null");
        Validation.requirePositive(attemptNumber, "attemptNumber");
        content = Validation.requireNonBlank(content, "content");
        sha256Hash = Validation.requireNonBlank(sha256Hash, "sha256Hash");
        Validation.requireNonNegative(estimatedTokens, "estimatedTokens");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
