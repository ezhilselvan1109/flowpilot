package dev.flowpilot.domain.exception;

/**
 * Thrown when an AI coding agent adapter fails during invocation, streaming, cancellation,
 * or IPC communication (DOC-602, NFR-012).
 */
public class AdapterException extends FlowpilotException {

    private static final String DEFAULT_ADAPTER_ERROR = "ADAPTER_ERROR";
    private final boolean retryable;

    public AdapterException(String message) {
        this(DEFAULT_ADAPTER_ERROR, message, false, null);
    }

    public AdapterException(String message, Throwable cause) {
        this(DEFAULT_ADAPTER_ERROR, message, false, cause);
    }

    public AdapterException(String message, boolean retryable) {
        this(DEFAULT_ADAPTER_ERROR, message, retryable, null);
    }

    public AdapterException(String errorCode, String message, boolean retryable, Throwable cause) {
        super(errorCode, message, cause);
        this.retryable = retryable;
    }

    /**
     * Returns whether the adapter failure is potentially transient and eligible for retry.
     *
     * @return {@code true} if retryable under workflow recovery policy
     */
    public boolean isRetryable() {
        return retryable;
    }
}
