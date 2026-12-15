package dev.flowpilot.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import picocli.CommandLine;

class FlowpilotCliTest {

    @Test
    void exitCodeConstantsShouldMatchTask015Specification() {
        assertThat(ExitCode.OK).isZero();
        assertThat(ExitCode.FAILURE).isEqualTo(1);
        assertThat(ExitCode.CONFIG_ERROR).isEqualTo(2);
        assertThat(ExitCode.PAUSED_FOR_INPUT).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"--help", "-h"})
    void helpOptionShouldExitZeroAndPrintUsage(String flag) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exitCode = executeIsolated(out, err, flag);

        assertThat(exitCode).isEqualTo(ExitCode.OK);
        assertThat(out.toString())
                .contains("Usage: flowpilot")
                .contains("--help")
                .contains("--version");
        assertThat(err.toString()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"--version", "-V"})
    void versionOptionShouldExitZeroAndPrintVersion(String flag) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exitCode = executeIsolated(out, err, flag);

        assertThat(exitCode).isEqualTo(ExitCode.OK);
        assertThat(out.toString()).contains(FlowpilotCli.VERSION);
        assertThat(err.toString()).isEmpty();
    }

    @Test
    void invocationWithoutArgumentsShouldPrintUsageAndExitOk() {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exitCode = executeIsolated(out, err);

        assertThat(exitCode).isEqualTo(ExitCode.OK);
        assertThat(out.toString()).contains("Usage: flowpilot");
        assertThat(err.toString()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"--unknown-flag", "unknown-subcommand"})
    void invalidArgumentsShouldNotThrowAndShouldReturnUsageExitCode(String invalidArg) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exitCode = executeIsolated(out, err, invalidArg);

        assertThat(exitCode).isEqualTo(CommandLine.ExitCode.USAGE);
        assertThat(err.toString()).isNotBlank();
    }

    @Test
    void executeShouldHandleNullArgumentsWithoutThrowing() {
        assertThatCode(() -> {
            StringWriter out = new StringWriter();
            StringWriter err = new StringWriter();
            CommandLine cmd = FlowpilotCli.createCommandLine()
                    .setOut(new PrintWriter(out))
                    .setErr(new PrintWriter(err));
            assertThat(cmd.execute()).isEqualTo(ExitCode.OK);
        }).doesNotThrowAnyException();

        // Verify static execute null-safety separately on isolated empty args guard
        String[] nullArgs = null;
        assertThat(FlowpilotCli.execute(nullArgs)).isEqualTo(ExitCode.OK);
    }

    private static int executeIsolated(StringWriter out, StringWriter err, String... args) {
        CommandLine commandLine = FlowpilotCli.createCommandLine()
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true));
        return commandLine.execute(args);
    }
}
