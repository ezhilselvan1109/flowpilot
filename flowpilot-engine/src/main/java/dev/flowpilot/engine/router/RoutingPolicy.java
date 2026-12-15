package dev.flowpilot.engine.router;

import dev.flowpilot.workspace.project.ProjectConfig;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Ordered adapter routing policy specifying preferred adapter, ordered fallbacks, and whether
 * experimental adapters may be selected (DOC-401, TASK-054).
 */
public record RoutingPolicy(
        String preferredAdapter,
        List<String> fallbackAdapters,
        boolean allowExperimentalAdapters
) {

    public RoutingPolicy {
        if (preferredAdapter == null || preferredAdapter.isBlank()) {
            throw new IllegalArgumentException("preferredAdapter must not be null or blank");
        }
        preferredAdapter = preferredAdapter.trim();
        Objects.requireNonNull(fallbackAdapters, "fallbackAdapters must not be null");
        List<String> cleaned = new ArrayList<>(fallbackAdapters.size());
        for (String fallback : fallbackAdapters) {
            if (fallback == null || fallback.isBlank()) {
                throw new IllegalArgumentException("fallbackAdapters must not contain null or blank entries");
            }
            cleaned.add(fallback.trim());
        }
        fallbackAdapters = List.copyOf(cleaned);
    }

    public static RoutingPolicy fromProjectConfig(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        ProjectConfig.DefaultsConfig defaults = config.defaults();
        return new RoutingPolicy(
                defaults.preferredAdapter(),
                defaults.fallbackAdapters(),
                defaults.allowExperimentalAdapters()
        );
    }

    /**
     * Returns deduplicated candidate adapter identifiers in strict {@code preferred_adapter -> fallback_adapters}
     * evaluation order.
     */
    public List<String> candidateOrder() {
        Set<String> ordered = new LinkedHashSet<>(1 + fallbackAdapters.size());
        ordered.add(preferredAdapter);
        ordered.addAll(fallbackAdapters);
        return List.copyOf(ordered);
    }
}
