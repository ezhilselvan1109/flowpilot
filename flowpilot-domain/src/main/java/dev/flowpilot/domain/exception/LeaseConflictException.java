package dev.flowpilot.domain.exception;

/**
 * Thrown when a workflow run lease is held by another active process and has not expired
 * (DOC-801, TASK-024).
 */
public class LeaseConflictException extends FlowpilotException {

    private static final String ERROR_CODE = "LEASE_CONFLICT";

    public LeaseConflictException(String message) {
        super(ERROR_CODE, message);
    }

    public LeaseConflictException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
