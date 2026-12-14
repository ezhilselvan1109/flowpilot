package dev.flowpilot.cli;

import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/**
 * Root Picocli command entrypoint for the FLOWPILOT CLI (TASK-015, ADR-012).
 *
 * <p>This class remains strictly a thin presentation entrypoint with zero orchestration or
 * persistence business logic; future subcommands delegate to UI-agnostic services.
 */
@Command(
        name = "flowpilot",
        mixinStandardHelpOptions = true,
        version = FlowpilotCli.VERSION,
        description = "Sequential AI Task Orchestration Framework CLI."
)
public class FlowpilotCli implements Callable<Integer> {

    /**
     * Reported CLI version string matching the Maven project baseline.
     */
    public static final String VERSION = "flowpilot 0.1.0-SNAPSHOT";

    @Spec
    private CommandSpec spec;

    /**
     * Invoked when {@code flowpilot} is run without subcommands; prints usage help cleanly.
     *
     * @return {@link ExitCode#OK}
     */
    @Override
    public Integer call() {
        spec.commandLine().usage(spec.commandLine().getOut());
        return ExitCode.OK;
    }

    /**
     * Creates a configured Picocli {@link CommandLine} instance for the root command.
     *
     * @return newly created {@link CommandLine}
     */
    public static CommandLine createCommandLine() {
        return new CommandLine(new FlowpilotCli());
    }

    /**
     * Executes the CLI with the supplied arguments via Picocli's {@code CommandLine.execute}.
     *
     * @param args CLI argument array (treated as empty when {@code null})
     * @return standardized exit code
     */
    public static int execute(String... args) {
        String[] safeArgs = (args == null) ? new String[0] : args;
        return createCommandLine().execute(safeArgs);
    }

    /**
     * JVM entrypoint delegating directly to {@link #execute(String...)}.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        int exitCode = execute(args);
        System.exit(exitCode);
    }
}
