package dev.flowpilot.domain.exception;

/**
 * Thrown when a command, path, or adapter operation is blocked by {@code SecurityPolicyEnforcer}
 * (fail-closed policy enforcement, TASK-083).
 */
public class SecurityPolicyException extends FlowpilotException {

    private static final String ERROR_CODE = "SECURITY_POLICY_VIOLATION";

    public SecurityPolicyException(String message) {
        super(ERROR_CODE, message);
    }

    public SecurityPolicyException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
