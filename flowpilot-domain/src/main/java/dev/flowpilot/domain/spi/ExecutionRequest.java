package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskId;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable execution request submitted to an {@link AgentAdapter} (DOC-401).
 *
 * @param runId          active workflow run identifier
 * @param taskId         target task identifier
 * @param idempotencyKey unique idempotency key ({@code <runId>:<taskId>:<attempt>})
 * @param prompt         rendered prompt payload for this attempt
 * @param workspaceRoot  canonical project workspace root directory
 * @param timeout        maximum execution timeout (must be strictly positive)
 * @param sandboxEnabled whether sandbox isolation must be enabled for this invocation
 * @param sessionId      optional agent session identifier for resuming conversations (nullable)
 * @param modelOverride  optional model identifier override (nullable)
 */
public record ExecutionRequest(
        String runId,
        TaskId taskId,
        String idempotencyKey,
        RenderedPrompt prompt,
        Path workspaceRoot,
        Duration timeout,
        boolean sandboxEnabled,
        String sessionId,
        String modelOverride
) {

    /**
     * Enforces required execution request components and positive timeout invariants.
     */
    public ExecutionRequest {
        runId = requireNonBlank(runId, "runId");
        Objects.requireNonNull(taskId, "taskId must not be null");
        idempotencyKey = requireNonBlank(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(prompt, "prompt must not be null");
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
    }

    /**
     * Returns the optional session identifier if present and non-blank.
     *
     * @return optional session identifier
     */
    public Optional<String> optionalSessionId() {
        return Optional.ofNullable(sessionId).filter(value -> !value.isBlank());
    }

    /**
     * Returns the optional model override if present and non-blank.
     *
     * @return optional model override
     */
    public Optional<String> optionalModelOverride() {
        return Optional.ofNullable(modelOverride).filter(value -> !value.isBlank());
    }

    private static String requireNonBlank(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
