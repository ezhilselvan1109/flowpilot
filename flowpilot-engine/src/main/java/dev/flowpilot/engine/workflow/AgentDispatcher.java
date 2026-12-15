package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;

/**
 * Port interface abstracting AI agent routing, submission, and cooperative cancellation for
 * {@link WorkflowEngine} (DOC-202, DOC-401, TASK-042).
 */
@FunctionalInterface
public interface AgentDispatcher {

    /**
     * Submits a prepared execution request to an underlying AI agent adapter.
     *
     * @param request execution request with idempotency key and rendered prompt
     * @return dispatch receipt containing the resolved adapter ID and handle
     */
    AgentDispatchResult submit(ExecutionRequest request);

    /**
     * Returns the adapter identifier expected to handle {@code task} before registering the attempt
     * idempotency record.
     *
     * @param task target task definition
     * @return non-blank adapter identifier
     */
    default String adapterIdFor(TaskDefinition task) {
        return "default-adapter";
    }

    /**
     * Requests cancellation of an active agent execution handle (used by timeout and stop handling).
     *
     * @param handle active execution handle
     */
    default void cancel(ExecutionHandle handle) {
        // Subclasses/adapters may override to propagate cancellation to external agent processes.
    }
}
