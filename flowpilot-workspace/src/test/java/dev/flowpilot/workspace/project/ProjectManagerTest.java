package dev.flowpilot.workspace.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectManagerTest {

    private final ProjectManager manager = new ProjectManager();

    @Test
    void shouldLoadRepositoryProjectYamlCleanly() {
        Path repoRoot = findRepositoryRoot();
        ProjectConfig config = manager.loadProject(repoRoot);

        assertThat(config.workspaceRoot()).isEqualTo(repoRoot.toAbsolutePath().normalize());
        assertThat(config.project().id()).isEqualTo("flowpilot");
        assertThat(config.project().language()).isEqualTo("java");
        assertThat(config.project().javaVersion()).isEqualTo("21");
        assertThat(config.project().buildTool()).isEqualTo("maven");
        assertThat(config.defaults().executionMode()).isEqualTo(ExecutionMode.HYBRID);
        assertThat(config.defaults().preferredAdapter()).isEqualTo("antigravity-cli");
        assertThat(config.defaults().fallbackAdapters()).containsExactly("python-sdk-bridge");
        assertThat(config.defaults().maxPromptTokens()).isEqualTo(16000);
        assertThat(config.defaults().taskTimeoutSeconds()).isEqualTo(900);
        assertThat(config.defaults().maxRetries()).isEqualTo(2);

        assertThat(config.resolvedDocsDir()).isEqualTo(config.workspaceRoot().resolve("docs"));
        assertThat(config.resolvedTasksDir()).isEqualTo(config.workspaceRoot().resolve("tasks"));
        assertThat(config.resolvedDatabaseFile()).isEqualTo(config.workspaceRoot().resolve(".flowpilot/state.db"));
        assertThat(config.resolvedActiveRuleFiles()).hasSize(3)
                .allSatisfy(path -> assertThat(path.startsWith(config.workspaceRoot())).isTrue());
        assertThat(config.verification().requireIndependentVerification()).isTrue();
        assertThat(config.verification().commandAllowlistPrefixes()).contains("mvn", "java");
        assertThat(config.verification().commandDenylistPatterns()).contains("rm -rf /", "git push --force");
    }

    @Test
    void shouldInitializeAndReloadDefaultProjectConfiguration(@TempDir Path tempDir) {
        Path workspace = tempDir.resolve("Sample Workspace");
        ProjectConfig initialized = manager.initProject(workspace);

        Path configFile = ProjectManager.configFilePath(workspace);
        assertThat(Files.isRegularFile(configFile)).isTrue();
        assertThat(Files.isDirectory(initialized.resolvedRulesDir())).isTrue();
        assertThat(Files.isDirectory(initialized.resolvedTemplatesDir())).isTrue();
        assertThat(Files.isDirectory(initialized.resolvedLogsDir())).isTrue();
        assertThat(initialized.project().id()).isEqualTo("sample-workspace");
        assertThat(initialized.project().name()).isEqualTo("Sample Workspace");
        assertThat(initialized.defaults().executionMode()).isEqualTo(ExecutionMode.HYBRID);

        ProjectConfig reloaded = manager.loadProject(workspace);
        assertThat(reloaded).isEqualTo(initialized);

        assertThatThrownBy(() -> manager.initProject(workspace))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("already exists");

        ProjectManager.ProjectInitOptions overwriteOptions = new ProjectManager.ProjectInitOptions(
                "custom-id", "Custom Project", ExecutionMode.AUTOMATIC, true);
        ProjectConfig overwritten = manager.initProject(workspace, overwriteOptions);
        assertThat(overwritten.project().id()).isEqualTo("custom-id");
        assertThat(overwritten.project().name()).isEqualTo("Custom Project");
        assertThat(overwritten.defaults().executionMode()).isEqualTo(ExecutionMode.AUTOMATIC);
    }

    @Test
    void shouldRejectMissingEmptyOrMalformedProjectConfigurations(@TempDir Path tempDir) throws IOException {
        Path missingRoot = tempDir.resolve("does-not-exist");
        assertThatThrownBy(() -> manager.loadProject(missingRoot))
                .isInstanceOf(ConfigurationException.class);

        Path emptyWorkspace = tempDir.resolve("empty-ws");
        Files.createDirectories(emptyWorkspace);
        assertThatThrownBy(() -> manager.loadProject(emptyWorkspace))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("not found");

        Path fileAsRoot = tempDir.resolve("not-a-directory.txt");
        Files.writeString(fileAsRoot, "data", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> manager.loadProject(fileAsRoot))
                .isInstanceOf(ConfigurationException.class);

        Path blankConfigWs = tempDir.resolve("blank-config");
        writeProjectYaml(blankConfigWs, "   \n");
        assertThatThrownBy(() -> manager.loadProject(blankConfigWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("empty");

        Path malformedWs = tempDir.resolve("malformed");
        writeProjectYaml(malformedWs, "project:\n  id: [unterminated\n");
        assertThatThrownBy(() -> manager.loadProject(malformedWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid project configuration");

        Path unknownKeyWs = tempDir.resolve("unknown-key");
        writeProjectYaml(unknownKeyWs, validYaml() + "\nextra_unknown_block:\n  foo: bar\n");
        assertThatThrownBy(() -> manager.loadProject(unknownKeyWs))
                .isInstanceOf(ConfigurationException.class);

        Path badModeWs = tempDir.resolve("bad-mode");
        writeProjectYaml(badModeWs, validYaml().replace("execution_mode: HYBRID", "execution_mode: TURBO"));
        assertThatThrownBy(() -> manager.loadProject(badModeWs))
                .isInstanceOf(ConfigurationException.class);

        Path negativeRetriesWs = tempDir.resolve("negative-retries");
        writeProjectYaml(negativeRetriesWs, validYaml().replace("max_retries: 2", "max_retries: -1"));
        assertThatThrownBy(() -> manager.loadProject(negativeRetriesWs))
                .isInstanceOf(ConfigurationException.class);

        Path missingFieldWs = tempDir.resolve("missing-field");
        writeProjectYaml(missingFieldWs, validYaml().replace("  max_prompt_tokens: 16000\n", ""));
        assertThatThrownBy(() -> manager.loadProject(missingFieldWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("max_prompt_tokens");
    }

    @Test
    void shouldRejectWorkspacePathEscapesAcrossAllConfiguredPaths(@TempDir Path tempDir) throws IOException {
        for (String escapingPath : List.of(
                "'../outside'",
                "'docs/../../outside'",
                "'..\\outside'",
                "'/etc/passwd'",
                "'C:\\Windows\\System32'",
                "\"subdir\\0bad\"")) {
            Path ws = tempDir.resolve("escape-" + Math.abs(escapingPath.hashCode()));
            writeProjectYaml(ws, validYaml().replace("docs_dir: docs", "docs_dir: " + escapingPath));
            assertThatThrownBy(() -> manager.loadProject(ws))
                    .isInstanceOf(ConfigurationException.class);
        }

        // Escape inside rules.active must also be rejected
        Path ruleEscapeWs = tempDir.resolve("rule-escape");
        writeProjectYaml(ruleEscapeWs, validYaml().replace(
                ".flowpilot/rules/coding-standards.md", "../outside-rule.md"));
        assertThatThrownBy(() -> manager.loadProject(ruleEscapeWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Escape inside defaults.workflow must also be rejected
        Path workflowEscapeWs = tempDir.resolve("workflow-escape");
        writeProjectYaml(workflowEscapeWs, validYaml().replace(
                "workflows/hybrid.yaml", "../../evil.yaml"));
        assertThatThrownBy(() -> manager.loadProject(workflowEscapeWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");
    }

    @Test
    void shouldNormalizeRelativePathsContainingDotSegmentsInsideWorkspace(@TempDir Path tempDir)
            throws IOException {
        Path ws = tempDir.resolve("normalized-ws");
        String yaml = validYaml()
                .replace("docs_dir: docs", "docs_dir: ./docs/../docs/spec")
                .replace("tasks_dir: tasks", "tasks_dir: tasks/./phase-items/..");
        writeProjectYaml(ws, yaml);

        ProjectConfig config = manager.loadProject(ws);
        assertThat(config.resolvedDocsDir()).isEqualTo(config.workspaceRoot().resolve("docs/spec"));
        assertThat(config.resolvedTasksDir()).isEqualTo(config.workspaceRoot().resolve("tasks"));
        assertThat(config.resolvePath(".flowpilot/./state.db"))
                .isEqualTo(config.workspaceRoot().resolve(".flowpilot/state.db"));
    }

    private static Path findRepositoryRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve(".flowpilot/project.yaml"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Unable to locate FLOWPILOT repository root from current working directory");
    }

    private static void writeProjectYaml(Path workspaceRoot, String yaml) throws IOException {
        Path configFile = ProjectManager.configFilePath(workspaceRoot);
        Files.createDirectories(configFile.getParent());
        Files.writeString(configFile, yaml, StandardCharsets.UTF_8);
    }

    private static String validYaml() {
        return """
                project:
                  id: test-project
                  name: Test Project
                  version: 0.1.0
                  language: java
                  java_version: "21"
                  build_tool: maven
                  primary_doc_language: en
                paths:
                  docs_dir: docs
                  tasks_dir: tasks
                  workflows_dir: workflows
                  skills_dir: skills
                  rules_dir: .flowpilot/rules
                  templates_dir: .flowpilot/templates
                  database_file: .flowpilot/state.db
                  logs_dir: .flowpilot/logs
                defaults:
                  workflow: workflows/hybrid.yaml
                  execution_mode: HYBRID
                  preferred_adapter: antigravity-cli
                  fallback_adapters:
                    - python-sdk-bridge
                  allow_experimental_adapters: false
                  sandbox_enabled: true
                  max_prompt_tokens: 16000
                  task_timeout_seconds: 900
                  max_retries: 2
                rules:
                  active:
                    - .flowpilot/rules/coding-standards.md
                verification:
                  require_independent_verification: true
                  command_allowlist_prefixes:
                    - mvn
                  command_denylist_patterns:
                    - "rm -rf /"
                """;
    }
}
