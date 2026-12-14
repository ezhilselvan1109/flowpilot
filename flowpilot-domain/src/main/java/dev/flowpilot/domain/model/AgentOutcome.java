package dev.flowpilot.domain.model;

import java.util.Objects;

/**
 * Sealed outcome of a single AI coding agent invocation (DOC-203).
 */
public sealed interface AgentOutcome
        permits AgentOutcome.Success, AgentOutcome.Failure, AgentOutcome.Cancelled {

    /**
     * Agent completed execution cleanly and returned a summary, raw output, and token accounting.
     *
     * @param summary   concise summary of the completed work
     * @param rawOutput captured raw agent output (may be empty, never null)
     * @param usage     token consumption metrics
     */
    record Success(String summary, String rawOutput, TokenUsage usage) implements AgentOutcome {
        public Success {
            summary = Validation.requireNonBlank(summary, "summary");
            Objects.requireNonNull(rawOutput, "rawOutput must not be null");
            Objects.requireNonNull(usage, "usage must not be null");
        }
    }

    /**
     * Agent execution failed with a structured error code and retryability classification.
     *
     * @param errorCode machine-readable failure code
     * @param message   human-readable failure description
     * @param retryable whether automatic retry is permitted under recovery policy
     */
    record Failure(String errorCode, String message, boolean retryable) implements AgentOutcome {
        public Failure {
            errorCode = Validation.requireNonBlank(errorCode, "errorCode");
            message = Validation.requireNonBlank(message, "message");
        }
    }

    /**
     * Agent execution was cancelled before completion.
     *
     * @param reason cancellation reason
     */
    record Cancelled(String reason) implements AgentOutcome {
        public Cancelled {
            reason = Validation.requireNonBlank(reason, "reason");
        }
    }
}
