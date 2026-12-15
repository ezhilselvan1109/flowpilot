package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.CliRuntimeOptions;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.reporting.ReportGenerator;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot report} delegating metrics aggregation, rendering, and path-safe
 * export to {@link ReportGenerator} (FR-026, TASK-084, ADR-012).
 */
@Command(
        name = "report",
        mixinStandardHelpOptions = true,
        description = "Generate Markdown or JSON workflow run execution reports."
)
public class ReportCommand implements Callable<Integer> {

    private final CliRuntimeOptions runtimeOptions;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--db", description = "Optional workspace-relative SQLite database override.")
    private Path databaseOverride;

    @Option(names = "--run", description = "Target workflow run ID (defaults to latest recorded run).")
    private String runIdOption;

    @Option(names = "--format", defaultValue = "markdown", description = "Report format: markdown | json.")
    private String formatOption;

    @Option(names = "--out", description = "Optional output file path (prints to stdout when omitted).")
    private Path outPath;

    @Option(names = "--allow-external-out", description = "Explicitly authorize writing report outside workspace root.")
    private boolean allowExternalOut;

    public ReportCommand() {
        this(CliRuntimeOptions.defaults());
    }

    public ReportCommand(CliRuntimeOptions runtimeOptions) {
        this.runtimeOptions = Objects.requireNonNull(runtimeOptions, "runtimeOptions must not be null");
    }

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            ReportGenerator.ReportFormat format = ReportGenerator.ReportFormat.parse(formatOption);
            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectConfig config = new ProjectManager().loadProject(root);
            CliSupport.PersistenceBundle persistence = CliSupport.openExistingPersistenceIfPresent(
                    config, databaseOverride, runtimeOptions.clock());
            if (persistence == null) {
                throw new ConfigurationException("Cannot generate report: state database does not exist yet.");
            }

            RunId runId;
            if (runIdOption != null && !runIdOption.isBlank()) {
                runId = CliSupport.parseRunId(runIdOption.trim());
            } else {
                RunRepository.RunRecord latest = persistence.runRepository().findLatest()
                        .orElseThrow(() -> new ConfigurationException("No workflow runs found in state database."));
                runId = latest.runId();
            }

            ReportGenerator generator = new ReportGenerator(
                    persistence.runRepository(),
                    persistence.taskExecutionRepository(),
                    persistence.auditEventRepository(),
                    CliSupport.redactor(),
                    runtimeOptions.clock());

            if (outPath == null) {
                out.println(generator.generateReport(runId, format));
            } else {
                Path written = generator.writeReportFile(config, runId, format, outPath, allowExternalOut);
                out.printf("Wrote %s report for run %s to %s%n", format, runId.value(), written);
            }
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        } catch (IOException ex) {
            err.println("Failed writing report file: " + CliSupport.redact(ex.getMessage()));
            return ExitCode.FAILURE;
        }
    }
}
