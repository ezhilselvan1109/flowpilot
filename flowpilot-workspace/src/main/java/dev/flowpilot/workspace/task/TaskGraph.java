package dev.flowpilot.workspace.task;

import dev.flowpilot.domain.exception.DagValidationException;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable, validated Directed Acyclic Graph (DAG) of {@link TaskDefinition} nodes ordered
 * deterministically via Kahn's topological sort (DOC-202, DOC-301, TASK-034, NFR-011).
 *
 * <p>Tie-breaking among ready tasks uses ascending {@code phase} followed by ascending {@link TaskId}.
 */
public final class TaskGraph {

    private static final Pattern PHASE_NUMBER_PATTERN = Pattern.compile("^PHASE-(\\d+)$");
    private static final Pattern TASK_NUMBER_PATTERN = Pattern.compile("^TASK-(\\d+)$");

    /**
     * Deterministic task ordering comparator: {@code phase} ascending (numeric suffix when present),
     * then {@link TaskId} ascending (numeric suffix).
     */
    public static final Comparator<TaskDefinition> TASK_EXECUTION_COMPARATOR =
            Comparator.comparing(TaskDefinition::phase, TaskGraph::comparePhaseNames)
                    .thenComparing(TaskDefinition::id, TaskGraph::compareTaskIds);

    private static final Comparator<TaskId> TASK_ID_COMPARATOR = TaskGraph::compareTaskIds;

    private final Map<TaskId, TaskDefinition> tasksById;
    private final Map<TaskId, Set<TaskId>> dependenciesByTask;
    private final Map<TaskId, Set<TaskId>> dependentsByTask;
    private final List<TaskDefinition> orderedTasks;
    private final List<TaskId> topologicalOrder;

    private TaskGraph(
            Map<TaskId, TaskDefinition> tasksById,
            Map<TaskId, Set<TaskId>> dependenciesByTask,
            Map<TaskId, Set<TaskId>> dependentsByTask,
            List<TaskDefinition> orderedTasks,
            List<TaskId> topologicalOrder
    ) {
        this.tasksById = tasksById;
        this.dependenciesByTask = dependenciesByTask;
        this.dependentsByTask = dependentsByTask;
        this.orderedTasks = orderedTasks;
        this.topologicalOrder = topologicalOrder;
    }

    /**
     * Returns an empty immutable {@code TaskGraph}.
     *
     * @return empty DAG
     */
    public static TaskGraph empty() {
        return new TaskGraph(Map.of(), Map.of(), Map.of(), List.of(), List.of());
    }

