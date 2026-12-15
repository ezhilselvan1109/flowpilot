package dev.flowpilot.workspace.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TaskParserTest {

    private final TaskParser parser = new TaskParser();
    private final ProjectManager projectManager = new ProjectManager();

    @Test
    void shouldParseAllRepositoryTaskFilesAsFixtures() throws IOException {
        Path repoRoot = findRepositoryRoot();
        ProjectConfig config = projectManager.loadProject(repoRoot);

        List<Path> taskFiles;
        try (Stream<Path> walk = Files.walk(config.resolvedTasksDir())) {
            taskFiles = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith("TASK-"))
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        }

        assertThat(taskFiles).hasSize(47);
        for (Path file : taskFiles) {
            TaskDefinition task = parser.parseFile(config, file);
            assertThat(task.id()).isNotNull();
            assertThat(task.title()).isNotBlank();
            assertThat(task.phase()).startsWith("PHASE-");
            assertThat(task.objective()).isNotBlank();
            assertThat(task.verificationCommands()).isNotEmpty();
            assertThat(task.timeoutSeconds()).isEqualTo(900);
            assertThat(task.metadata()).containsKey("status");
        }

        TaskDefinition task033 = parser.parseFile(config, "tasks/phase-03/TASK-033.md");
        assertThat(task033.id()).isEqualTo(new TaskId("TASK-033"));
        assertThat(task033.priority()).isEqualTo(Priority.HIGH);
        assertThat(task033.executionMode()).isEqualTo(ExecutionMode.AUTOMATIC);
        assertThat(task033.dependencies()).containsExactly(new TaskId("TASK-012"));
        assertThat(task033.expectedFiles()).containsExactly(
                "flowpilot-workspace/src/main/java/dev/flowpilot/workspace/task/TaskParser.java",
                "flowpilot-workspace/src/test/java/dev/flowpilot/workspace/task/TaskParserTest.java");
        assertThat(task033.verificationCommands())
                .containsExactly("mvn -pl flowpilot-workspace test -Dtest=TaskParserTest");
    }

    @Test
    void shouldExtractMetadataSectionsBackticksLabeledBulletsAndPreserveOrdering(@TempDir Path tempDir)
            throws IOException {
        String content = "\uFEFF" + """
                ---
                id: TASK-901
                title:   Full Feature Verification \r
                phase: PHASE-03
                priority: CRITICAL
                status: READY
                dependencies:
                  - TASK-011
                  - TASK-012
                execution_mode: HYBRID
                max_retries: 3
                timeout_seconds: 420
                ---

                # Objective
                Verify clean extraction across CRLF and UTF-8 multilingual text: தமிழ் 🎯

                # Scope
                Parser extraction and validation scope.

                # Instructions
                ```bash
                # This comment inside a code fence must not split sections
                echo "ok"
                ```
                1. Execute steps cleanly.

                # Technical Requirements
                - **Encoding:** Explicit UTF-8

                # Constraints
                - **Safety:** Zero path escapes

                # Expected Files
                - `src/main/java/A.java`
                - src/main/java/B.java
                - **Doc file:** `docs/design.md`

                # Acceptance Criteria
                - **Correctness:** Preserves all shell arguments.
                - Second requirement cleanly captured.

                # Verification Commands
                - `mvn -q clean verify -DskipTests=false`
                - **Check tests:** `mvn -pl flowpilot-workspace test -Dtest="A,B"`
                - java -version

                # Failure Conditions
                - Missing frontmatter delimiter.

                # Completion Requirements
                - Exit code `0`.

                # Next Task
                - `TASK-902`
                """.replace("\n", "\r\n");

        Path taskFile = tempDir.resolve("TASK-901.md");
        Files.writeString(taskFile, content, StandardCharsets.UTF_8);

        TaskDefinition parsed = parser.parseFile(taskFile);
        TaskDefinition parsedAgain = parser.parseFile(taskFile);
        assertThat(parsed).isEqualTo(parsedAgain);

        assertThat(parsed.id()).isEqualTo(new TaskId("TASK-901"));
        assertThat(parsed.title()).isEqualTo("Full Feature Verification");
        assertThat(parsed.phase()).isEqualTo("PHASE-03");
        assertThat(parsed.priority()).isEqualTo(Priority.CRITICAL);
        assertThat(parsed.dependencies()).containsExactly(new TaskId("TASK-011"), new TaskId("TASK-012"));
        assertThat(parsed.executionMode()).isEqualTo(ExecutionMode.HYBRID);
        assertThat(parsed.maxRetries()).isEqualTo(3);
        assertThat(parsed.timeoutSeconds()).isEqualTo(420);
        assertThat(parsed.objective()).contains("தமிழ் 🎯");

        assertThat(parsed.expectedFiles()).containsExactly(
                "src/main/java/A.java",
                "src/main/java/B.java",
                "docs/design.md");
        assertThat(parsed.acceptanceCriteria()).containsExactly(
                "Correctness: Preserves all shell arguments.",
                "Second requirement cleanly captured.");
        assertThat(parsed.verificationCommands()).containsExactly(
                "mvn -q clean verify -DskipTests=false",
                "mvn -pl flowpilot-workspace test -Dtest=\"A,B\"",
                "java -version");

        assertThat(parsed.metadata())
                .containsEntry("status", "READY")
                .containsEntry("scope", "Parser extraction and validation scope.")
                .containsEntry("next_task", "- `TASK-902`");
        assertThat(parsed.metadata().get("instructions")).contains("# This comment inside a code fence");
        assertThat(parsed.metadata().get("technical_requirements")).isEqualTo("- **Encoding:** Explicit UTF-8");
    }

    @Test
    void shouldAllowEmptyOrOmittedOptionalSections() {
        String minimalWithEmptyOptional = """
                ---
                id: TASK-902
                title: Minimal Valid Task
                phase: PHASE-03
                priority: LOW
                status: PENDING
                dependencies: []
                execution_mode: AUTOMATIC
                max_retries: 0
                ---

                # Objective
                Parse minimal valid specification.

                # Scope

                # Expected Files

                # Acceptance Criteria

                # Verification Commands
                - `mvn test`
                """;

        TaskDefinition task = parser.parse(minimalWithEmptyOptional, 600);
        assertThat(task.id()).isEqualTo(new TaskId("TASK-902"));
        assertThat(task.dependencies()).isEmpty();
        assertThat(task.maxRetries()).isZero();
        assertThat(task.timeoutSeconds()).isEqualTo(600);
        assertThat(task.expectedFiles()).isEmpty();
        assertThat(task.acceptanceCriteria()).isEmpty();
        assertThat(task.verificationCommands()).containsExactly("mvn test");
        assertThat(task.metadata()).containsOnlyKeys("status").containsEntry("status", "PENDING");
    }

    @Test
    void shouldRejectInvalidFrontmatterEnumsRetriesIdentifiersAndMandatorySections(@TempDir Path tempDir)
            throws IOException {
        // Blank / missing / unterminated / empty frontmatter
        assertThatThrownBy(() -> parser.parse("   "))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("empty");
        assertThatThrownBy(() -> parser.parse("# Objective\nNo frontmatter"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("opening delimiter");
        assertThatThrownBy(() -> parser.parse("---\nid: TASK-001\n# Objective\nNo close"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("closing '---'");
        assertThatThrownBy(() -> parser.parse("---\n   \n---\n# Objective\nEmpty fm"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("must not be empty");

        // Malformed YAML, duplicate YAML keys, unknown YAML key, wrong field types
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("title: Valid Task", "title: [bad")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid YAML frontmatter");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("max_retries: 2", "max_retries: 2\nmax_retries: 1")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid YAML frontmatter");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("max_retries: 2", "max_retries: 2\nunknown_key: true")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid YAML frontmatter");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("dependencies: []", "dependencies: TASK-011")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid YAML frontmatter");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("max_retries: 2", "max_retries: \"2\"")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid YAML frontmatter");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("max_retries: 2", "max_retries: 1.5")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid YAML frontmatter");

        // Missing each required frontmatter field
        for (String line : List.of(
                "id: TASK-900\n",
                "title: Valid Task\n",
                "phase: PHASE-03\n",
                "priority: HIGH\n",
                "status: PENDING\n",
                "dependencies: []\n",
                "execution_mode: AUTOMATIC\n",
                "max_retries: 2\n")) {
            assertThatThrownBy(() -> parser.parse(validMarkdown().replace(line, "")))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Missing");
        }

        // Invalid enums
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("priority: HIGH", "priority: URGENT")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("priority");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("status: PENDING", "status: BOGUS")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("status");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("execution_mode: AUTOMATIC", "execution_mode: TURBO")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("execution_mode");

        // Invalid retries & timeout
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("max_retries: 2", "max_retries: -1")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("max_retries");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("max_retries: 2", "max_retries: 2\ntimeout_seconds: 0")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("timeout_seconds");
        assertThatThrownBy(() -> parser.parse(validMarkdown(), 0))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("defaultTimeoutSeconds");

        // Invalid / self / duplicate task identifiers
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("id: TASK-900", "id: BAD-900")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid task id");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("dependencies: []", "dependencies: [\"TASK-900\"]")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("depend on itself");
        assertThatThrownBy(() -> parser.parse(
                validMarkdown().replace("dependencies: []", "dependencies: [\"TASK-011\", \"TASK-011\"]")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Duplicate dependency");
        assertThatThrownBy(() -> parser.parse(
                validMarkdown().replace("dependencies: []", "dependencies: [\"BAD\"]")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid dependency TaskId");

        // Missing, empty, or malformed mandatory Markdown sections
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("# Objective\nValid objective.", "")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("# Objective");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("Valid objective.", "   ")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("# Objective");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("# Verification Commands\n- `mvn test`", "")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("# Verification Commands");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("- `mvn test`", "   ")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("# Verification Commands");
        assertThatThrownBy(() -> parser.parse(validMarkdown().replace("- `mvn test`", "not a bullet command")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("expected bullet item");
        assertThatThrownBy(() -> parser.parse(validMarkdown() + "\n# Objective\nDuplicate heading"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Duplicate Markdown section");
        assertThatThrownBy(() -> parser.parse("---\nid: TASK-900\ntitle: Valid\nphase: PHASE-03\npriority: HIGH\nstatus: PENDING\ndependencies: []\nexecution_mode: AUTOMATIC\nmax_retries: 2\n---\nOrphan prose\n# Objective\nOk\n# Verification Commands\n- `mvn test`"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("before first");
        assertThatThrownBy(() -> parser.parse(validMarkdown() + "\n#"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("empty Markdown heading");
        assertThatThrownBy(() -> parser.parse(validMarkdown() + "\n# Instructions\n```java\nint x = 1;"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("unterminated fenced code block");

        // Invalid UTF-8 bytes
        Path badUtf8 = tempDir.resolve("TASK-999.md");
        Files.write(badUtf8, new byte[] { (byte) 0xFF, (byte) 0xFE, 0x00 });
        assertThatThrownBy(() -> parser.parseFile(badUtf8))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid UTF-8");
    }

    @Test
    void shouldEnforceWorkspaceContainmentNullChecksAndMinimalErrorDisclosure(@TempDir Path tempDir)
            throws IOException {
        Path ws = tempDir.resolve("task-ws");
        projectManager.initProject(ws);
        ProjectConfig config = projectManager.loadProject(ws);
        String hostMarker = ws.toAbsolutePath().toString();

        assertThatThrownBy(() -> parser.parse((String) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parseFile((Path) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parseFile((ProjectConfig) null, "tasks/TASK-001.md"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parseFile(config, (String) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parseFile(config, (Path) null)).isInstanceOf(NullPointerException.class);

        // Missing file inside workspace does not leak host root path
        assertThatThrownBy(() -> parser.parseFile(config, "tasks/phase-03/TASK-MISSING.md"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("TASK-MISSING.md")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(hostMarker));

        // Traversal & external absolute paths rejected cleanly
        assertThatThrownBy(() -> parser.parseFile(config, "../outside-task.md"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(hostMarker));

        Path externalTask = Files.writeString(tempDir.resolve("external-TASK-777.md"),
                validMarkdown(), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> parser.parseFile(config, externalTask))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(hostMarker));
    }

    @Test
    void shouldRejectSymlinkedTaskFilesOutsideWorkspaceWhenOsPermitsSymlinks(@TempDir Path tempDir)
            throws IOException {
        Path probeTarget = Files.createDirectories(tempDir.resolve("symlink-probe-target"));
        createSymbolicLinkOrAssume(tempDir.resolve("symlink-probe-link"), probeTarget);

        Path ws = tempDir.resolve("task-sym-ws");
        projectManager.initProject(ws);
        ProjectConfig config = projectManager.loadProject(ws);
        Path externalTask = Files.writeString(tempDir.resolve("external-TASK-777.md"),
                validMarkdown(), StandardCharsets.UTF_8);
        Files.createDirectories(ws.resolve("tasks/phase-03"));
        createSymbolicLinkOrAssume(ws.resolve("tasks/phase-03/TASK-777.md"), externalTask);
        assertThatThrownBy(() -> parser.parseFile(config, "tasks/phase-03/TASK-777.md"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");
    }

    private static Path findRepositoryRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve(".flowpilot/project.yaml"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Unable to locate FLOWPILOT repository root");
    }

    private static void createSymbolicLinkOrAssume(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | SecurityException | FileSystemException ex) {
            Assumptions.assumeTrue(false,
                    "OS/user environment does not permit symbolic link creation: " + ex.getMessage());
        }
    }

    private static String validMarkdown() {
        return """
                ---
                id: TASK-900
                title: Valid Task
                phase: PHASE-03
                priority: HIGH
                status: PENDING
                dependencies: []
                execution_mode: AUTOMATIC
                max_retries: 2
                ---

                # Objective
                Valid objective.

                # Expected Files
                - `src/Example.java`

                # Acceptance Criteria
                - Passes checks.

                # Verification Commands
                - `mvn test`
                """;
    }
}
