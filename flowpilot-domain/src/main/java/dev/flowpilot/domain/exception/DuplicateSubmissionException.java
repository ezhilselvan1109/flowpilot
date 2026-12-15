package dev.flowpilot.domain.exception;

/**
 * Thrown when an execution attempt collides with an existing idempotency key in persistence
 * (FR-010, TASK-024).
 */
public class DuplicateSubmissionException extends FlowpilotException {

    private static final String ERROR_CODE = "DUPLICATE_SUBMISSION";

    public DuplicateSubmissionException(String message) {
        super(ERROR_CODE, message);
    }

    public DuplicateSubmissionException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