    /**
     * Constructs and validates an immutable {@code TaskGraph} from the given tasks using Kahn's algorithm.
     *
     * @param tasks task definitions to index, validate, and topologically sort
     * @return validated immutable {@code TaskGraph}
     * @throws DagValidationException if duplicate task IDs, missing dependencies, self-dependencies,
     *                                or dependency cycles exist
     */
    public static TaskGraph of(Collection<TaskDefinition> tasks) {
        Objects.requireNonNull(tasks, "tasks must not be null");
        if (tasks.isEmpty()) {
            return empty();
        }

        // Canonicalize input order upfront so validation errors and graph structures never depend on caller iteration order.
        Map<TaskId, TaskDefinition> indexed = new HashMap<>(tasks.size() * 2);
        for (TaskDefinition task : tasks) {
            Objects.requireNonNull(task, "task definition in collection must not be null");
            if (indexed.putIfAbsent(task.id(), task) != null) {
                throw new DagValidationException("Duplicate task ID in task graph: " + task.id().value());
            }
        }

        List<TaskDefinition> sortedDefinitions = new ArrayList<>(indexed.values());
        sortedDefinitions.sort(TASK_EXECUTION_COMPARATOR);

        Map<TaskId, TaskDefinition> immutableTasksById = new LinkedHashMap<>(sortedDefinitions.size() * 2);
        Map<TaskId, List<TaskId>> sortedDepsMap = new HashMap<>(sortedDefinitions.size() * 2);
        Map<TaskId, List<TaskId>> dependentsAdj = new HashMap<>(sortedDefinitions.size() * 2);
        Map<TaskId, Integer> indegree = new HashMap<>(sortedDefinitions.size() * 2);

        for (TaskDefinition task : sortedDefinitions) {
            immutableTasksById.put(task.id(), task);
            dependentsAdj.put(task.id(), new ArrayList<>());
            indegree.put(task.id(), 0);
        }

        for (TaskDefinition task : sortedDefinitions) {
            TaskId taskId = task.id();
            List<TaskId> taskDeps = new ArrayList<>(task.dependencies().size());
            Set<TaskId> seenDeps = new LinkedHashSet<>();
            for (TaskId depId : task.dependencies()) {
                if (depId.equals(taskId)) {
                    throw new DagValidationException("Task cannot depend on itself: " + taskId.value());
                }
                if (!immutableTasksById.containsKey(depId)) {
                    throw new DagValidationException(
                            "Task " + taskId.value() + " references missing dependency: " + depId.value());
                }
                if (seenDeps.add(depId)) {
                    taskDeps.add(depId);
                }
            }
            taskDeps.sort(TASK_ID_COMPARATOR);
            sortedDepsMap.put(taskId, taskDeps);
            indegree.put(taskId, taskDeps.size());
            for (TaskId depId : taskDeps) {
                dependentsAdj.get(depId).add(taskId);
            }
        }

        // Kahn's topological sort backed by deterministic (phase, TaskId) priority queue.
        PriorityQueue<TaskDefinition> readyQueue = new PriorityQueue<>(sortedDefinitions.size(), TASK_EXECUTION_COMPARATOR);
        for (TaskDefinition task : sortedDefinitions) {
            if (indegree.get(task.id()) == 0) {
                readyQueue.offer(task);
            }
        }

        List<TaskDefinition> ordered = new ArrayList<>(sortedDefinitions.size());
        List<TaskId> orderedIds = new ArrayList<>(sortedDefinitions.size());

        while (!readyQueue.isEmpty()) {
            TaskDefinition current = readyQueue.poll();
            ordered.add(current);
            orderedIds.add(current.id());
            for (TaskId dependentId : dependentsAdj.get(current.id())) {
                int updated = indegree.get(dependentId) - 1;
                indegree.put(dependentId, updated);
                if (updated == 0) {
                    readyQueue.offer(immutableTasksById.get(dependentId));
                }
            }
        }

        if (ordered.size() < sortedDefinitions.size()) {
            List<TaskId> cyclePath = findExactCyclePath(sortedDefinitions, sortedDepsMap, indegree);
            String formattedCycle = String.join(" -> ", cyclePath.stream().map(TaskId::value).toList());
            throw new DagValidationException("Circular dependency detected: " + formattedCycle);
        }

        Map<TaskId, Set<TaskId>> immutableDeps = new LinkedHashMap<>(sortedDefinitions.size() * 2);
        Map<TaskId, Set<TaskId>> immutableDependents = new LinkedHashMap<>(sortedDefinitions.size() * 2);
        for (TaskDefinition task : ordered) {
            TaskId id = task.id();
            immutableDeps.put(id, Collections.unmodifiableSet(new LinkedHashSet<>(sortedDepsMap.get(id))));
            immutableDependents.put(id, Collections.unmodifiableSet(new LinkedHashSet<>(dependentsAdj.get(id))));
        }

        return new TaskGraph(
                Collections.unmodifiableMap(immutableTasksById),
                Collections.unmodifiableMap(immutableDeps),
                Collections.unmodifiableMap(immutableDependents),
                Collections.unmodifiableList(ordered),
                Collections.unmodifiableList(orderedIds));
    }

    private static List<TaskId> findExactCyclePath(
            List<TaskDefinition> sortedDefinitions,
            Map<TaskId, List<TaskId>> sortedDepsMap,
            Map<TaskId, Integer> remainingIndegree
    ) {
        // Walk remaining cyclic/blocked nodes along `task -> dependency` edges via iterative 3-color DFS.
        Map<TaskId, Integer> color = new HashMap<>();
        List<TaskId> stack = new ArrayList<>();
        Map<TaskId, Integer> stackIndex = new HashMap<>();
        Deque<DfsFrame> dfsStack = new ArrayDeque<>();

        for (TaskDefinition task : sortedDefinitions) {
            TaskId startId = task.id();
            if (remainingIndegree.get(startId) == 0 || color.getOrDefault(startId, 0) != 0) {
                continue;
            }
            pushFrame(startId, sortedDepsMap.get(startId), color, stack, stackIndex, dfsStack);

            while (!dfsStack.isEmpty()) {
                DfsFrame frame = dfsStack.peek();
                if (frame.nextIndex < frame.neighbors.size()) {
                    TaskId neighbor = frame.neighbors.get(frame.nextIndex++);
                    int neighborColor = color.getOrDefault(neighbor, 0);
                    if (neighborColor == 1) {
                        int cycleStart = stackIndex.get(neighbor);
                        List<TaskId> cycle = new ArrayList<>(stack.size() - cycleStart + 1);
                        for (int i = cycleStart; i < stack.size(); i++) {
                            cycle.add(stack.get(i));
                        }
                        cycle.add(neighbor);
                        return cycle;
                    }
                    if (neighborColor == 0 && remainingIndegree.get(neighbor) > 0) {
                        pushFrame(neighbor, sortedDepsMap.get(neighbor), color, stack, stackIndex, dfsStack);
                    }
                } else {
                    dfsStack.pop();
                    TaskId popped = stack.remove(stack.size() - 1);
                    stackIndex.remove(popped);
                    color.put(popped, 2);
                }
            }
        }
        throw new DagValidationException("Circular dependency detected in task graph");
    }

