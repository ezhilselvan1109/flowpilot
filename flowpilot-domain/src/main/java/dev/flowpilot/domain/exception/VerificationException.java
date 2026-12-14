package dev.flowpilot.domain.exception;

/**
 * Thrown when independent task verification encounters an execution error or invalid verifier state
 * (DOC-602).
 */
public class VerificationException extends FlowpilotException {

    private static final String ERROR_CODE = "VERIFICATION_ERROR";

    public VerificationException(String message) {
        super(ERROR_CODE, message);
    }

    public VerificationException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
