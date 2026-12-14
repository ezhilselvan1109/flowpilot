package dev.flowpilot.engine.router;

import dev.flowpilot.domain.exception.AdapterUnavailableException;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import dev.flowpilot.engine.workflow.AgentDispatchResult;
import dev.flowpilot.engine.workflow.AgentDispatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thread-safe, constructor-injected (or explicit {@link ServiceLoader}) implementation of
 * {@link AgentRouter} without mutable global static state (DOC-401, TASK-054).
 */
public class DefaultAgentRouter implements AgentRouter {

    private static final Logger log = LoggerFactory.getLogger(DefaultAgentRouter.class);

    private final Map<String, AgentAdapter> adaptersById;

    /**
     * Creates a {@code DefaultAgentRouter} from explicitly injected {@link AgentAdapter} instances.
     *
     * @param adapters registered agent adapters (may be empty)
     * @throws ConfigurationException if an adapter has a blank ID or duplicate adapter IDs exist
     */
    public DefaultAgentRouter(List<AgentAdapter> adapters) {
        Objects.requireNonNull(adapters, "adapters must not be null");
        Map<String, AgentAdapter> indexed = new LinkedHashMap<>(adapters.size() * 2);
        for (AgentAdapter adapter : adapters) {
            Objects.requireNonNull(adapter, "adapter entry must not be null");
            String id = adapter.adapterId();
            if (id == null || id.isBlank()) {
                throw new ConfigurationException("AgentAdapter adapterId must not be null or blank");
            }
            if (indexed.putIfAbsent(id, adapter) != null) {
                throw new ConfigurationException("Duplicate AgentAdapter registered for adapterId: " + id);
            }
        }
        this.adaptersById = Map.copyOf(indexed);
    }

    /**
     * Discovers {@link AgentAdapter} implementations via {@link ServiceLoader} using the supplied
     * class loader and returns a new immutable {@code DefaultAgentRouter}.
     *
     * @param classLoader class loader used for service discovery
     * @return newly discovered {@code DefaultAgentRouter}
     */
    public static DefaultAgentRouter fromServiceLoader(ClassLoader classLoader) {
        Objects.requireNonNull(classLoader, "classLoader must not be null");
        List<AgentAdapter> discovered = new ArrayList<>();
        ServiceLoader<AgentAdapter> loader = ServiceLoader.load(AgentAdapter.class, classLoader);
        for (AgentAdapter adapter : loader) {
            discovered.add(adapter);
        }
        return new DefaultAgentRouter(discovered);
    }

    @Override
    public List<String> registeredAdapterIds() {
        return List.copyOf(adaptersById.keySet());
    }

    @Override
    public AgentAdapter selectAdapter(RoutingPolicy policy, CapabilityRequirements requirements) {
        Objects.requireNonNull(policy, "policy must not be null");
        Objects.requireNonNull(requirements, "requirements must not be null");

        List<String> candidates = policy.candidateOrder();
        if (adaptersById.isEmpty()) {
            throw new AdapterUnavailableException(
                    "No AgentAdapter instances registered (requested candidates: "
                            + String.join(" -> ", candidates) + ")");
        }

        List<String> diagnostics = new ArrayList<>(candidates.size());
        for (String candidateId : candidates) {
            AgentAdapter adapter = adaptersById.get(candidateId);
            if (adapter == null) {
                diagnostics.add(candidateId + ": not registered");
                continue;
            }

            AdapterCapabilities capabilities = adapter.capabilities();
            if (capabilities == null) {
                diagnostics.add(candidateId + ": capabilities() returned null");
                continue;
            }
            if (capabilities.experimental() && !policy.allowExperimentalAdapters()) {
                diagnostics.add(candidateId + ": experimental adapter disabled (allow_experimental_adapters=false)");
                continue;
            }

            List<String> missingCapabilities = requirements.missingCapabilities(capabilities);
            if (!missingCapabilities.isEmpty()) {
                diagnostics.add(candidateId + ": missing capabilities [" + String.join(", ", missingCapabilities) + "]");
                continue;
            }

            HealthStatus health;
            try {
                health = adapter.checkHealth();
            } catch (RuntimeException ex) {
                String errorDetail = ex.getMessage() != null && !ex.getMessage().isBlank()
                        ? ex.getMessage()
                        : ex.getClass().getSimpleName();
                log.warn("Health probe threw exception for adapter '{}': {}", candidateId, errorDetail);
                diagnostics.add(candidateId + ": health check failed (" + errorDetail + ")");
                continue;
            }

            if (health == null || !health.healthy()) {
                String summary = health == null ? "null HealthStatus" : health.summary();
                diagnostics.add(candidateId + ": unhealthy (" + summary + ")");
                continue;
            }

            log.debug("Selected AgentAdapter '{}' from candidate list {}", candidateId, candidates);
            return adapter;
        }

        throw new AdapterUnavailableException(
                "No eligible healthy AgentAdapter found for candidate order ["
                        + String.join(" -> ", candidates)
                        + "]; reasons: "
                        + String.join("; ", diagnostics));
    }

    @Override
    public AgentDispatcher toDispatcher(
            RoutingPolicy policy,
            CapabilityRequirements requirements,
            AgentEventListener eventListener
    ) {
        Objects.requireNonNull(policy, "policy must not be null");
        Objects.requireNonNull(requirements, "requirements must not be null");
        Objects.requireNonNull(eventListener, "eventListener must not be null");
        // Track handle -> adapter so cancel() routes deterministically to the exact adapter that launched handle
        ConcurrentHashMap<String, AgentAdapter> handleOwners = new ConcurrentHashMap<>();
        return new AgentDispatcher() {
            @Override
            public AgentDispatchResult submit(ExecutionRequest request) {
                AgentAdapter selected = selectAdapter(policy, requirements);
                ExecutionHandle handle = selected.submit(request, eventListener);
                handleOwners.put(handle.handleId(), selected);
                return new AgentDispatchResult(selected.adapterId(), handle);
            }

            @Override
            public String adapterIdFor(dev.flowpilot.domain.model.TaskDefinition task) {
                return selectAdapter(policy, requirements).adapterId();
            }

            @Override
            public void cancel(ExecutionHandle handle) {
                if (handle == null) {
                    return;
                }
                AgentAdapter owner = handleOwners.remove(handle.handleId());
                if (owner != null) {
                    owner.cancel(handle);
                } else {
                    selectAdapter(policy, requirements).cancel(handle);
                }
            }
        };
    }
}
