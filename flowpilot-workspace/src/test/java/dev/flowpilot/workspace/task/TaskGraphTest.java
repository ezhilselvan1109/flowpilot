package dev.flowpilot.workspace.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DagValidationException;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TaskGraphTest {

    private final ProjectManager projectManager = new ProjectManager();
    private final TaskManager taskManager = new TaskManager();

    @Test
    void shouldHandleEmptyAndSingleTaskGraphsAndExposeImmutableViews() {
        TaskGraph empty = TaskGraph.empty();
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.size()).isZero();
        assertThat(empty.orderedTasks()).isEmpty();
        assertThat(empty.topologicalOrder()).isEmpty();
        assertThat(empty.readyTasks(Set.of())).isEmpty();
        assertThat(empty.phases()).isEmpty();
        assertThat(TaskGraph.of(List.of()).isEmpty()).isTrue();

        TaskId t1Id = new TaskId("TASK-001");
        TaskDefinition t1 = task("TASK-001", "PHASE-01");
        TaskGraph single = TaskGraph.of(List.of(t1));

        assertThat(single.size()).isEqualTo(1);
        assertThat(single.contains(t1Id)).isTrue();
        assertThat(single.getTask(t1Id)).isEqualTo(t1);
        assertThat(single.findTask(new TaskId("TASK-999"))).isEmpty();
        assertThat(single.dependenciesOf(t1Id)).isEmpty();
        assertThat(single.dependentsOf(t1Id)).isEmpty();
        assertThat(single.readyTasks(Set.of())).containsExactly(t1);
        assertThat(single.readyTasks(Set.of(t1Id))).isEmpty();
        assertThat(single.phases()).containsExactly("PHASE-01");

        // All exposed collections must be strictly unmodifiable
        assertThatThrownBy(() -> single.orderedTasks().add(t1))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.topologicalOrder().add(t1Id))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.tasksById().put(new TaskId("TASK-002"), t1))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.dependenciesOf(t1Id).add(t1Id))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.dependentsOf(t1Id).add(t1Id))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.readyTasks(Set.of()).add(t1))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.phases().add("PHASE-99"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void shouldOrderLinearIndependentChainsAndApplyPhaseAndTaskIdTieBreakingDeterministically() {
        // Linear chain + multiple independent chains + phase & TaskId tie-breaking (including 4-digit ID and PHASE-10)
        TaskDefinition p01t01 = task("TASK-001", "PHASE-01");
        TaskDefinition p01t10 = task("TASK-010", "PHASE-01", "TASK-001");
        TaskDefinition p02t09 = task("TASK-009", "PHASE-02");
        TaskDefinition p02t100 = task("TASK-100", "PHASE-02", "TASK-009");
        TaskDefinition p02t1000 = task("TASK-1000", "PHASE-02");
        TaskDefinition p10t02 = task("TASK-002", "PHASE-10");

        List<TaskDefinition> baselineInput = List.of(p10t02, p02t1000, p02t100, p01t10, p02t09, p01t01);
        TaskGraph baseline = TaskGraph.of(baselineInput);

        // Step-by-step trace with Kahn's min-heap comparator (phase ascending, TaskId numeric ascending):
        // Initial ready: p01t01 (PHASE-01, TASK-001), p02t09 (PHASE-02, TASK-009), p02t1000 (PHASE-02, TASK-1000), p10t02 (PHASE-10, TASK-002)
        // 1. Pop p01t01 -> unlocks p01t10 (PHASE-01, TASK-010)
        // 2. Pop p01t10
        // 3. Pop p02t09 -> unlocks p02t100 (PHASE-02, TASK-100 < TASK-1000)
        // 4. Pop p02t100
        // 5. Pop p02t1000
        // 6. Pop p10t02
        List<TaskId> expectedOrder = List.of(
                new TaskId("TASK-001"),
                new TaskId("TASK-010"),
                new TaskId("TASK-009"),
                new TaskId("TASK-100"),
                new TaskId("TASK-1000"),
                new TaskId("TASK-002"));

        assertThat(baseline.topologicalOrder()).isEqualTo(expectedOrder);
        assertEveryDependencyPrecedesDependent(baseline);

        // Shuffled collections must produce the exact same order
        Random random = new Random(20261214L);
        List<TaskDefinition> shuffled = new ArrayList<>(baselineInput);
        for (int trial = 0; trial < 20; trial++) {
            Collections.shuffle(shuffled, random);
            assertThat(TaskGraph.of(shuffled).topologicalOrder()).isEqualTo(expectedOrder);
        }

        // Ready-task progression check
        assertThat(baseline.readyTasks(Set.of()))
                .extracting(TaskDefinition::id)
                .containsExactly(
                        new TaskId("TASK-001"),
                        new TaskId("TASK-009"),
                        new TaskId("TASK-1000"),
                        new TaskId("TASK-002"));
        assertThat(baseline.readyTasks(Set.of(new TaskId("TASK-001"), new TaskId("TASK-009"))))
                .extracting(TaskDefinition::id)
                .containsExactly(
                        new TaskId("TASK-010"),
                        new TaskId("TASK-100"),
                        new TaskId("TASK-1000"),
                        new TaskId("TASK-002"));
    }

    @Test
    void shouldRejectDuplicateIdsMissingDependenciesSelfDependencyAndExactCycles() {
        // Null checks
        assertThatThrownBy(() -> TaskGraph.of(null)).isInstanceOf(NullPointerException.class);
        List<TaskDefinition> withNull = new ArrayList<>();
        withNull.add(null);
        assertThatThrownBy(() -> TaskGraph.of(withNull)).isInstanceOf(NullPointerException.class);

        // Duplicate TaskId
        assertThatThrownBy(() -> TaskGraph.of(List.of(
                task("TASK-001", "PHASE-01"),
                task("TASK-001", "PHASE-02"))))
                .isInstanceOf(DagValidationException.class)
                .hasMessageContaining("Duplicate task ID")
                .hasMessageContaining("TASK-001");

        // Missing dependency
        assertThatThrownBy(() -> TaskGraph.of(List.of(
                task("TASK-002", "PHASE-01", "TASK-404"))))
                .isInstanceOf(DagValidationException.class)
                .hasMessageContaining("missing dependency")
                .hasMessageContaining("TASK-404");

        // Self-dependency enforced both in TaskDefinition invariant and TaskParser/TaskManager
        assertThatThrownBy(() -> task("TASK-005", "PHASE-01", "TASK-005"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("depend on itself");

        // Two-node cycle: TASK-001 <-> TASK-002
        List<TaskDefinition> twoNodeCycle = List.of(
                task("TASK-001", "PHASE-01", "TASK-002"),
                task("TASK-002", "PHASE-01", "TASK-001"));
        assertCycleReportedAccurately(twoNodeCycle);

        // Multi-node cycle with downstream non-cycle node TASK-004 and independent root TASK-000
        // TASK-004 -> TASK-001 -> TASK-002 -> TASK-003 -> TASK-001
        List<TaskDefinition> multiNodeCycle = List.of(
                task("TASK-000", "PHASE-00"),
                task("TASK-001", "PHASE-01", "TASK-002"),
                task("TASK-002", "PHASE-01", "TASK-003"),
                task("TASK-003", "PHASE-01", "TASK-001"),
                task("TASK-004", "PHASE-02", "TASK-001"));
        String cycleMessage = assertCycleReportedAccurately(multiNodeCycle);
        assertThat(cycleMessage)
                .doesNotContain("TASK-000")
                .doesNotContain("TASK-004");
    }

    @Test
    void shouldValidate600TaskGraphUnder200MillisecondsNfr011() {
        List<TaskDefinition> largeTasks = buildDeterministic600TaskDag();
        assertThat(largeTasks).hasSize(600);

        // Warm up JIT to reduce cold-start variance before timed measurement
        for (int i = 0; i < 3; i++) {
            TaskGraph warmup = TaskGraph.of(largeTasks);
            assertThat(warmup.size()).isEqualTo(600);
        }

        List<TaskDefinition> shuffledLarge = new ArrayList<>(largeTasks);
        Collections.shuffle(shuffledLarge, new Random(99L));

        long startNanos = System.nanoTime();
        TaskGraph graph = TaskGraph.of(shuffledLarge);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(graph.size()).isEqualTo(600);
        assertEveryDependencyPrecedesDependent(graph);
        assertThat(elapsedMillis)
                .withFailMessage("600-task DAG validation took %d ms (SLA < 200 ms)", elapsedMillis)
                .isLessThan(200L);
        System.out.printf("NFR-011 measured 600-task DAG validation time: %d ms%n", elapsedMillis);
    }

    @Test
    void shouldLoadRepository47TaskDagAcrossAllPhasesCleanly() {
        Path repoRoot = findRepositoryRoot();
        TaskGraph repoGraph = taskManager.loadTaskGraph(repoRoot);

        assertThat(repoGraph.size()).isEqualTo(47);
        assertEveryDependencyPrecedesDependent(repoGraph);
        assertThat(repoGraph.phases())
                .containsExactly(
                        "PHASE-00", "PHASE-01", "PHASE-02", "PHASE-03", "PHASE-04",
                        "PHASE-05", "PHASE-06", "PHASE-07", "PHASE-08", "PHASE-09", "PHASE-10");
        assertThat(repoGraph.dependenciesOf(new TaskId("TASK-034")))
                .containsExactly(new TaskId("TASK-033"));
        assertThat(repoGraph.dependentsOf(new TaskId("TASK-034")))
                .containsExactlyInAnyOrder(new TaskId("TASK-041"), new TaskId("TASK-093"));
        assertThat(repoGraph.topologicalOrder().get(0)).isEqualTo(new TaskId("TASK-001"));
    }

    @Test
    void shouldDiscoverTasksAcrossPhasesIgnoreNonPhaseMarkdownAndRejectMalformedOrEscapingTasks(
            @TempDir Path tempDir) throws IOException {
        Path ws = tempDir.resolve("dag-ws");
        projectManager.initProject(ws);
        ProjectConfig config = projectManager.loadProject(ws);

        // Non-phase files under tasks/ and non-.md files inside phase-* must be ignored safely
        writeUtf8(ws.resolve("tasks/README.md"), "# Index");
        writeUtf8(ws.resolve("tasks/phase-01/notes.txt"), "notes");
        writeUtf8(ws.resolve("tasks/phase-02/TASK-002.md"), markdownTask("TASK-002", "PHASE-02", List.of("TASK-001")));
        writeUtf8(ws.resolve("tasks/phase-01/TASK-001.md"), markdownTask("TASK-001", "PHASE-01", List.of()));

        TaskGraph loaded = taskManager.loadTaskGraph(ws);
        assertThat(loaded.topologicalOrder())
                .containsExactly(new TaskId("TASK-001"), new TaskId("TASK-002"));

        // Direct directory loading works identically
        TaskGraph dirLoaded = taskManager.loadTaskGraphFromDirectory(ws.resolve("tasks"));
        assertThat(dirLoaded.topologicalOrder()).isEqualTo(loaded.topologicalOrder());

        // Malformed task file fails explicitly instead of silent skip
        writeUtf8(ws.resolve("tasks/phase-02/TASK-003.md"), "---\nid: BAD-ID\n---\n# Objective\nBad");
        assertThatThrownBy(() -> taskManager.loadTaskGraph(config))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("TASK-003.md");

        // Self-dependency in a task file fails cleanly
        Files.deleteIfExists(ws.resolve("tasks/phase-02/TASK-003.md"));
        writeUtf8(ws.resolve("tasks/phase-02/TASK-004.md"), markdownTask("TASK-004", "PHASE-02", List.of("TASK-004")));
        assertThatThrownBy(() -> taskManager.loadTaskGraph(config))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("depend on itself");

        // Workspace containment via project.yaml tasks_dir traversal rejected
        Path escapedWs = tempDir.resolve("escaped-tasks-ws");
        projectManager.initProject(escapedWs);
        Path cfgFile = ProjectManager.configFilePath(escapedWs);
        String escapedYaml = Files.readString(cfgFile, StandardCharsets.UTF_8)
                .replace("tasks_dir: \"tasks\"", "tasks_dir: \"../outside-tasks\"")
                .replace("tasks_dir: tasks", "tasks_dir: ../outside-tasks");
        assertThat(escapedYaml).contains("../outside-tasks");
        Files.writeString(cfgFile, escapedYaml, StandardCharsets.UTF_8);
        assertThatThrownBy(() -> taskManager.loadTaskGraph(escapedWs))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");
    }

    @Test
    void shouldRejectExternalSymlinksDuringTaskDiscoveryWhenOsPermitsSymlinks(@TempDir Path tempDir)
            throws IOException {
        Path probeTarget = Files.createDirectories(tempDir.resolve("symlink-probe-target"));
        createSymbolicLinkOrAssume(tempDir.resolve("symlink-probe-link"), probeTarget);

        Path ws = tempDir.resolve("symlink-tasks-ws");
        projectManager.initProject(ws);
        Files.createDirectories(ws.resolve("tasks/phase-01"));
        Path externalTask = writeUtf8(tempDir.resolve("external-TASK-888.md"),
                markdownTask("TASK-888", "PHASE-01", List.of()));
        createSymbolicLinkOrAssume(ws.resolve("tasks/phase-01/TASK-888.md"), externalTask);

        assertThatThrownBy(() -> taskManager.loadTaskGraph(ws))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");
    }

    private static String assertCycleReportedAccurately(List<TaskDefinition> cyclicTasks) {
        Map<TaskId, TaskDefinition> map = new HashMap<>();
        for (TaskDefinition task : cyclicTasks) {
            map.put(task.id(), task);
        }

        Throwable thrown = null;
        try {
            TaskGraph.of(cyclicTasks);
        } catch (DagValidationException ex) {
            thrown = ex;
        }
        assertThat(thrown)
                .isInstanceOf(DagValidationException.class)
                .hasMessageContaining("Circular dependency detected:");

        String message = thrown.getMessage();
        String pathPart = message.substring(message.indexOf(':') + 1).trim();
        String[] nodes = pathPart.split("\\s*->\\s*");
        assertThat(nodes.length).isGreaterThanOrEqualTo(3);
        assertThat(nodes[0]).isEqualTo(nodes[nodes.length - 1]);

        for (int i = 0; i < nodes.length - 1; i++) {
            TaskId from = new TaskId(nodes[i]);
            TaskId to = new TaskId(nodes[i + 1]);
            assertThat(map.get(from).dependencies())
                    .withFailMessage("Reported edge %s -> %s is not an actual dependency", from, to)
                    .contains(to);
        }
        return message;
    }

    private static void assertEveryDependencyPrecedesDependent(TaskGraph graph) {
        Map<TaskId, Integer> position = new HashMap<>(graph.size() * 2);
        List<TaskId> order = graph.topologicalOrder();
        for (int i = 0; i < order.size(); i++) {
            position.put(order.get(i), i);
        }
        assertThat(position).hasSize(graph.size());
        for (TaskDefinition task : graph.orderedTasks()) {
            int taskPos = position.get(task.id());
            for (TaskId dep : task.dependencies()) {
                assertThat(position.get(dep))
                        .withFailMessage("Dependency %s appeared at %d >= dependent %s at %d",
                                dep, position.get(dep), task.id(), taskPos)
                        .isLessThan(taskPos);
            }
        }
    }

    private static List<TaskDefinition> buildDeterministic600TaskDag() {
        List<TaskDefinition> tasks = new ArrayList<>(600);
        for (int i = 1; i <= 600; i++) {
            String phase = String.format("PHASE-%02d", (i - 1) / 60);
            String id = String.format("TASK-%04d", i);
            List<String> deps = new ArrayList<>();
            if (i > 1) {
                deps.add(String.format("TASK-%04d", i - 1));
            }
            if (i > 10 && i % 5 == 0) {
                deps.add(String.format("TASK-%04d", i - 7));
            }
            tasks.add(task(id, phase, deps.toArray(String[]::new)));
        }
        return tasks;
    }

    private static TaskDefinition task(String id, String phase, String... dependencyIds) {
        List<TaskId> deps = new ArrayList<>(dependencyIds.length);
        for (String dep : dependencyIds) {
            deps.add(new TaskId(dep));
        }
        return new TaskDefinition(
                new TaskId(id),
                "Title for " + id,
                phase,
                Priority.HIGH,
                deps,
                ExecutionMode.AUTOMATIC,
                2,
                900,
                "Objective for " + id,
                List.of("src/" + id + ".java"),
                List.of("Passes check"),
                List.of("mvn test"),
                Map.of("status", "PENDING"));
    }

    private static String markdownTask(String id, String phase, List<String> dependencies) {
        String depsYaml = dependencies.stream()
                .map(d -> "\"" + d + "\"")
                .reduce((a, b) -> a + ", " + b)
                .map(s -> "[" + s + "]")
                .orElse("[]");
        return """
                ---
                id: %s
                title: Generated %s
                phase: %s
                priority: HIGH
                status: PENDING
                dependencies: %s
                execution_mode: AUTOMATIC
                max_retries: 2
                ---

                # Objective
                Execute %s safely.

                # Expected Files
                - `src/%s.java`

                # Acceptance Criteria
                - Passes checks.

                # Verification Commands
                - `mvn test`
                """.formatted(id, id, phase, depsYaml, id, id);
    }

    private static Path writeUtf8(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content, StandardCharsets.UTF_8);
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
}
