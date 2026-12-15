package dev.flowpilot.cli;

import dev.flowpilot.domain.spi.AgentAdapter;
import java.io.BufferedReader;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Immutable runtime dependency container passed via Picocli {@link picocli.CommandLine.IFactory} so
 * CLI commands remain stateless, constructor-injectable, and deterministically testable without global
 * static overrides (TASK-082, ADR-012).
 */
public record CliRuntimeOptions(
        List<AgentAdapter> adaptersOverride,
        Optional<BufferedReader> stdinOverride,
        boolean defaultNonInteractive,
        Clock clock,
        Optional<Consumer<Thread>> shutdownHookObserver
) {

    public CliRuntimeOptions {
        adaptersOverride = List.copyOf(
                Objects.requireNonNull(adaptersOverride, "adaptersOverride must not be null"));
        stdinOverride = Objects.requireNonNull(stdinOverride, "stdinOverride must not be null");
        clock = Objects.requireNonNull(clock, "clock must not be null");
        shutdownHookObserver = Objects.requireNonNull(
                shutdownHookObserver, "shutdownHookObserver must not be null");
    }

    public static CliRuntimeOptions defaults() {
        return new CliRuntimeOptions(
                List.of(),
                Optional.empty(),
                false,
                Clock.systemUTC(),
                Optional.empty()
        );
    }

    public CliRuntimeOptions withAdapters(List<AgentAdapter> adapters) {
        return new CliRuntimeOptions(
                adapters,
                stdinOverride,
                defaultNonInteractive,
                clock,
                shutdownHookObserver
        );
    }

    public CliRuntimeOptions withStdin(BufferedReader reader) {
        return new CliRuntimeOptions(
                adaptersOverride,
                Optional.ofNullable(reader),
                defaultNonInteractive,
                clock,
                shutdownHookObserver
        );
    }

    public CliRuntimeOptions withDefaultNonInteractive(boolean nonInteractive) {
        return new CliRuntimeOptions(
                adaptersOverride,
                stdinOverride,
                nonInteractive,
                clock,
                shutdownHookObserver
        );
    }

    public CliRuntimeOptions withClock(Clock customClock) {
        return new CliRuntimeOptions(
                adaptersOverride,
                stdinOverride,
                defaultNonInteractive,
                customClock,
                shutdownHookObserver
        );
    }

    public CliRuntimeOptions withShutdownHookObserver(Consumer<Thread> observer) {
        return new CliRuntimeOptions(
                adaptersOverride,
                stdinOverride,
                defaultNonInteractive,
                clock,
                Optional.ofNullable(observer)
        );
    }
}
