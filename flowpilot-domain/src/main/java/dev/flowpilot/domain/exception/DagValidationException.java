package dev.flowpilot.domain.exception;

/**
 * Thrown when task dependencies contain cycles, missing task references, or invalid graph structure
 * (DOC-602, TASK-034).
 */
public class DagValidationException extends FlowpilotException {

    private static final String ERROR_CODE = "DAG_VALIDATION_ERROR";

    public DagValidationException(String message) {
        super(ERROR_CODE, message);
    }

    public DagValidationException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
