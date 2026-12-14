package dev.flowpilot.workspace.task;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DagValidationException;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers, parses, and validates FLOWPILOT task files ({@code tasks/phase-XX/TASK-XXX.md}) into an immutable
 * {@link TaskGraph} (DOC-202, DOC-301, TASK-034).
 */
public class TaskManager {

    private static final Logger log = LoggerFactory.getLogger(TaskManager.class);
    private static final String PHASE_DIR_PREFIX = "phase-";
    private static final String MARKDOWN_EXTENSION = ".md";

    private final ProjectManager projectManager;
    private final TaskParser taskParser;

    /**
     * Creates a stateless {@code TaskManager} with default {@link ProjectManager} and {@link TaskParser}.
     */
    public TaskManager() {
        this(new ProjectManager(), new TaskParser());
    }

    /**
     * Creates a {@code TaskManager} using explicit {@link ProjectManager} and {@link TaskParser} collaborators.
     *
     * @param projectManager workspace configuration loader
     * @param taskParser     Markdown/YAML frontmatter task parser
     */
    public TaskManager(ProjectManager projectManager, TaskParser taskParser) {
        this.projectManager = Objects.requireNonNull(projectManager, "projectManager must not be null");
        this.taskParser = Objects.requireNonNull(taskParser, "taskParser must not be null");
    }

    /**
     * Loads {@code .flowpilot/project.yaml} under {@code workspaceRoot}, discovers all task definitions
     * matching {@code <tasks_dir>/phase-XX/TASK-XXX.md}, and builds a validated {@link TaskGraph}.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @return validated immutable {@link TaskGraph}
     * @throws ConfigurationException if configuration, containment, or task file parsing fails
     * @throws DagValidationException if task IDs duplicate or dependencies are missing or cyclic
     */
    public TaskGraph loadTaskGraph(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return loadTaskGraph(projectManager.loadProject(workspaceRoot));
    }

    /**
     * Discovers all task definitions matching {@code <tasks_dir>/phase-XX/TASK-XXX.md} using an already validated
     * {@link ProjectConfig} and builds a validated {@link TaskGraph}.
     *
     * @param config validated workspace configuration
     * @return validated immutable {@link TaskGraph}
     * @throws ConfigurationException if containment checks or task parsing fail
     * @throws DagValidationException if task IDs duplicate or dependencies are missing or cyclic
     */
    public TaskGraph loadTaskGraph(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        Path tasksDir = config.resolvedTasksDir();
        if (Files.isSymbolicLink(tasksDir) && !Files.exists(tasksDir)) {
            throw new ConfigurationException("Configured tasks_dir is a dangling symlink");
        }
        if (!Files.exists(tasksDir, LinkOption.NOFOLLOW_LINKS)) {
            return TaskGraph.empty();
        }
        if (!Files.isDirectory(tasksDir)) {
            throw new ConfigurationException("Configured tasks_dir is not a directory: " + config.paths().tasksDir());
        }

        List<Path> phaseDirs = listSortedPhaseDirectories(tasksDir);
        List<Path> discoveredTaskFiles = new ArrayList<>();
        for (Path phaseDir : phaseDirs) {
            String relPhaseDir = toRelativeSlashPath(config.workspaceRoot(), phaseDir);
            Path containedPhaseDir = config.resolvePath(relPhaseDir);
            discoveredTaskFiles.addAll(listSortedMarkdownFiles(containedPhaseDir, relPhaseDir));
        }

        discoveredTaskFiles.sort(Comparator.comparing(p -> toRelativeSlashPath(config.workspaceRoot(), p)));

        List<TaskDefinition> definitions = new ArrayList<>(discoveredTaskFiles.size());
        for (Path taskFile : discoveredTaskFiles) {
            String relTaskFile = toRelativeSlashPath(config.workspaceRoot(), taskFile);
            definitions.add(parseWithFileContext(relTaskFile, () -> taskParser.parseFile(config, relTaskFile)));
        }

        TaskGraph graph = validateDag(definitions);
        log.debug("Loaded TaskGraph with {} task(s) from {}", graph.size(), config.paths().tasksDir());
        return graph;
    }

