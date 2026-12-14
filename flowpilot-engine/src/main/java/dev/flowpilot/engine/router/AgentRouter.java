package dev.flowpilot.engine.router;

import dev.flowpilot.domain.exception.AdapterUnavailableException;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.engine.workflow.AgentDispatchResult;
import dev.flowpilot.engine.workflow.AgentDispatcher;
import dev.flowpilot.domain.spi.AgentEventListener;
import java.util.List;
import java.util.Objects;

/**
 * Selects healthy, capability-compatible {@link AgentAdapter} instances following an ordered routing
 * and fallback policy while enforcing the experimental adapter opt-in guard (DOC-202, DOC-401, TASK-054).
 */
public interface AgentRouter {

    /**
     * Evaluates registered adapters strictly in {@code policy.candidateOrder()} and returns the
     * first healthy, capability-matching, policy-eligible {@link AgentAdapter}.
     *
     * @param policy       routing and experimental opt-in policy
     * @param requirements required adapter capabilities
     * @return selected eligible {@link AgentAdapter}
     * @throws AdapterUnavailableException if registry is empty or no candidate adapter qualifies
     */
    AgentAdapter selectAdapter(RoutingPolicy policy, CapabilityRequirements requirements);

    /**
     * Returns an immutable list of registered adapter identifiers in registration order.
     */
    List<String> registeredAdapterIds();

    /**
     * Creates an {@link AgentDispatcher} bound to {@code policy} and {@code eventListener} for use
     * inside {@link dev.flowpilot.engine.workflow.WorkflowEngine}.
     */
    default AgentDispatcher toDispatcher(
            RoutingPolicy policy,
            CapabilityRequirements requirements,
            AgentEventListener eventListener
    ) {
        Objects.requireNonNull(policy, "policy must not be null");
        Objects.requireNonNull(requirements, "requirements must not be null");
        Objects.requireNonNull(eventListener, "eventListener must not be null");
        return new AgentDispatcher() {
            @Override
            public AgentDispatchResult submit(ExecutionRequest request) {
                AgentAdapter selected = selectAdapter(policy, requirements);
                ExecutionHandle handle = selected.submit(request, eventListener);
                return new AgentDispatchResult(selected.adapterId(), handle);
            }

            @Override
            public String adapterIdFor(dev.flowpilot.domain.model.TaskDefinition task) {
                return selectAdapter(policy, requirements).adapterId();
            }

            @Override
            public void cancel(ExecutionHandle handle) {
                // Cancel using currently selected or matching registered adapter
                selectAdapter(policy, requirements).cancel(handle);
            }
        };
    }
}
