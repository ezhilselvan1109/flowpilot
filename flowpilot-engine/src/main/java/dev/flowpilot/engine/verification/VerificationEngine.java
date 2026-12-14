package dev.flowpilot.engine.verification;

import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.VerificationReport;
import java.nio.file.Path;

/**
 * Independent verification engine contract executing configured {@link dev.flowpilot.domain.spi.Verifier}
 * checks and producing a composite {@link VerificationReport} (DOC-202, DOC-303, ADR-009, TASK-072).
 */
@FunctionalInterface
public interface VerificationEngine {

    /**
     * Runs all configured independent verification checks against {@code task} inside {@code workspaceRoot}.
     *
     * @param task          task under verification
     * @param attemptNumber 1-based execution attempt number
     * @param workspaceRoot canonical workspace directory
     * @return immutable {@link VerificationReport} marked passed only if all checks succeeded
     */
    VerificationReport verify(TaskDefinition task, int attemptNumber, Path workspaceRoot);
}
