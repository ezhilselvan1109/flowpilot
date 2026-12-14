package dev.flowpilot.persistence.state;

import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.TaskStatus;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic, thread-safe validator enforcing the legal {@link TaskStatus} transition matrix
 * specified in DOC-302 (TASK-023).
 */
public final class TaskStateMachineValidator {

    private static final Map<TaskStatus, Set<TaskStatus>> ALLOWED_TRANSITIONS = buildTransitionMatrix();

    /**
     * Returns whether transitioning directly from {@code from} to {@code to} is permitted by DOC-302.
     *
     * @param from current task status (must not be {@code null})
     * @param to   requested destination status (must not be {@code null})
     * @return {@code true} if the transition is explicitly allowed; {@code false} otherwise
     */
    public boolean isAllowed(TaskStatus from, TaskStatus to) {
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    /**
     * Returns an unmodifiable set of valid next states reachable directly from {@code from}.
     *
     * @param from current task status (must not be {@code null})
     * @return immutable set of allowed destination statuses
     */
    public Set<TaskStatus> allowedTargets(TaskStatus from) {
        Objects.requireNonNull(from, "from must not be null");
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
    }

    /**
     * Validates a lifecycle transition and throws {@link IllegalStateTransitionException} with
     * diagnostic context when disallowed by DOC-302.
     *
     * @param from current task status (must not be {@code null})
     * @param to   requested destination status (must not be {@code null})
     * @throws IllegalStateTransitionException if the transition is forbidden
     */
    public void validateTransition(TaskStatus from, TaskStatus to) {
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");
        if (!isAllowed(from, to)) {
            throw new IllegalStateTransitionException(from, to, describeRejection(from, to));
        }
    }

    private static String describeRejection(TaskStatus from, TaskStatus to) {
        if (from.isTerminal()) {
            return "cannot transition out of terminal state " + from;
        }
        if (from == TaskStatus.RUNNING && to == TaskStatus.COMPLETED) {
            return "direct RUNNING -> COMPLETED transition is forbidden; VERIFYING is mandatory";
        }
        if (from == TaskStatus.PENDING && to == TaskStatus.SUBMITTED) {
            return "direct PENDING -> SUBMITTED transition is forbidden; task must become READY first";
        }
        return "allowed next states from " + from + " are " + ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
    }

    private static Map<TaskStatus, Set<TaskStatus>> buildTransitionMatrix() {
        EnumMap<TaskStatus, Set<TaskStatus>> matrix = new EnumMap<>(TaskStatus.class);
        matrix.put(TaskStatus.PENDING, immutableSet(TaskStatus.READY, TaskStatus.SKIPPED));
        matrix.put(TaskStatus.READY, immutableSet(
                TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.SUBMITTED, TaskStatus.PAUSED));
        matrix.put(TaskStatus.WAITING_FOR_APPROVAL, immutableSet(
                TaskStatus.SUBMITTED, TaskStatus.PAUSED_FOR_INTERVENTION, TaskStatus.STOPPED));
        matrix.put(TaskStatus.SUBMITTED, immutableSet(TaskStatus.RUNNING, TaskStatus.FAILED));
        matrix.put(TaskStatus.RUNNING, immutableSet(
                TaskStatus.VERIFYING, TaskStatus.FAILED, TaskStatus.STOPPED));
        matrix.put(TaskStatus.VERIFYING, immutableSet(TaskStatus.COMPLETED, TaskStatus.FAILED));
        matrix.put(TaskStatus.COMPLETED, Set.of());
        matrix.put(TaskStatus.FAILED, immutableSet(TaskStatus.RETRYING, TaskStatus.PAUSED_FOR_INTERVENTION));
        matrix.put(TaskStatus.RETRYING, immutableSet(TaskStatus.RUNNING));
        matrix.put(TaskStatus.PAUSED_FOR_INTERVENTION, immutableSet(TaskStatus.READY, TaskStatus.STOPPED));
        matrix.put(TaskStatus.PAUSED, immutableSet(TaskStatus.READY, TaskStatus.STOPPED));
        matrix.put(TaskStatus.STOPPED, Set.of());
        matrix.put(TaskStatus.SKIPPED, Set.of());
        return Collections.unmodifiableMap(matrix);
    }

    private static Set<TaskStatus> immutableSet(TaskStatus first, TaskStatus... rest) {
        return Collections.unmodifiableSet(EnumSet.of(first, rest));
    }
}
