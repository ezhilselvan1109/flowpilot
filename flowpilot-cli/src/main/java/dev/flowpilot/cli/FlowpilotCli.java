package dev.flowpilot.cli;

import dev.flowpilot.cli.commands.ApproveCommand;
import dev.flowpilot.cli.commands.InitCommand;
import dev.flowpilot.cli.commands.PauseCommand;
import dev.flowpilot.cli.commands.PlanCommand;
import dev.flowpilot.cli.commands.ReportCommand;
import dev.flowpilot.cli.commands.ResumeCommand;
import dev.flowpilot.cli.commands.RunCommand;
import dev.flowpilot.cli.commands.StatusCommand;
import dev.flowpilot.cli.commands.StopCommand;
import dev.flowpilot.cli.commands.ValidateCommand;
import dev.flowpilot.cli.commands.VerifyCommand;
import java.lang.reflect.Constructor;
import java.util.Objects;
import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.IFactory;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/**
 * Root Picocli command entrypoint for the FLOWPILOT CLI (TASK-015, TASK-081..084, ADR-012).
 *
 * <p>This class remains strictly a thin presentation entrypoint with zero orchestration or
 * persistence business logic; subcommands delegate to UI-agnostic services.
 */
@Command(
        name = "flowpilot",
        mixinStandardHelpOptions = true,
        version = FlowpilotCli.VERSION,
        description = "Sequential AI Task Orchestration Framework CLI.",
        subcommands = {
                InitCommand.class,
                ValidateCommand.class,
                PlanCommand.class,
                StatusCommand.class,
                RunCommand.class,
                ApproveCommand.class,
                PauseCommand.class,
                ResumeCommand.class,
                StopCommand.class,
                VerifyCommand.class,
                ReportCommand.class
        }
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
     * Creates a configured Picocli {@link CommandLine} instance with default runtime options.
     *
     * @return newly created {@link CommandLine}
     */
    public static CommandLine createCommandLine() {
        return createCommandLine(CliRuntimeOptions.defaults());
    }

    /**
     * Creates a configured Picocli {@link CommandLine} instance injecting {@code options} into
     * compatible subcommands without global mutable state.
     *
     * @param options runtime dependency container
     * @return newly created {@link CommandLine}
     */
    public static CommandLine createCommandLine(CliRuntimeOptions options) {
        Objects.requireNonNull(options, "options must not be null");
        IFactory fallbackFactory = CommandLine.defaultFactory();
        IFactory factory = new IFactory() {
            @Override
            public <K> K create(Class<K> cls) throws Exception {
                try {
                    Constructor<K> ctor = cls.getDeclaredConstructor(CliRuntimeOptions.class);
                    return ctor.newInstance(options);
                } catch (NoSuchMethodException ignored) {
                    return fallbackFactory.create(cls);
                }
            }
        };
        return new CommandLine(new FlowpilotCli(), factory);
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
