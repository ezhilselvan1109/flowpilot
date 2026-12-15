package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowParser;
import dev.flowpilot.engine.workflow.WorkflowValidator;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.document.DocumentRecord;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot validate} validating {@code .flowpilot/project.yaml}, active rules,
 * task definitions and dependency DAG, and workflow YAML definitions (TASK-081, ADR-012).
 */
@Command(
        name = "validate",
        mixinStandardHelpOptions = true,
        description = "Validate project configuration, active rules, workflows/*.yaml, and task dependency DAG."
)
public class ValidateCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Workspace root directory.")
    private Path workspace;

    @Option(names = "--workflow", description = "Specific workspace-relative workflow YAML file to validate.")
    private String workflowPath;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectManager projectManager = new ProjectManager();
            DocumentManager documentManager = new DocumentManager(projectManager);
            TaskManager taskManager = new TaskManager();
            WorkflowParser workflowParser = new WorkflowParser();
            WorkflowValidator workflowValidator = new WorkflowValidator();

            ProjectConfig config = projectManager.loadProject(root);
            List<DocumentRecord> activeRules = documentManager.loadActiveRules(config);
            TaskGraph taskGraph = taskManager.loadTaskGraph(config);

            Map<String, WorkflowDefinition> workflows = loadAndValidateWorkflows(
                    config, workflowPath, workflowParser, workflowValidator, taskGraph);

            out.printf("Validation PASSED for project '%s'%n", config.project().id());
            out.printf("  Config:    %s%n", ProjectManager.FLOWPILOT_DIR + "/" + ProjectManager.PROJECT_CONFIG_FILE);
            out.printf("  Rules:     %d active rule(s) verified%n", activeRules.size());
            out.printf("  Tasks/DAG: %d task(s) across %d phase(s) (acyclic)%n",
                    taskGraph.size(), taskGraph.phases().size());
            out.printf("  Workflows: %d workflow(s) verified%n", workflows.size());
            for (Map.Entry<String, WorkflowDefinition> entry : workflows.entrySet()) {
                out.printf("    - %s (%s, %d selected task(s))%n",
                        entry.getKey(),
                        entry.getValue().workflowId(),
                        workflowValidator.resolveTasks(entry.getValue(), taskGraph).size());
            }
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        } catch (IOException ex) {
            return CliSupport.mapExceptionToExitCode(
                    err, new ConfigurationException("Failed inspecting workflows directory: " + ex.getMessage(), ex));
        }
    }

    private static Map<String, WorkflowDefinition> loadAndValidateWorkflows(
            ProjectConfig config,
            String explicitWorkflowPath,
            WorkflowParser parser,
            WorkflowValidator validator,
            TaskGraph taskGraph
    ) throws IOException {
        Map<String, WorkflowDefinition> validated = new LinkedHashMap<>();
        List<String> relativeTargets = new ArrayList<>();

        if (explicitWorkflowPath != null && !explicitWorkflowPath.isBlank()) {
            relativeTargets.add(explicitWorkflowPath.trim());
        } else {
            String defaultWorkflow = config.defaults().workflow().replace('\\', '/');
            relativeTargets.add(defaultWorkflow);
            Path workflowsDir = config.resolvedWorkflowsDir();
            if (Files.exists(workflowsDir, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(workflowsDir)) {
                    throw new ConfigurationException(
                            "Configured workflows_dir is not a directory: " + config.paths().workflowsDir());
                }
                List<Path> discovered;
                try (Stream<Path> walk = Files.list(workflowsDir)) {
                    discovered = walk
                            .filter(p -> {
                                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                                return name.endsWith(".yaml") || name.endsWith(".yml");
                            })
                            .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                            .toList();
                }
                for (Path file : discovered) {
                    String rel = config.workspaceRoot().relativize(file.toAbsolutePath().normalize())
                            .toString().replace('\\', '/');
                    if (!relativeTargets.contains(rel)) {
                        relativeTargets.add(rel);
                    }
                }
            }
        }

        for (String rel : relativeTargets) {
            WorkflowDefinition def = parser.parse(config, rel);
            validator.validateWithProject(def, config, taskGraph);
            validated.put(rel, def);
        }
        return validated;
    }
}
