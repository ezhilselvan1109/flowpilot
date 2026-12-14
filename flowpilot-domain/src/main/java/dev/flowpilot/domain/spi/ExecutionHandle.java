package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.TaskId;

/**
 * Handle representing an in-flight or completed task execution dispatched through an
 * {@link AgentAdapter} (DOC-401).
 */
public interface ExecutionHandle {

    /**
     * Returns the unique identifier of this execution handle.
     *
     * @return non-blank handle identifier
     */
    String handleId();

    /**
     * Returns the task identifier associated with this execution.
     *
     * @return associated {@link TaskId}
     */
    TaskId taskId();

    /**
     * Blocks until the underlying agent execution finishes, fails, times out, or is cancelled.
     *
     * @return sealed {@link AgentOutcome} representing execution termination
     */
    AgentOutcome awaitCompletion();

    /**
     * Returns whether execution has reached a terminal outcome.
     *
     * @return {@code true} if completion has already occurred
     */
    boolean isDone();
}
