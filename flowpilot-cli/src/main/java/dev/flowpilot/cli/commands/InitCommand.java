package dev.flowpilot.cli.commands;

import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * CLI subcommand {@code flowpilot init} delegating configuration initialization to {@link ProjectManager}
 * and scaffolding starter rules, templates, and default workflow YAML without overwriting existing files
 * unless explicitly authorized (TASK-081, ADR-012).
 */
@Command(
        name = "init",
        mixinStandardHelpOptions = true,
        description = "Initialize a FLOWPILOT workspace (.flowpilot/, rules, templates, and default workflow)."
)
public class InitCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = {"-w", "--workspace"}, defaultValue = ".", description = "Target workspace root directory.")
    private Path workspace;

    @Option(names = "--project-id", description = "Explicit project identifier (defaults to sanitized directory name).")
    private String projectId;

    @Option(names = "--project-name", description = "Explicit project display name (defaults to directory name).")
    private String projectName;

    @Option(names = "--mode", defaultValue = "HYBRID", description = "Default execution mode: ${COMPLETION-CANDIDATES}.")
    private ExecutionMode mode;

    @Option(names = "--force", description = "Overwrite existing generated configuration, rules, and templates.")
    private boolean force;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();

        try {
            Path root = CliSupport.normalizeWorkspace(workspace);
            ProjectManager manager = new ProjectManager();
            ProjectManager.ProjectInitOptions defaults = ProjectManager.ProjectInitOptions.defaults(root);
            ProjectManager.ProjectInitOptions options = new ProjectManager.ProjectInitOptions(
                    projectId != null && !projectId.isBlank() ? projectId.trim() : defaults.projectId(),
                    projectName != null && !projectName.isBlank() ? projectName.trim() : defaults.projectName(),
                    mode,
                    force
            );

            ProjectConfig config = manager.initProject(root, options);
            List<String> scaffolded = scaffoldWorkspaceArtifacts(config, force);

            out.printf("Initialized FLOWPILOT project '%s' at %s%n",
                    config.project().id(), config.workspaceRoot());
            out.printf("  Config: .flowpilot/project.yaml (mode=%s)%n", config.defaults().executionMode());
            for (String rel : scaffolded) {
                out.printf("  Created: %s%n", rel);
            }
            return ExitCode.OK;
        } catch (RuntimeException ex) {
            return CliSupport.mapExceptionToExitCode(err, ex);
        } catch (IOException ex) {
            err.println("Initialization I/O failure: " + CliSupport.redact(ex.getMessage()));
            return ExitCode.FAILURE;
        }
    }

    private List<String> scaffoldWorkspaceArtifacts(ProjectConfig config, boolean overwrite) throws IOException {
        List<String> created = new ArrayList<>();

        ensureContainedDirectory(config, config.paths().docsDir());
        ensureContainedDirectory(config, config.paths().tasksDir());
        ensureContainedDirectory(config, config.paths().workflowsDir());
        ensureContainedDirectory(config, config.paths().skillsDir());
        ensureContainedDirectory(config, config.paths().rulesDir());
        ensureContainedDirectory(config, config.paths().templatesDir());

        writeStarterFile(config, ".flowpilot/rules/coding-standards.md", DEFAULT_CODING_STANDARDS, overwrite, created);
        writeStarterFile(config, ".flowpilot/rules/verification-rules.md", DEFAULT_VERIFICATION_RULES, overwrite, created);
        writeStarterFile(config, ".flowpilot/rules/security-policy.md", DEFAULT_SECURITY_POLICY, overwrite, created);
        writeStarterFile(config, ".flowpilot/templates/prompt-template.md", DEFAULT_PROMPT_TEMPLATE, overwrite, created);
        writeStarterFile(config, ".flowpilot/templates/task-template.md", DEFAULT_TASK_TEMPLATE, overwrite, created);
        writeStarterFile(config, config.defaults().workflow(), DEFAULT_HYBRID_WORKFLOW, overwrite, created);

        return created;
    }

    private static void ensureContainedDirectory(ProjectConfig config, String relativePath) throws IOException {
        Path resolved = config.resolvePath(relativePath);
        if (!Files.exists(resolved, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(resolved);
        }
    }

    private static void writeStarterFile(
            ProjectConfig config,
            String relativePath,
            String content,
            boolean overwrite,
            List<String> created
    ) throws IOException {
        Path target = config.resolveFilePath(relativePath);
        if (target.getParent() != null && !Files.exists(target.getParent(), LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(target.getParent());
        }
        if (overwrite) {
            Files.writeString(target, content, StandardCharsets.UTF_8);
            created.add(relativePath);
            return;
        }
        try {
            Files.writeString(target, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            created.add(relativePath);
        } catch (FileAlreadyExistsException ignored) {
            // Preserve pre-existing user files safely when --force is not specified.
        }
    }

    private static final String DEFAULT_CODING_STANDARDS = """
            # Coding Standards

            - Java 21 LTS and constructor-injected immutable components.
            - Keep CLI commands thin and delegate domain/workflow logic to core services.
            - Use UTF-8 for all file and prompt I/O.
            """;

    private static final String DEFAULT_VERIFICATION_RULES = """
            # Independent Verification Rules

            - Never mark a task COMPLETED directly from RUNNING; pass through VERIFYING.
            - Require non-zero output file validation and zero exit codes on declared verification commands.
            """;

    private static final String DEFAULT_SECURITY_POLICY = """
            # Security Policy

            - Enforce canonical workspace boundary containment for all path operations.
            - Reject shell metacharacters, denylist commands, and non-allowlisted verification commands.
            - Redact all tokens, keys, and credentials from prompts, logs, reports, and audit events.
            """;

    private static final String DEFAULT_PROMPT_TEMPLATE = """
            # Task Execution Prompt

            Run ID: {{run_id}}
            Task ID: {{task_id}} (Attempt {{attempt_number}})
            Workspace: {{workspace_root}}

            ## Objective
            {{task_objective}}

            ## Active Rules
            {{active_rules}}

            ## Prior Failure Context
            {{prior_context_and_failures}}

            ## Expected Files
            {{expected_files}}

            ## Verification Commands
            {{verification_commands}}
            """;

    private static final String DEFAULT_TASK_TEMPLATE = """
            ---
            id: TASK-001
            title: Sample Task
            phase: PHASE-01
            priority: HIGH
            status: PENDING
            dependencies: []
            execution_mode: AUTOMATIC
            max_retries: 2
            ---

            # Objective
            Describe the goal of this task.

            # Expected Files
            - README.md

            # Verification Commands
            - mvn test
            """;

    private static final String DEFAULT_HYBRID_WORKFLOW = """
            workflow_id: WF-HYBRID-001
            workflow_name: Risk-Aware Hybrid Execution Workflow
            version: "1.0"
            description: Runs automatic tasks automatically and requires approval for manual/critical tasks.

            execution_strategy:
              type: SEQUENTIAL_DAG
              max_parallel_tasks: 1
              override_task_execution_mode: false

            approval_policy:
              mode: HYBRID
              auto_approve_when:
                execution_mode_is: AUTOMATIC
                priority_not_in:
                  - CRITICAL
              require_approval_when:
                execution_mode_is: MANUAL
                priority_in:
                  - CRITICAL
              show_rendered_prompt_preview: true
              allow_prompt_editing: true

            retry_policy:
              max_retries: 2
              backoff_strategy: EXPONENTIAL
              initial_delay_seconds: 5
              backoff_multiplier: 3
              inject_verification_errors: true

            timeout_policy:
              default_task_timeout_seconds: 900
              verification_timeout_seconds: 300
              graceful_cancel_seconds: 5
              on_timeout: CANCEL_AND_RETRY

            task_dependencies:
              source_dir: tasks
              validate_dag_before_start: true
              fail_on_circular_dependency: true
              fail_on_missing_dependency: true

            completion_conditions:
              require_all_tasks_completed_or_skipped: true
              require_independent_verification_pass: true
              forbid_direct_running_to_completed: true

            failure_handling:
              on_approval_rejected: PAUSE_FOR_INTERVENTION
              on_verification_failure: TRANSITION_TO_RETRYING
              on_retries_exhausted: PAUSE_FOR_INTERVENTION
              preserve_checkpoint_on_failure: true
            """;
}
