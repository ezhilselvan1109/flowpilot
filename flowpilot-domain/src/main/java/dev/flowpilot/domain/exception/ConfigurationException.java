package dev.flowpilot.domain.exception;

/**
 * Thrown when project, workflow, prompt template, or environment configuration is invalid,
 * incomplete, or violates workspace boundary rules (DOC-602, TASK-031, TASK-051).
 */
public class ConfigurationException extends FlowpilotException {

    private static final String ERROR_CODE = "CONFIGURATION_ERROR";

    public ConfigurationException(String message) {
        super(ERROR_CODE, message);
    }

    public ConfigurationException(String message, Throwable cause) {
        super(ERROR_CODE, message, cause);
    }
}
