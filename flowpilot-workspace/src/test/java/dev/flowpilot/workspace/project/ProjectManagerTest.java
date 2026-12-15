package dev.flowpilot.workspace.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectManagerTest {

    private final ProjectManager manager = new ProjectManager();

    @Test
    void shouldLoadRepositoryProjectYamlAndVerifyAllResolvedAccessors() {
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
        assertThat(config.resolvedWorkflowsDir()).isEqualTo(config.workspaceRoot().resolve("workflows"));
        assertThat(config.resolvedSkillsDir()).isEqualTo(config.workspaceRoot().resolve("skills"));
        assertThat(config.resolvedRulesDir()).isEqualTo(config.workspaceRoot().resolve(".flowpilot/rules"));
        assertThat(config.resolvedTemplatesDir()).isEqualTo(config.workspaceRoot().resolve(".flowpilot/templates"));
        assertThat(config.resolvedDatabaseFile()).isEqualTo(config.workspaceRoot().resolve(".flowpilot/state.db"));
        assertThat(config.resolvedLogsDir()).isEqualTo(config.workspaceRoot().resolve(".flowpilot/logs"));
        assertThat(config.resolvedDefaultWorkflow()).isEqualTo(config.workspaceRoot().resolve("workflows/hybrid.yaml"));
        assertThat(config.resolvedActiveRuleFiles()).hasSize(3)
                .containsExactly(
                        config.workspaceRoot().resolve(".flowpilot/rules/coding-standards.md"),
                        config.workspaceRoot().resolve(".flowpilot/rules/verification-rules.md"),
                        config.workspaceRoot().resolve(".flowpilot/rules/security-policy.md"));
        assertThat(config.verification().requireIndependentVerification()).isTrue();
        assertThat(config.verification().commandAllowlistPrefixes()).contains("mvn", "java");
        assertThat(config.verification().commandDenylistPatterns()).contains("rm -rf /", "git push --force");
    }

    @Test
    void shouldInitializeReloadOverwriteAndProtectExistingConfiguration(@TempDir Path tempDir) throws IOException {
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

        String sentinelYaml = Files.readString(configFile, StandardCharsets.UTF_8);
        assertThatThrownBy(() -> manager.initProject(workspace))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("already exists");
        assertThat(Files.readString(configFile, StandardCharsets.UTF_8)).isEqualTo(sentinelYaml);

        ProjectManager.ProjectInitOptions overwriteOptions = new ProjectManager.ProjectInitOptions(
                "custom-id", "Custom Project", ExecutionMode.AUTOMATIC, true);
        ProjectConfig overwritten = manager.initProject(workspace, overwriteOptions);
        assertThat(overwritten.project().id()).isEqualTo("custom-id");
        assertThat(overwritten.project().name()).isEqualTo("Custom Project");
        assertThat(overwritten.defaults().executionMode()).isEqualTo(ExecutionMode.AUTOMATIC);
        try (Stream<Path> entries = Files.list(configFile.getParent())) {
            assertThat(entries.map(p -> p.getFileName().toString()))
                    .noneMatch(name -> name.endsWith(".tmp"));
        }
    }

    @Test
    void shouldHandleConcurrentInitializationDeterministicallyWithoutOverwritingWinner(@TempDir Path tempDir)
            throws Exception {
        for (int round = 0; round < 5; round++) {
            Path workspace = tempDir.resolve("concurrent-ws-" + round);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                List<Future<String>> futures = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    String projectId = "proj-" + i;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await();
                        try {
                            ProjectConfig cfg = manager.initProject(workspace,
                                    new ProjectManager.ProjectInitOptions(
                                            projectId, "Project " + projectId, ExecutionMode.HYBRID, false));
                            return "OK:" + cfg.project().id();
                        } catch (ConfigurationException ex) {
                            return "ERR:" + ex.getMessage();
                        }
                    }));
                }

                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();

                List<String> results = new ArrayList<>();
                for (Future<String> future : futures) {
                    results.add(future.get(10, TimeUnit.SECONDS));
                }

                assertThat(results).hasSize(2);
                assertThat(results.stream().filter(r -> r.startsWith("OK:")).count()).isEqualTo(1);
                assertThat(results.stream().filter(r -> r.startsWith("ERR:")).toList())
                        .singleElement()
                        .satisfies(msg -> assertThat(msg).contains("already exists"));

                ProjectConfig loaded = manager.loadProject(workspace);
                assertThat(Files.isDirectory(loaded.resolvedRulesDir())).isTrue();
                assertThat(Files.isDirectory(loaded.resolvedTemplatesDir())).isTrue();
                assertThat(Files.isDirectory(loaded.resolvedLogsDir())).isTrue();
            } catch (ExecutionException ex) {
                throw new AssertionError("Concurrent init failed unexpectedly", ex);
            } finally {
                executor.shutdownNow();
                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    @Test
    void shouldCleanUpNewlyCreatedDirectoriesOnFailureWhilePreservingPreExistingUserFiles(@TempDir Path tempDir)
            throws IOException {
        Path existingUserWs = tempDir.resolve("partial-failure-ws");
        Files.createDirectories(existingUserWs);
        Path existingUserFile = Files.writeString(
                existingUserWs.resolve("README.txt"), "preserve me", StandardCharsets.UTF_8);

        // Pre-create .flowpilot/logs as a regular file so rules & templates dirs get created and must roll back.
        Files.createDirectories(existingUserWs.resolve(".flowpilot"));
        Path blockingLogsFile = Files.writeString(
                existingUserWs.resolve(".flowpilot/logs"), "existing log file", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> manager.initProject(existingUserWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("not a directory");

        // Pre-existing user data stays intact; newly created empty subdirs were cleaned up on rollback.
        assertThat(Files.readString(existingUserFile, StandardCharsets.UTF_8)).isEqualTo("preserve me");
        assertThat(Files.readString(blockingLogsFile, StandardCharsets.UTF_8)).isEqualTo("existing log file");
        assertThat(Files.exists(existingUserWs.resolve(".flowpilot/rules"))).isFalse();
        assertThat(Files.exists(existingUserWs.resolve(".flowpilot/templates"))).isFalse();
        assertThat(Files.exists(ProjectManager.configFilePath(existingUserWs))).isFalse();

        // Pre-existing directory at .flowpilot/project.yaml must also be rejected even when overwrite=true.
        Path dirAtConfigWs = tempDir.resolve("dir-at-config-ws");
        Path blockingConfigDir = ProjectManager.configFilePath(dirAtConfigWs);
        Files.createDirectories(blockingConfigDir);
        ProjectManager.ProjectInitOptions overwrite = new ProjectManager.ProjectInitOptions(
                "fail-id", "Fail Project", ExecutionMode.HYBRID, true);
        assertThatThrownBy(() -> manager.initProject(dirAtConfigWs, overwrite))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("not a regular file");
        assertThat(Files.isDirectory(blockingConfigDir)).isTrue();
    }

    @Test
    void shouldRejectNullArgumentsMissingSectionsFieldsAndInvalidBoundaries(@TempDir Path tempDir)
            throws IOException {
        assertThatThrownBy(() -> manager.loadProject(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> manager.initProject(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> manager.initProject(tempDir, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ProjectManager.configFilePath(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ProjectManager.ProjectInitOptions(" ", "Name", ExecutionMode.HYBRID, false))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> new ProjectManager.ProjectInitOptions("id", " ", ExecutionMode.HYBRID, false))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> new ProjectManager.ProjectInitOptions("id", "Name", null, false))
                .isInstanceOf(ConfigurationException.class);

        Path missingRoot = tempDir.resolve("does-not-exist");
        assertThatThrownBy(() -> manager.loadProject(missingRoot))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("does not exist");

        Path emptyWorkspace = tempDir.resolve("empty-ws");
        Files.createDirectories(emptyWorkspace);
        assertThatThrownBy(() -> manager.loadProject(emptyWorkspace))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("not found");

        Path fileAsRoot = tempDir.resolve("not-a-directory.txt");
        Files.writeString(fileAsRoot, "data", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> manager.loadProject(fileAsRoot))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("does not exist");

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
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid project configuration");

        Path badModeWs = tempDir.resolve("bad-mode");
        writeProjectYaml(badModeWs, validYaml().replace("execution_mode: HYBRID", "execution_mode: TURBO"));
        assertThatThrownBy(() -> manager.loadProject(badModeWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid project configuration");

        Path negativeRetriesWs = tempDir.resolve("negative-retries");
        writeProjectYaml(negativeRetriesWs, validYaml().replace("max_retries: 2", "max_retries: -1"));
        assertThatThrownBy(() -> manager.loadProject(negativeRetriesWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("max_retries");

        for (String timeout : List.of("0", "-15")) {
            Path invalidTimeoutWs = tempDir.resolve("timeout-" + timeout.replace('-', 'm'));
            writeProjectYaml(invalidTimeoutWs, validYaml().replace(
                    "task_timeout_seconds: 900", "task_timeout_seconds: " + timeout));
            assertThatThrownBy(() -> manager.loadProject(invalidTimeoutWs))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("task_timeout_seconds");
        }

        for (String tokens : List.of("0", "-100")) {
            Path invalidTokensWs = tempDir.resolve("tokens-" + tokens.replace('-', 'm'));
            writeProjectYaml(invalidTokensWs, validYaml().replace(
                    "max_prompt_tokens: 16000", "max_prompt_tokens: " + tokens));
            assertThatThrownBy(() -> manager.loadProject(invalidTokensWs))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("max_prompt_tokens");
        }

        // Missing individual required fields
        for (String lineToRemove : List.of(
                "  id: test-project\n",
                "  max_prompt_tokens: 16000\n",
                "  sandbox_enabled: true\n",
                "  require_independent_verification: true\n")) {
            Path missingFieldWs = tempDir.resolve("missing-field-" + Math.abs(lineToRemove.hashCode()));
            writeProjectYaml(missingFieldWs, validYaml().replace(lineToRemove, ""));
            assertThatThrownBy(() -> manager.loadProject(missingFieldWs))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Missing");
        }

        // Missing top-level sections
        for (String section : List.of("project", "paths", "defaults", "rules", "verification")) {
            Path missingSectionWs = tempDir.resolve("missing-section-" + section);
            writeProjectYaml(missingSectionWs, removeTopLevelSection(validYaml(), section));
            assertThatThrownBy(() -> manager.loadProject(missingSectionWs))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Missing required section: " + section);
        }
    }

    @Test
    void shouldRejectTraversalAbsoluteWindowsDriveRelativeUncNulAndRootFileTargets(@TempDir Path tempDir)
            throws IOException {
        for (String traversalPath : List.of("'../outside'", "'docs/../../outside'", "'..\\outside'")) {
            Path ws = tempDir.resolve("traversal-" + Math.abs(traversalPath.hashCode()));
            writeProjectYaml(ws, validYaml().replace("docs_dir: docs", "docs_dir: " + traversalPath));
            assertThatThrownBy(() -> manager.loadProject(ws))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("escapes workspace root");
        }

        for (String nonRelativePath : List.of(
                "'/etc/passwd'",
                "'C:\\Windows\\System32'",
                "'C:/Windows/System32'",
                "'C:outside'",
                "'D:outside'",
                "'D:subdir\\file'",
                "'\\\\server\\share\\file'",
                "'//server/share/file'")) {
            Path ws = tempDir.resolve("nonrel-" + Math.abs(nonRelativePath.hashCode()));
            writeProjectYaml(ws, validYaml().replace("docs_dir: docs", "docs_dir: " + nonRelativePath));
            assertThatThrownBy(() -> manager.loadProject(ws))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("must be relative to workspace root");
        }

        Path nulWs = tempDir.resolve("nul-char");
        writeProjectYaml(nulWs, validYaml().replace("docs_dir: docs", "docs_dir: \"subdir\\0bad\""));
        assertThatThrownBy(() -> manager.loadProject(nulWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("NUL character");

        // Workspace root "." must be rejected for file-oriented fields
        Path dbRootWs = tempDir.resolve("db-root");
        writeProjectYaml(dbRootWs, validYaml().replace(".flowpilot/state.db", "."));
        assertThatThrownBy(() -> manager.loadProject(dbRootWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("rather than root itself");

        Path workflowRootWs = tempDir.resolve("workflow-root");
        writeProjectYaml(workflowRootWs, validYaml().replace("workflows/hybrid.yaml", "docs/.."));
        assertThatThrownBy(() -> manager.loadProject(workflowRootWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("rather than root itself");

        Path validWs = tempDir.resolve("file-helper-ws");
        writeProjectYaml(validWs, validYaml());
        ProjectConfig validConfig = manager.loadProject(validWs);
        assertThat(validConfig.resolvePath(".")).isEqualTo(validConfig.workspaceRoot());
        assertThatThrownBy(() -> validConfig.resolveFilePath("."))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("rather than root itself");

        // Escape inside rules.active and defaults.workflow
        Path ruleEscapeWs = tempDir.resolve("rule-escape");
        writeProjectYaml(ruleEscapeWs, validYaml().replace(
                ".flowpilot/rules/coding-standards.md", "../outside-rule.md"));
        assertThatThrownBy(() -> manager.loadProject(ruleEscapeWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        Path workflowEscapeWs = tempDir.resolve("workflow-escape");
        writeProjectYaml(workflowEscapeWs, validYaml().replace(
                "workflows/hybrid.yaml", "../../evil.yaml"));
        assertThatThrownBy(() -> manager.loadProject(workflowEscapeWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");
    }

    @Test
    void shouldNormalizeNestedNonExistentSpacesAndUnicodePathsInsideWorkspace(@TempDir Path tempDir)
            throws IOException {
        Path ws = tempDir.resolve("normalized-ws");
        String yaml = validYaml()
                .replace("docs_dir: docs", "docs_dir: ./docs/../docs/nonexistent/deep/specs")
                .replace("tasks_dir: tasks", "tasks_dir: tasks/./unicode specs/日本語-தமிழ்");
        writeProjectYaml(ws, yaml);

        ProjectConfig config = manager.loadProject(ws);
        assertThat(config.resolvedDocsDir())
                .isEqualTo(config.workspaceRoot().resolve("docs/nonexistent/deep/specs"));
        assertThat(config.resolvedTasksDir())
                .isEqualTo(config.workspaceRoot().resolve("tasks/unicode specs/日本語-தமிழ்"));
        assertThat(config.resolvePath(".flowpilot/./state.db"))
                .isEqualTo(config.workspaceRoot().resolve(".flowpilot/state.db"));
    }

    @Test
    void shouldEnforceSymlinkContainmentForConfiguredPathsAndProjectYaml(@TempDir Path tempDir) throws IOException {
        Path probeTarget = Files.createDirectories(tempDir.resolve("symlink-probe-target"));
        Path probeLink = tempDir.resolve("symlink-probe-link");
        createSymbolicLinkOrAssume(probeLink, probeTarget);

        Path externalDir = Files.createDirectories(tempDir.resolve("external-dir"));
        Path externalFile = Files.writeString(externalDir.resolve("secret.md"), "secret", StandardCharsets.UTF_8);
        Path externalYaml = Files.writeString(externalDir.resolve("external.yaml"), validYaml(), StandardCharsets.UTF_8);
        Path nonexistentExternalDir = tempDir.resolve("nonexistent-external-dir");

        // 1. External symlink directory
        Path extDirWs = tempDir.resolve("ws-ext-dir");
        writeProjectYaml(extDirWs, validYaml());
        createSymbolicLinkOrAssume(extDirWs.resolve("docs"), externalDir);
        assertThatThrownBy(() -> manager.loadProject(extDirWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 2. External symlink file in rules.active
        Path extFileWs = tempDir.resolve("ws-ext-file");
        writeProjectYaml(extFileWs, validYaml());
        Files.createDirectories(extFileWs.resolve(".flowpilot/rules"));
        createSymbolicLinkOrAssume(extFileWs.resolve(".flowpilot/rules/coding-standards.md"), externalFile);
        assertThatThrownBy(() -> manager.loadProject(extFileWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 3. Dangling symlink pointing to non-existent external directory
        Path danglingExtWs = tempDir.resolve("ws-dangling-ext");
        writeProjectYaml(danglingExtWs, validYaml().replace("docs_dir: docs", "docs_dir: docs/nested"));
        createSymbolicLinkOrAssume(danglingExtWs.resolve("docs"), nonexistentExternalDir);
        assertThatThrownBy(() -> manager.loadProject(danglingExtWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 4. Legitimate internal symlink allowed
        Path internalWs = tempDir.resolve("ws-internal-symlink");
        writeProjectYaml(internalWs, validYaml().replace("docs_dir: docs", "docs_dir: docs_alias/sub"));
        Path realInternalDocs = Files.createDirectories(internalWs.resolve("docs/sub"));
        assertThat(Files.isDirectory(realInternalDocs)).isTrue();
        createSymbolicLinkOrAssume(internalWs.resolve("docs_alias"), internalWs.resolve("docs"));
        ProjectConfig internalConfig = manager.loadProject(internalWs);
        assertThat(internalConfig.resolvedDocsDir()).isEqualTo(internalConfig.workspaceRoot().resolve("docs_alias/sub"));

        // 5. Nested symlink escape through internal directory symlink
        Path nestedEscapeWs = tempDir.resolve("ws-nested-escape");
        writeProjectYaml(nestedEscapeWs, validYaml().replace("docs_dir: docs", "docs_dir: docs_alias/escape"));
        Path nestedDocs = Files.createDirectories(nestedEscapeWs.resolve("docs"));
        createSymbolicLinkOrAssume(nestedDocs.resolve("escape"), externalDir);
        createSymbolicLinkOrAssume(nestedEscapeWs.resolve("docs_alias"), nestedDocs);
        assertThatThrownBy(() -> manager.loadProject(nestedEscapeWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 6. Symlinked .flowpilot directory pointing outside workspace
        Path flowpilotSymlinkWs = Files.createDirectories(tempDir.resolve("ws-flowpilot-symlink"));
        Path extFlowpilot = Files.createDirectories(tempDir.resolve("ext-flowpilot"));
        Files.writeString(extFlowpilot.resolve("project.yaml"), validYaml(), StandardCharsets.UTF_8);
        createSymbolicLinkOrAssume(flowpilotSymlinkWs.resolve(".flowpilot"), extFlowpilot);
        assertThatThrownBy(() -> manager.loadProject(flowpilotSymlinkWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 7. Symlinked .flowpilot/project.yaml pointing outside workspace
        Path configFileSymlinkWs = Files.createDirectories(tempDir.resolve("ws-config-symlink"));
        Files.createDirectories(configFileSymlinkWs.resolve(".flowpilot"));
        createSymbolicLinkOrAssume(configFileSymlinkWs.resolve(".flowpilot/project.yaml"), externalYaml);
        assertThatThrownBy(() -> manager.loadProject(configFileSymlinkWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 8. Dangling .flowpilot/project.yaml symlink
        Path danglingConfigWs = Files.createDirectories(tempDir.resolve("ws-dangling-config"));
        Files.createDirectories(danglingConfigWs.resolve(".flowpilot"));
        createSymbolicLinkOrAssume(danglingConfigWs.resolve(".flowpilot/project.yaml"),
                danglingConfigWs.resolve("missing.yaml"));
        assertThatThrownBy(() -> manager.loadProject(danglingConfigWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("dangling symlink");

        // 9. Chained dangling symlink escaping outside workspace
        Path chainedDanglingWs = tempDir.resolve("ws-chained-dangling");
        writeProjectYaml(chainedDanglingWs, validYaml().replace("docs_dir: docs", "docs_dir: link1/nested"));
        createSymbolicLinkOrAssume(chainedDanglingWs.resolve("link2"), nonexistentExternalDir);
        createSymbolicLinkOrAssume(chainedDanglingWs.resolve("link1"), chainedDanglingWs.resolve("link2/sub"));
        assertThatThrownBy(() -> manager.loadProject(chainedDanglingWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 10. Internal dangling symlink whose target later traverses an external symlink (relative & with ..)
        Path danglingViaExtWs = tempDir.resolve("ws-dangling-via-ext");
        writeProjectYaml(danglingViaExtWs, validYaml().replace("docs_dir: docs", "docs_dir: dangling_alias"));
        Path subDir = Files.createDirectories(danglingViaExtWs.resolve("sub"));
        createSymbolicLinkOrAssume(subDir.resolve("ext"), externalDir);
        createSymbolicLinkOrAssume(danglingViaExtWs.resolve("dangling_alias"),
                Path.of("sub/ext/missing-sub"));
        assertThatThrownBy(() -> manager.loadProject(danglingViaExtWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 11. Symlink followed by '..' traversal canceling out in lexical normalize()
        Path symDotDotWs = tempDir.resolve("ws-symlink-dotdot");
        writeProjectYaml(symDotDotWs, validYaml().replace("docs_dir: docs", "docs_dir: escape_dir/../safe"));
        createSymbolicLinkOrAssume(symDotDotWs.resolve("escape_dir"), externalDir);
        assertThatThrownBy(() -> manager.loadProject(symDotDotWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 12. Symlink depth-limit (> MAX_SYMLINK_DEPTH) cycle rejection
        Path cycleWs = tempDir.resolve("ws-symlink-cycle");
        writeProjectYaml(cycleWs, validYaml().replace("docs_dir: docs", "docs_dir: loop_a"));
        createSymbolicLinkOrAssume(cycleWs.resolve("loop_a"), Path.of("loop_b"));
        createSymbolicLinkOrAssume(cycleWs.resolve("loop_b"), Path.of("loop_a"));
        assertThatThrownBy(() -> manager.loadProject(cycleWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("depth exceeded");
    }

    @Test
    void shouldVerifySegmentResolutionAlgorithmAgainstDanglingChainedDepthAndAbsoluteSymlinks(
            @TempDir Path tempDir) {
        Path root = tempDir.resolve("sim-ws").toAbsolutePath().normalize();
        InMemorySymlinkOps ops = new InMemorySymlinkOps(root);

        // Legitimate internal symlinks (relative and absolute inside workspaceRoot)
        ops.addDir("docs/specs");
        ops.addSymlink("docs_rel", "docs");
        ops.addSymlink("docs_abs", root.resolve("docs/specs").toString());
        assertThat(ProjectConfig.validateContainedPath(root, "docs_rel/specs", "paths.docs_dir", true, ops))
                .isEqualTo(root.resolve("docs_rel/specs"));
        assertThat(ProjectConfig.validateContainedPath(root, "docs_abs", "paths.docs_dir", true, ops))
                .isEqualTo(root.resolve("docs_abs"));

        // External symlink target (relative & absolute)
        ops.addSymlink("ext_rel", "../outside");
        ops.addSymlink("ext_abs", tempDir.resolve("outside-dir").toString());
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(root, "ext_rel/sub", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(root, "ext_abs", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root via symlink");

        // External dangling symlink and chained dangling symlink
        ops.addDanglingSymlink("dangling_ext", "../nonexistent-outside");
        ops.addDanglingSymlink("chain1", "chain2/missing");
        ops.addDanglingSymlink("chain2", "../nonexistent-outside");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(root, "dangling_ext", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(root, "chain1/leaf", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Internal dangling symlink whose target later traverses an external symlink or `ext/../safe`
        ops.addDir("nested");
        ops.addSymlink("nested/ext", "../outside-from-nested"); // escapes outside root when resolved from nested/
        ops.addSymlink("nested/ext2", "../../outside-2");
        ops.addDanglingSymlink("dangling_to_ext", "nested/ext2/missing-sub");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, "dangling_to_ext", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Critical regression: dangling symlink targeting `<external_symlink>/../safe` (must NOT cancel lexically)
        ops.addSymlink("ext_dir", "../../outside-dir");
        ops.addDanglingSymlink("dangling_dotdot_bypass", "ext_dir/../safe");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, "dangling_dotdot_bypass", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Raw configured path containing `<external_symlink>/../safe` (must NOT cancel lexically)
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, "ext_dir/../safe", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Nested internal + external symlink combination
        ops.addSymlink("docs/inner_escape", "../../outside-target");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, "docs_rel/inner_escape/sub", "paths.docs_dir", true, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Symlinked .flowpilot and project.yaml protection via validateContainedPath(..., false, ops)
        ops.addSymlink(".flowpilot", "../external-flowpilot");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, ".flowpilot/project.yaml", ".flowpilot/project.yaml", false, ops))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        InMemorySymlinkOps configOps = new InMemorySymlinkOps(root);
        configOps.addDir(".flowpilot");
        configOps.addSymlink(".flowpilot/project.yaml", "../../external.yaml");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, ".flowpilot/project.yaml", ".flowpilot/project.yaml", false, configOps))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Symlink depth-limit enforcement (> MAX_SYMLINK_DEPTH)
        configOps.addDanglingSymlink("loop_a", "loop_b");
        configOps.addDanglingSymlink("loop_b", "loop_a");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, "loop_a", "paths.docs_dir", true, configOps))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("depth exceeded");

        for (int i = 0; i < ProjectConfig.MAX_SYMLINK_DEPTH; i++) {
            configOps.addSymlink("hop_" + i, "hop_" + (i + 1));
        }
        configOps.addSymlink("hop_" + ProjectConfig.MAX_SYMLINK_DEPTH, "docs");
        assertThatThrownBy(() -> ProjectConfig.validateContainedPath(
                root, "hop_0", "paths.docs_dir", true, configOps))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("depth exceeded");
    }

    @Test
    void shouldUpdateSupportedSettingsAtomicallyAndRejectInvalidPathsWithoutMutatingFile(@TempDir Path tempDir)
            throws IOException {
        Path ws = tempDir.resolve("settings-ws");
        ProjectConfig initial = manager.initProject(ws,
                new ProjectManager.ProjectInitOptions("proj-set", "Settings Project", ExecutionMode.HYBRID, false));

        ProjectConfig updated = manager.updateSettings(ws, new ProjectManager.SettingsPatch(
                "workflows/manual.yaml",
                ExecutionMode.MANUAL,
                "mock",
                List.of("antigravity-cli"),
                true,
                false,
                8000,
                450,
                3,
                false,
                List.of("mvn", "java"),
                List.of("rm -rf /", "mkfs")
        ));

        assertThat(updated.project()).isEqualTo(initial.project());
        assertThat(updated.paths()).isEqualTo(initial.paths());
        assertThat(updated.rules()).isEqualTo(initial.rules());
        assertThat(updated.defaults().workflow()).isEqualTo("workflows/manual.yaml");
        assertThat(updated.defaults().executionMode()).isEqualTo(ExecutionMode.MANUAL);
        assertThat(updated.defaults().preferredAdapter()).isEqualTo("mock");
        assertThat(updated.defaults().fallbackAdapters()).containsExactly("antigravity-cli");
        assertThat(updated.defaults().allowExperimentalAdapters()).isTrue();
        assertThat(updated.defaults().sandboxEnabled()).isFalse();
        assertThat(updated.defaults().maxPromptTokens()).isEqualTo(8000);
        assertThat(updated.defaults().taskTimeoutSeconds()).isEqualTo(450);
        assertThat(updated.defaults().maxRetries()).isEqualTo(3);
        assertThat(updated.verification().requireIndependentVerification()).isFalse();
        assertThat(updated.verification().commandAllowlistPrefixes()).containsExactly("mvn", "java");
        assertThat(updated.verification().commandDenylistPatterns()).containsExactly("rm -rf /", "mkfs");

        String beforeFailureYaml = Files.readString(ProjectManager.configFilePath(ws), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> manager.updateSettings(ws, new ProjectManager.SettingsPatch(
                "../outside.yaml",
                null, null, null, null, null, null, null, null, null, null, null)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");
        assertThat(Files.readString(ProjectManager.configFilePath(ws), StandardCharsets.UTF_8))
                .isEqualTo(beforeFailureYaml);
    }

    private static final class InMemorySymlinkOps implements ProjectConfig.SymlinkOps {
        private final Path realRoot;
        private final Set<Path> existing = new HashSet<>();
        private final Map<Path, String> symlinks = new HashMap<>();

        InMemorySymlinkOps(Path realRoot) {
            this.realRoot = realRoot.toAbsolutePath().normalize();
            this.existing.add(this.realRoot);
        }

        void addDir(String relative) {
            Path p = realRoot.resolve(relative).normalize();
            Path cursor = p;
            while (cursor != null && cursor.startsWith(realRoot)) {
                existing.add(cursor);
                cursor = cursor.getParent();
            }
        }

        void addSymlink(String relativeLink, String target) {
            addDir(Path.of(relativeLink).getParent() == null ? "" : Path.of(relativeLink).getParent().toString());
            Path link = realRoot.resolve(relativeLink).normalize();
            existing.add(link);
            symlinks.put(link, target);
        }

        void addDanglingSymlink(String relativeLink, String target) {
            addSymlink(relativeLink, target);
        }

        @Override
        public boolean existsNoFollow(Path path) {
            return existing.contains(path.toAbsolutePath().normalize());
        }

        @Override
        public boolean isSymbolicLink(Path path) {
            return symlinks.containsKey(path.toAbsolutePath().normalize());
        }

        @Override
        public String readSymbolicLink(Path path) {
            return symlinks.get(path.toAbsolutePath().normalize());
        }

        @Override
        public Path toRealPath(Path path) {
            return path.toAbsolutePath().normalize();
        }
    }

    private static void createSymbolicLinkOrAssume(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | SecurityException | FileSystemException ex) {
            Assumptions.assumeTrue(false,
                    "OS/user environment does not permit symbolic link creation: " + ex.getMessage());
        }
    }

    private static String removeTopLevelSection(String yaml, String sectionName) {
        String[] lines = yaml.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        boolean skipping = false;
        for (String line : lines) {
            if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))) {
                skipping = line.startsWith(sectionName + ":");
            }
            if (!skipping) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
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