    /**
     * Discovers and validates all {@code phase-XX/*.md} task files directly under {@code tasksDir} without
     * requiring a {@code .flowpilot/project.yaml} file.
     *
     * @param tasksDir root tasks directory containing {@code phase-*} subdirectories
     * @return validated immutable {@link TaskGraph}
     * @throws ConfigurationException if {@code tasksDir} is invalid, escapes containment via symlink, or parsing fails
     * @throws DagValidationException if duplicate IDs, missing dependencies, or cycles exist
     */
    public TaskGraph loadTaskGraphFromDirectory(Path tasksDir) {
        Objects.requireNonNull(tasksDir, "tasksDir must not be null");
        Path normalizedTasksDir = tasksDir.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalizedTasksDir) && !Files.exists(normalizedTasksDir)) {
            throw new ConfigurationException("Tasks directory is a dangling symlink");
        }
        if (!Files.exists(normalizedTasksDir, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(normalizedTasksDir)) {
            throw new ConfigurationException("Tasks directory does not exist or is not a directory");
        }

        Path realTasksRoot;
        try {
            realTasksRoot = normalizedTasksDir.toRealPath();
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to resolve canonical tasks directory", ex);
        }

        List<Path> phaseDirs = listSortedPhaseDirectories(normalizedTasksDir);
        List<Path> discoveredTaskFiles = new ArrayList<>();
        for (Path phaseDir : phaseDirs) {
            String phaseName = phaseDir.getFileName().toString();
            verifyContainedUnderDir(realTasksRoot, phaseDir, phaseName);
            discoveredTaskFiles.addAll(listSortedMarkdownFiles(phaseDir, phaseName));
        }
        discoveredTaskFiles.sort(Comparator.comparing(p -> toRelativeSlashPath(normalizedTasksDir, p)));

        List<TaskDefinition> definitions = new ArrayList<>(discoveredTaskFiles.size());
        for (Path taskFile : discoveredTaskFiles) {
            String rel = toRelativeSlashPath(normalizedTasksDir, taskFile);
            verifyContainedUnderDir(realTasksRoot, taskFile, rel);
            definitions.add(parseWithFileContext(rel, () -> taskParser.parseFile(taskFile)));
        }
        return validateDag(definitions);
    }

    private static TaskDefinition parseWithFileContext(
            String relativeTaskPath,
            java.util.function.Supplier<TaskDefinition> parseAction
    ) {
        try {
            return parseAction.get();
        } catch (ConfigurationException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains(relativeTaskPath)) {
                throw ex;
            }
            throw new ConfigurationException(
                    "Failed to parse task file '" + relativeTaskPath + "': " + ex.getMessage(), ex);
        }
    }

    /**
     * Parses a single standalone task Markdown file via {@link TaskParser}.
     *
     * @param taskFile path to the task Markdown file
     * @return parsed {@link TaskDefinition}
     */
    public TaskDefinition parseTaskFile(Path taskFile) {
        return taskParser.parseFile(taskFile);
    }

    /**
     * Parses a single task file contained inside {@code config.workspaceRoot()}.
     *
     * @param config   validated workspace configuration
     * @param taskFile workspace-relative or contained path
     * @return parsed {@link TaskDefinition}
     */
    public TaskDefinition parseTaskFile(ProjectConfig config, Path taskFile) {
        return taskParser.parseFile(config, taskFile);
    }

    /**
     * Validates a collection of {@link TaskDefinition} entries and constructs an immutable {@link TaskGraph}.
     *
     * @param tasks collection of task definitions
     * @return validated {@link TaskGraph}
     * @throws DagValidationException if validation detects duplicate IDs, missing dependencies, or cycles
     */
    public TaskGraph validateDag(Collection<TaskDefinition> tasks) {
        return TaskGraph.of(tasks);
    }

    private static List<Path> listSortedPhaseDirectories(Path tasksDir) {
        List<Path> phaseDirs = new ArrayList<>();
        try (Stream<Path> entries = Files.list(tasksDir)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString();
                if (!name.startsWith(PHASE_DIR_PREFIX)) {
                    continue;
                }
                if (Files.isSymbolicLink(entry) && !Files.exists(entry)) {
                    throw new ConfigurationException("Phase directory is a dangling symlink: " + name);
                }
                if (!Files.isDirectory(entry)) {
                    throw new ConfigurationException("Phase entry is not a directory: " + name);
                }
                phaseDirs.add(entry);
            }
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to list task phase directories", ex);
        }
        phaseDirs.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return phaseDirs;
    }

    private static List<Path> listSortedMarkdownFiles(Path phaseDir, String displayPhasePath) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> entries = Files.list(phaseDir)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString();
                if (!name.toLowerCase(Locale.ROOT).endsWith(MARKDOWN_EXTENSION)) {
                    continue;
                }
                if (Files.isSymbolicLink(entry) && !Files.exists(entry)) {
                    throw new ConfigurationException("Task file is a dangling symlink: " + displayPhasePath + "/" + name);
                }
                if (Files.isDirectory(entry)) {
                    throw new ConfigurationException("Task Markdown entry is a directory: " + displayPhasePath + "/" + name);
                }
                files.add(entry);
            }
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to list task files in " + displayPhasePath, ex);
        }
        files.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return files;
    }

    private static void verifyContainedUnderDir(Path realRoot, Path candidate, String displayPath) {
        if (Files.isSymbolicLink(candidate) && !Files.exists(candidate)) {
            throw new ConfigurationException("Path escapes tasks root via dangling symlink: " + displayPath);
        }
        try {
            Path realCandidate = candidate.toRealPath();
            if (!realCandidate.startsWith(realRoot)) {
                throw new ConfigurationException("Path escapes tasks root via symlink: " + displayPath);
            }
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to verify containment for " + displayPath, ex);
        }
    }

    private static String toRelativeSlashPath(Path baseDir, Path target) {
        return baseDir.toAbsolutePath().normalize()
                .relativize(target.toAbsolutePath().normalize())
                .toString()
                .replace('\\', '/');
    }
}
