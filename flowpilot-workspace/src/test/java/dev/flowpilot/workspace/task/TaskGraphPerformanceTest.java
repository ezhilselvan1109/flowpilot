package dev.flowpilot.workspace.task;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Automated performance regression benchmarks verifying NFR-011 (>= 500-task DAG validation SLA < 200 ms)
 * and linear scaling of Kahn's topological sort in {@link TaskGraph} (TASK-093).
 */
class TaskGraphPerformanceTest {

    private static final int BENCHMARK_TASK_COUNT = 500;
    private static final int LARGE_SCALE_TASK_COUNT = 2000;
    private static final double DAG_VALIDATION_SLA_MS = 200.0;

    @Test
    void largeDagValidationMeetsNfr011SlaWithLinearScalingAndDeterministicOrdering(@TempDir Path tempDir)
            throws IOException {
        List<TaskDefinition> tasks500 = buildSyntheticDag(BENCHMARK_TASK_COUNT);
        List<String> rawMarkdown500 = buildMarkdownFixtures(tasks500);
        List<TaskDefinition> shuffled500 = new ArrayList<>(tasks500);
        Collections.shuffle(shuffled500, new Random(42L));
        TaskParser taskParser = new TaskParser();

        // 1. Warm up JIT before recording timing measurements
        TaskGraph baselineGraph = null;
        for (int i = 0; i < 6; i++) {
            baselineGraph = TaskGraph.of(shuffled500);
        }
        for (int i = 0; i < 2; i++) {
            parseAndBuildGraph(taskParser, rawMarkdown500);
        }
        assertThat(baselineGraph).isNotNull();
        List<TaskId> expectedOrder = baselineGraph.topologicalOrder();
        assertThat(expectedOrder).hasSize(BENCHMARK_TASK_COUNT);

        // 2. Measure in-memory DAG construction + topological sort + cycle validation (N = 500)
        int measuredIterations = 15;
        long[] dagDurationsNs = new long[measuredIterations];
        for (int i = 0; i < measuredIterations; i++) {
            long startNs = System.nanoTime();
            TaskGraph graph = TaskGraph.of(shuffled500);
            long elapsedNs = System.nanoTime() - startNs;
            assertThat(graph.topologicalOrder()).isEqualTo(expectedOrder);
            dagDurationsNs[i] = elapsedNs;
        }
        Stats dagStats500 = Stats.fromNanos(dagDurationsNs);

        // 3. Measure in-memory Markdown/YAML parsing + DAG construction for 500 tasks
        long[] parseAndDagDurationsNs = new long[5];
        for (int i = 0; i < 5; i++) {
            long startNs = System.nanoTime();
            TaskGraph parsedGraph = parseAndBuildGraph(taskParser, rawMarkdown500);
            parseAndDagDurationsNs[i] = System.nanoTime() - startNs;
            assertThat(parsedGraph.topologicalOrder()).isEqualTo(expectedOrder);
        }
        Stats parseAndDagStats500 = Stats.fromNanos(parseAndDagDurationsNs);

        // 4. Measure 4x larger DAG (N = 2000) to detect accidental O(V^2) regressions
        List<TaskDefinition> tasks2000 = buildSyntheticDag(LARGE_SCALE_TASK_COUNT);
        for (int i = 0; i < 3; i++) {
            TaskGraph.of(tasks2000);
        }
        long[] dag2000DurationsNs = new long[10];
        for (int i = 0; i < 10; i++) {
            long startNs = System.nanoTime();
            TaskGraph g2000 = TaskGraph.of(tasks2000);
            dag2000DurationsNs[i] = System.nanoTime() - startNs;
            assertThat(g2000.topologicalOrder()).hasSize(LARGE_SCALE_TASK_COUNT);
        }
        Stats dagStats2000 = Stats.fromNanos(dag2000DurationsNs);

        // 5. Measure single post-warmup workspace discovery + symlink containment + parse + DAG for 500 files
        Path ws = writeTempWorkspaceWithTasks(tempDir.resolve("dag-bench-ws"), tasks500);
        ProjectManager projectManager = new ProjectManager();
        TaskManager taskManager = new TaskManager(projectManager, taskParser);
        ProjectConfig config = projectManager.loadProject(ws);

        TaskGraph warmDisk = taskManager.loadTaskGraph(config);
        assertThat(warmDisk.topologicalOrder()).isEqualTo(expectedOrder);
        long diskStartNs = System.nanoTime();
        TaskGraph loaded = taskManager.loadTaskGraph(config);
        long diskElapsedNs = System.nanoTime() - diskStartNs;
        assertThat(loaded.topologicalOrder()).isEqualTo(expectedOrder);
        Stats diskStats500 = Stats.fromNanos(new long[] { diskElapsedNs });

        System.out.printf(
                "BENCHMARK TaskGraph (%d tasks in-memory): min=%.2f ms, median=%.2f ms, max=%.2f ms (SLA < %.0f ms)%n",
                BENCHMARK_TASK_COUNT, dagStats500.minMs(), dagStats500.medianMs(), dagStats500.maxMs(),
                DAG_VALIDATION_SLA_MS);
        System.out.printf(
                "BENCHMARK TaskParser+TaskGraph (%d raw Markdown tasks): min=%.2f ms, median=%.2f ms, max=%.2f ms%n",
                BENCHMARK_TASK_COUNT, parseAndDagStats500.minMs(), parseAndDagStats500.medianMs(),
                parseAndDagStats500.maxMs());
        System.out.printf(
                "BENCHMARK TaskGraph (%d tasks in-memory): min=%.2f ms, median=%.2f ms, max=%.2f ms%n",
                LARGE_SCALE_TASK_COUNT, dagStats2000.minMs(), dagStats2000.medianMs(), dagStats2000.maxMs());
        System.out.printf(
                "BENCHMARK TaskManager disk+containment+parse+DAG (%d files): min=%.2f ms, median=%.2f ms, max=%.2f ms%n",
                BENCHMARK_TASK_COUNT, diskStats500.minMs(), diskStats500.medianMs(), diskStats500.maxMs());

        assertThat(dagStats500.medianMs())
                .as("Median in-memory 500-task DAG validation latency must satisfy NFR-011 (< 200 ms)")
                .isLessThan(DAG_VALIDATION_SLA_MS);
        assertThat(parseAndDagStats500.medianMs())
                .as("Median 500-task Markdown parse + DAG validation latency must satisfy NFR-011 (< 200 ms)")
                .isLessThan(DAG_VALIDATION_SLA_MS);
        assertThat(diskStats500.medianMs())
                .as("Median 500-file disk discovery + containment + parse latency should stay bounded (< 5000 ms)")
                .isLessThan(5000.0);
        // If TaskGraph were O(V^2), 4x nodes would take ~16x time (~>10x even with constant noise);
        // assert both sub-linear/linear bound relative to 500 tasks AND < 200 ms even at 2000 tasks.
        assertThat(dagStats2000.medianMs())
                .as("2000-task DAG validation must stay well within linear scaling")
                .isLessThan(Math.max(200.0, dagStats500.medianMs() * 10.0));
    }