    private static void pushFrame(
            TaskId node,
            List<TaskId> neighbors,
            Map<TaskId, Integer> color,
            List<TaskId> stack,
            Map<TaskId, Integer> stackIndex,
            Deque<DfsFrame> dfsStack
    ) {
        color.put(node, 1);
        stackIndex.put(node, stack.size());
        stack.add(node);
        dfsStack.push(new DfsFrame(neighbors));
    }

    /** Returns the number of tasks in this graph. */
    public int size() {
        return orderedTasks.size();
    }

    /** Returns {@code true} if this graph contains zero tasks. */
    public boolean isEmpty() {
        return orderedTasks.isEmpty();
    }

    /** Returns whether {@code taskId} exists in this graph. */
    public boolean contains(TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        return tasksById.containsKey(taskId);
    }

    /** Returns an optional task definition for {@code taskId}. */
    public Optional<TaskDefinition> findTask(TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        return Optional.ofNullable(tasksById.get(taskId));
    }

    /**
     * Returns the task definition for {@code taskId}.
     *
     * @throws DagValidationException if {@code taskId} does not exist in this graph
     */
    public TaskDefinition getTask(TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        TaskDefinition found = tasksById.get(taskId);
        if (found == null) {
            throw new DagValidationException("Task not found in graph: " + taskId.value());
        }
        return found;
    }

    /** Returns an unmodifiable view of all tasks indexed by {@link TaskId}. */
    public Map<TaskId, TaskDefinition> tasksById() {
        return tasksById;
    }

    /** Returns the deterministic topological execution order of all tasks. */
    public List<TaskDefinition> orderedTasks() {
        return orderedTasks;
    }

    /** Returns the deterministic topological execution order of all {@link TaskId} identifiers. */
    public List<TaskId> topologicalOrder() {
        return topologicalOrder;
    }

    /**
     * Returns direct upstream dependency IDs for {@code taskId}.
     *
     * @throws DagValidationException if {@code taskId} does not exist in this graph
     */
    public Set<TaskId> dependenciesOf(TaskId taskId) {
        getTask(taskId);
        return dependenciesByTask.get(taskId);
    }

    /**
     * Returns direct downstream dependent IDs for {@code taskId}.
     *
     * @throws DagValidationException if {@code taskId} does not exist in this graph
     */
    public Set<TaskId> dependentsOf(TaskId taskId) {
        getTask(taskId);
        return dependentsByTask.get(taskId);
    }

    /**
     * Returns tasks whose upstream dependencies are all satisfied in {@code satisfiedTaskIds} and that are not
     * themselves present in {@code satisfiedTaskIds}, preserving deterministic topological order.
     *
     * @param satisfiedTaskIds completed or skipped task IDs
     * @return immutable list of eligible ready tasks
     */
    public List<TaskDefinition> readyTasks(Set<TaskId> satisfiedTaskIds) {
        Objects.requireNonNull(satisfiedTaskIds, "satisfiedTaskIds must not be null");
        List<TaskDefinition> ready = new ArrayList<>();
        for (TaskDefinition task : orderedTasks) {
            if (!satisfiedTaskIds.contains(task.id())
                    && satisfiedTaskIds.containsAll(dependenciesByTask.get(task.id()))) {
                ready.add(task);
            }
        }
        return List.copyOf(ready);
    }

    /** Returns the distinct phase names present in this graph in sorted phase order. */
    public Set<String> phases() {
        Set<String> result = new LinkedHashSet<>();
        orderedTasks.stream()
                .map(TaskDefinition::phase)
                .sorted(TaskGraph::comparePhaseNames)
                .forEach(result::add);
        return Collections.unmodifiableSet(result);
    }

    private static int comparePhaseNames(String left, String right) {
        Integer leftNum = extractNumericSuffix(PHASE_NUMBER_PATTERN, left);
        Integer rightNum = extractNumericSuffix(PHASE_NUMBER_PATTERN, right);
        if (leftNum != null && rightNum != null) {
            int cmp = Integer.compare(leftNum, rightNum);
            if (cmp != 0) {
                return cmp;
            }
        }
        return left.compareTo(right);
    }

    private static int compareTaskIds(TaskId left, TaskId right) {
        Integer leftNum = extractNumericSuffix(TASK_NUMBER_PATTERN, left.value());
        Integer rightNum = extractNumericSuffix(TASK_NUMBER_PATTERN, right.value());
        if (leftNum != null && rightNum != null) {
            int cmp = Integer.compare(leftNum, rightNum);
            if (cmp != 0) {
                return cmp;
            }
        }
        return left.value().compareTo(right.value());
    }

    private static Integer extractNumericSuffix(Pattern pattern, String value) {
        Matcher matcher = pattern.matcher(value);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static final class DfsFrame {
        private final List<TaskId> neighbors;
        private int nextIndex;

        private DfsFrame(List<TaskId> neighbors) {
            this.neighbors = neighbors;
        }
    }
}
