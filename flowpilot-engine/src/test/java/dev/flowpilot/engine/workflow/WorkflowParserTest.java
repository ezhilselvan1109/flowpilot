package dev.flowpilot.engine.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import dev.flowpilot.workspace.task.TaskGraph;
import dev.flowpilot.workspace.task.TaskManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkflowParserTest {

    private final WorkflowParser parser = new WorkflowParser();
    private final WorkflowValidator validator = new WorkflowValidator();

    @Test
    void parsesAndValidatesAllRepositoryWorkflowDefinitionsAgainstRepoTaskGraph() {
        Path repoRoot = locateRepoRoot();
        ProjectConfig projectConfig = new ProjectManager().loadProject(repoRoot);
        TaskGraph repoGraph = new TaskManager().loadTaskGraph(repoRoot);

        WorkflowDefinition defaultWorkflow = parser.parse(projectConfig);
        validator.validateWithProject(defaultWorkflow, projectConfig, repoGraph);
        assertThat(defaultWorkflow.workflowId()).isNotBlank();

        List<String> repoWorkflows = List.of(
                "workflows/sequential.yaml",
                "workflows/manual.yaml",
                "workflows/automatic.yaml",
                "workflows/hybrid.yaml"
        );
        for (String relativePath : repoWorkflows) {
            WorkflowDefinition definition = parser.parse(repoRoot, repoRoot.resolve(relativePath));
            validator.validateWithProject(definition, projectConfig, repoGraph);
            assertThat(validator.resolveTasks(definition, repoGraph)).hasSameSizeAs(repoGraph.orderedTasks());
        }

        WorkflowDefinition manual = parser.parse(repoRoot, repoRoot.resolve("workflows/manual.yaml"));
        assertThat(manual.approvalPolicy().mode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(manual.approvalPolicy().requireApprovalForAllTasks()).isTrue();

        WorkflowDefinition automatic = parser.parse(repoRoot, repoRoot.resolve("workflows/automatic.yaml"));
        assertThat(automatic.approvalPolicy().mode()).isEqualTo(ApprovalMode.AUTOMATIC);

        WorkflowDefinition hybrid = parser.parse(repoRoot, repoRoot.resolve("workflows/hybrid.yaml"));
        assertThat(hybrid.approvalPolicy().mode()).isEqualTo(ApprovalMode.HYBRID);
        assertThat(hybrid.approvalPolicy().requireApprovalWhen()).isPresent();
    }

    @Test
    void rejectsUnknownPropertiesDuplicateKeysAndMissingRequiredSections() {
        String baseYaml = validMinimalWorkflowYaml();

        String unknownPropertyYaml = baseYaml + "\nextra_unsupported_flag: true\n";
        assertThatThrownBy(() -> parser.parseYaml(unknownPropertyYaml, "unknown-prop.yaml"))
                .isInstanceOf(ConfigurationException.class);

        String duplicateKeyYaml = baseYaml + "\nworkflow_name: \"Duplicate\"\n";
        assertThatThrownBy(() -> parser.parseYaml(duplicateKeyYaml, "duplicate.yaml"))
                .isInstanceOf(ConfigurationException.class);

        String missingSectionYaml = baseYaml.replace("failure_handling:\n  preserve_checkpoint_on_failure: true\n", "");
        assertThatThrownBy(() -> parser.parseYaml(missingSectionYaml, "missing-section.yaml"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("failure_handling");

        assertThatThrownBy(() -> parser.parseYaml("   \n", "empty.yaml"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("empty");
    }

    @Test
    void rejectsInvalidEnumValuesAndInvalidNumericBounds() {
        String invalidModeYaml = validMinimalWorkflowYaml()
                .replace("mode: SEQUENTIAL_MAGIC", "mode: NOT_A_MODE")
                .replace("mode: AUTOMATIC", "mode: NOT_A_MODE");
        assertThatThrownBy(() -> parser.parseYaml(invalidModeYaml, "bad-mode.yaml"))
                .isInstanceOf(ConfigurationException.class);

        String negativeRetriesYaml = validMinimalWorkflowYaml()
                .replace("max_retries: 2", "max_retries: -1");
        assertThatThrownBy(() -> parser.parseYaml(negativeRetriesYaml, "negative-retries.yaml"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("max_retries");

        String zeroTimeoutYaml = validMinimalWorkflowYaml()
                .replace("default_task_timeout_seconds: 120", "default_task_timeout_seconds: 0");
        assertThatThrownBy(() -> parser.parseYaml(zeroTimeoutYaml, "zero-timeout.yaml"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("default_task_timeout_seconds");

        String badTotalTimeoutYaml = validMinimalWorkflowYaml()
                + "  max_total_run_seconds: 60\n";
        WorkflowDefinition badTotal = parser.parseYaml(
                validMinimalWorkflowYaml().replace(
                        "  on_timeout: CANCEL_AND_RETRY\n",
                        "  max_total_run_seconds: 60\n  on_timeout: CANCEL_AND_RETRY\n"),
                "bad-total.yaml");
        assertThatThrownBy(() -> validator.validate(badTotal))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("max_total_run_seconds");
    }

    @Test
    void rejectsUnsupportedStrategyAndUnknownPhaseOrTaskReferences() {
        TaskGraph sampleGraph = TaskGraph.of(List.of(
                task("TASK-011", "PHASE-01"),
                task("TASK-012", "PHASE-01")
        ));

        WorkflowDefinition badStrategy = parser.parseYaml(
                validMinimalWorkflowYaml().replace("type: SEQUENTIAL", "type: CHAOS_MODE"),
                "bad-strategy.yaml");
        assertThatThrownBy(() -> validator.validateAgainstTaskGraph(badStrategy, sampleGraph))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("execution_strategy.type");

        WorkflowDefinition unknownPhase = parser.parseYaml(
                validMinimalWorkflowYaml().replace(
                        "  source_dir: tasks\n",
                        "  source_dir: tasks\n  include_phases: [\"PHASE-99\"]\n"),
                "unknown-phase.yaml");
        assertThatThrownBy(() -> validator.validateAgainstTaskGraph(unknownPhase, sampleGraph))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("PHASE-99");

        WorkflowDefinition unknownTask = parser.parseYaml(
                validMinimalWorkflowYaml().replace(
                        "  source_dir: tasks\n",
                        "  source_dir: tasks\n  include_tasks: [\"TASK-999\"]\n"),
                "unknown-task.yaml");
        assertThatThrownBy(() -> validator.validateAgainstTaskGraph(unknownTask, sampleGraph))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("TASK-999");

        WorkflowDefinition validFilter = parser.parseYaml(
                validMinimalWorkflowYaml().replace(
                        "  source_dir: tasks\n",
                        "  source_dir: tasks\n  include_phases: [\"PHASE-01\"]\n  include_tasks: [\"TASK-012\"]\n"),
                "valid-filter.yaml");
        validator.validateAgainstTaskGraph(validFilter, sampleGraph);
        assertThat(validator.resolveTasks(validFilter, sampleGraph))
                .extracting(t -> t.id().value())
                .containsExactly("TASK-012");
    }

    @Test
    void enforcesWorkspaceContainmentWhenLoadingWorkflowFile(@TempDir Path tempDir) throws Exception {
        Path workspace = tempDir.resolve("workspace");
        Path workflowsDir = workspace.resolve("workflows");
        Files.createDirectories(workflowsDir);

        Path outsideFile = tempDir.resolve("outside-workflow.yaml");
        Files.writeString(outsideFile, validMinimalWorkflowYaml(), StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse(workspace, outsideFile))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        Path validFile = workflowsDir.resolve("test.yaml");
        Files.writeString(validFile, validMinimalWorkflowYaml(), StandardCharsets.UTF_8);
        WorkflowDefinition loaded = parser.parse(workspace, validFile);
        assertThat(loaded.workflowId()).isEqualTo("wf-test");
    }

    private static TaskDefinition task(String id, String phase) {
        return new TaskDefinition(
                new TaskId(id),
                "Title " + id,
                phase,
                Priority.HIGH,
                List.of(),
                ExecutionMode.AUTOMATIC,
                1,
                120,
                "Objective for " + id,
                List.of("README.md"),
                List.of("Criterion 1"),
                List.of("mvn test"),
                Map.of()
        );
    }

    private static Path locateRepoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null && !Files.exists(current.resolve(".flowpilot").resolve("project.yaml"))) {
            current = current.getParent();
        }
        if (current == null) {
            throw new IllegalStateException("Could not locate repository root from current directory");
        }
        return current;
    }

    private static String validMinimalWorkflowYaml() {
        return """
                workflow_id: wf-test
                workflow_name: Test Sequential Workflow
                version: "1.0.0"
                execution_strategy:
                  type: SEQUENTIAL
                  max_parallel_tasks: 1
                  stop_on_first_unrecovered_failure: true
                  deterministic_ordering: true
                approval_policy:
                  mode: AUTOMATIC
                  require_approval_for_all_tasks: false
                  show_rendered_prompt_preview: true
                  allow_prompt_editing: false
                  allow_skip_action: true
                  approval_timeout_seconds: 0
                  halt_on_security_denylist_match: true
                retry_policy:
                  max_retries: 2
                  backoff_strategy: EXPONENTIAL
                  initial_delay_seconds: 5
                  backoff_multiplier: 2.0
                  inject_verification_errors: true
                  require_approval_before_retry: false
                  non_retryable_errors:
                    - SECURITY_POLICY_VIOLATION
                timeout_policy:
                  default_task_timeout_seconds: 120
                  verification_timeout_seconds: 60
                  graceful_cancel_seconds: 10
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
                  require_audit_approval_record: true
                failure_handling:
                  preserve_checkpoint_on_failure: true
                """;
    }
}
