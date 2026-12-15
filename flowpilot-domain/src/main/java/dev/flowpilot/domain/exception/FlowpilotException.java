package dev.flowpilot.domain.exception;

import java.util.Objects;

/**
 * Base unchecked exception for all domain, configuration, workflow, verification, and adapter
 * errors across the FLOWPILOT framework (DOC-602).
 */
public class FlowpilotException extends RuntimeException {

    private static final String DEFAULT_ERROR_CODE = "FLOWPILOT_ERROR";
    private final String errorCode;

    /**
     * Constructs an exception with the default error code and a descriptive message.
     *
     * @param message descriptive non-blank error message
     */
    public FlowpilotException(String message) {
        this(DEFAULT_ERROR_CODE, message);
    }

    /**
     * Constructs an exception with the default error code, descriptive message, and root cause.
     *
     * @param message descriptive non-blank error message
     * @param cause   underlying exception cause (nullable)
     */
    public FlowpilotException(String message, Throwable cause) {
        this(DEFAULT_ERROR_CODE, message, cause);
    }

    /**
     * Constructs an exception with an explicit machine-readable error code and message.
     *
     * @param errorCode machine-readable non-blank error code
     * @param message   descriptive non-blank error message
     */
    public FlowpilotException(String errorCode, String message) {
        super(requireNonBlank(message, "message"));
        this.errorCode = requireNonBlank(errorCode, "errorCode");
    }

    /**
     * Constructs an exception with an explicit error code, message, and cause.
     *
     * @param errorCode machine-readable non-blank error code
     * @param message   descriptive non-blank error message
     * @param cause     underlying exception cause (nullable)
     */
    public FlowpilotException(String errorCode, String message, Throwable cause) {
        super(requireNonBlank(message, "message"), cause);
        this.errorCode = requireNonBlank(errorCode, "errorCode");
    }

    /**
     * Returns the machine-readable error code associated with this exception.
     *
     * @return non-blank error code
     */
    public String getErrorCode() {
        return errorCode;
    }

    private static String requireNonBlank(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
