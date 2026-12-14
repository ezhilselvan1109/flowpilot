package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.VerificationReport;
import java.util.Objects;
import java.util.Optional;

/**
 * Contextual inputs supplied to {@link PromptAssembler} for rendering a task prompt on a specific attempt.
 */
public record PromptAssemblyContext(
        RunId runId,
        int attemptNumber,
        Optional<String> previousFailureReason,
        Optional<VerificationReport> previousVerificationReport
) {

    public PromptAssemblyContext {
        Objects.requireNonNull(runId, "runId must not be null");
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber must be >= 1: " + attemptNumber);
        }
        previousFailureReason = Objects.requireNonNull(
                previousFailureReason, "previousFailureReason must not be null");
        previousVerificationReport = Objects.requireNonNull(
                previousVerificationReport, "previousVerificationReport must not be null");
    }
}