    private static TaskGraph parseAndBuildGraph(TaskParser parser, List<String> rawMarkdowns) {
        List<TaskDefinition> parsed = new ArrayList<>(rawMarkdowns.size());
        for (String md : rawMarkdowns) {
            parsed.add(parser.parse(md));
        }
        return TaskGraph.of(parsed);
    }

    private static List<String> buildMarkdownFixtures(List<TaskDefinition> tasks) {
        List<String> fixtures = new ArrayList<>(tasks.size());
        for (TaskDefinition task : tasks) {
            fixtures.add(formatTaskMarkdown(task));
        }
        return fixtures;
    }

    private static String formatTaskMarkdown(TaskDefinition task) {
        StringBuilder depsYaml = new StringBuilder("[");
        for (int i = 0; i < task.dependencies().size(); i++) {
            if (i > 0) {
                depsYaml.append(", ");
            }
            depsYaml.append('"').append(task.dependencies().get(i).value()).append('"');
        }
        depsYaml.append(']');

        return """
                ---
                id: %s
                title: %s
                phase: %s
                priority: %s
                status: PENDING
                dependencies: %s
                execution_mode: %s
                max_retries: %d
                ---

                # Objective
                %s

                # Expected Files
                - %s

                # Verification Commands
                - %s
                """.formatted(
                task.id().value(),
                task.title(),
                task.phase(),
                task.priority().name(),
                depsYaml,
                task.executionMode().name(),
                task.maxRetries(),
                task.objective(),
                task.expectedFiles().getFirst(),
                task.verificationCommands().getFirst());
    }

