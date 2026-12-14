package dev.flowpilot.cli;

/**
 * Standardized process exit codes returned by the FLOWPILOT CLI (TASK-015, DOC-202).
 */
public final class ExitCode {

    /**
     * Successful CLI command execution.
     */
    public static final int OK = 0;

    /**
     * General task, verification, or runtime execution failure.
     */
    public static final int FAILURE = 1;

    /**
     * Invalid CLI usage, configuration error, or invalid workflow/DAG definition.
     */
    public static final int CONFIG_ERROR = 2;

    /**
     * Execution paused awaiting explicit human approval or intervention.
     */
    public static final int PAUSED_FOR_INPUT = 3;

    private ExitCode() {
    }
}
