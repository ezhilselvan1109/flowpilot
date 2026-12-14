package dev.flowpilot.engine.router;

import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.ExecutionRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Capability predicate required when selecting an {@link dev.flowpilot.domain.spi.AgentAdapter}
 * via {@link AgentRouter} (DOC-401, TASK-054).
 */
public record CapabilityRequirements(
        boolean requireStreaming,
        boolean requireCancellation,
        boolean requireSessionResume,
        boolean requireSandbox,
        boolean requireStructuredJson
) {

    public static CapabilityRequirements none() {
        return new CapabilityRequirements(false, false, false, false, false);
    }

    public static CapabilityRequirements fromExecutionRequest(ExecutionRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        return new CapabilityRequirements(
                false,
                true,
                request.optionalSessionId().isPresent(),
                request.sandboxEnabled(),
                false
        );
    }

    /**
     * Returns immutable list of capability field names missing in {@code advertised}, or empty list if matched.
     */
    public List<String> missingCapabilities(AdapterCapabilities advertised) {
        Objects.requireNonNull(advertised, "advertised must not be null");
        List<String> missing = new ArrayList<>();
        if (requireStreaming && !advertised.supportsStreaming()) {
            missing.add("supportsStreaming");
        }
        if (requireCancellation && !advertised.supportsCancellation()) {
            missing.add("supportsCancellation");
        }
        if (requireSessionResume && !advertised.supportsSessionResume()) {
            missing.add("supportsSessionResume");
        }
        if (requireSandbox && !advertised.supportsSandbox()) {
            missing.add("supportsSandbox");
        }
        if (requireStructuredJson && !advertised.supportsStructuredJson()) {
            missing.add("supportsStructuredJson");
        }
        return List.copyOf(missing);
    }
}