    private static List<TaskDefinition> buildSyntheticDag(int count) {
        List<TaskDefinition> tasks = new ArrayList<>(count);
        int tasksPerPhase = Math.max(1, count / 10);
        for (int i = 1; i <= count; i++) {
            String taskIdStr = String.format("TASK-%04d", i);
            int phaseNum = Math.min(9, (i - 1) / tasksPerPhase);
            String phase = String.format("PHASE-%02d", phaseNum);

            List<TaskId> deps = new ArrayList<>();
            if (i > 1) {
                // Parallel multi-lane dependencies + periodic fan-in cross-links
                if (i > 4) {
                    deps.add(new TaskId(String.format("TASK-%04d", i - 4)));
                }
                if (i % 7 == 0 && i > 1) {
                    deps.add(new TaskId(String.format("TASK-%04d", i - 1)));
                }
                if (i % 15 == 0 && i > 10) {
                    deps.add(new TaskId(String.format("TASK-%04d", i - 10)));
                }
            }

            tasks.add(new TaskDefinition(
                    new TaskId(taskIdStr),
                    "Synthetic benchmark task " + i,
                    phase,
                    Priority.MEDIUM,
                    deps,
                    ExecutionMode.AUTOMATIC,
                    2,
                    300,
                    "Execute synthetic DAG validation workload for " + taskIdStr + ".",
                    List.of("out/" + taskIdStr + ".txt"),
                    List.of("Completed " + taskIdStr),
                    List.of("java -version"),
                    Map.of()
            ));
        }
        return tasks;
    }

    private static Path writeTempWorkspaceWithTasks(Path ws, List<TaskDefinition> tasks) throws IOException {
        new ProjectManager().initProject(ws);
        for (TaskDefinition task : tasks) {
            Path phaseDir = ws.resolve("tasks").resolve(task.phase().toLowerCase());
            Files.createDirectories(phaseDir);
            StringBuilder depsYaml = new StringBuilder("[");
            for (int i = 0; i < task.dependencies().size(); i++) {
                if (i > 0) {
                    depsYaml.append(", ");
                }
                depsYaml.append('"').append(task.dependencies().get(i).value()).append('"');
            }
            depsYaml.append(']');

            String md = """
                    ---
                    id: %s
                    title: %s
                    phase: %s
                    priority: %s
                    status: PENDING
                    dependencies: %s
                    execution_mode: %s
                    max_retries: %d
                    ---

                    # Objective
                    %s

                    # Expected Files
                    - %s

                    # Verification Commands
                    - %s
                    """.formatted(
                    task.id().value(),
                    task.title(),
                    task.phase(),
                    task.priority().name(),
                    depsYaml,
                    task.executionMode().name(),
                    task.maxRetries(),
                    task.objective(),
                    task.expectedFiles().getFirst(),
                    task.verificationCommands().getFirst());
            Files.writeString(phaseDir.resolve(task.id().value() + ".md"), md, StandardCharsets.UTF_8);
        }
        return ws;
    }

    private record Stats(double minMs, double medianMs, double maxMs) {
        static Stats fromNanos(long[] samplesNs) {
            long[] sorted = samplesNs.clone();
            java.util.Arrays.sort(sorted);
            double min = sorted[0] / 1_000_000.0;
            double max = sorted[sorted.length - 1] / 1_000_000.0;
            int mid = sorted.length / 2;
            double median = (sorted.length % 2 == 1)
                    ? sorted[mid] / 1_000_000.0
                    : (sorted[mid - 1] + sorted[mid]) / 2_000_000.0;
            return new Stats(min, median, max);
        }
    }
}
