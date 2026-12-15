package dev.flowpilot.domain.model;

/**
 * Immutable token accounting reported for an AI agent execution attempt.
 *
 * @param inputTokens  number of prompt/input tokens consumed ({@code >= 0})
 * @param outputTokens number of completion/output tokens generated ({@code >= 0})
 * @param totalTokens  total tokens reported for the execution ({@code >= 0})
 */
public record TokenUsage(int inputTokens, int outputTokens, int totalTokens) {

    /**
     * Validates that all token counters are non-negative.
     */
    public TokenUsage {
        Validation.requireNonNegative(inputTokens, "inputTokens");
        Validation.requireNonNegative(outputTokens, "outputTokens");
        Validation.requireNonNegative(totalTokens, "totalTokens");
    }

    /**
     * Creates token usage computing {@code totalTokens} as {@code inputTokens + outputTokens}.
     *
     * @param inputTokens  input token count
     * @param outputTokens output token count
     */
    public TokenUsage(int inputTokens, int outputTokens) {
        this(inputTokens, outputTokens, Math.addExact(inputTokens, outputTokens));
    }

    /**
     * Returns an empty zero-token usage instance.
     *
     * @return zeroed token usage
     */
    public static TokenUsage zero() {
        return new TokenUsage(0, 0, 0);
    }
}
