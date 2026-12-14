package dev.flowpilot.domain.exception;

/**
 * Thrown when no registered {@code AgentAdapter} satisfies the required capabilities and health
 * criteria for a task execution (TASK-054).
 */
public class AdapterUnavailableException extends AdapterException {

    private static final String ERROR_CODE = "ADAPTER_UNAVAILABLE";

    public AdapterUnavailableException(String message) {
        super(ERROR_CODE, message, false, null);
    }

    public AdapterUnavailableException(String message, Throwable cause) {
        super(ERROR_CODE, message, false, cause);
    }
}
