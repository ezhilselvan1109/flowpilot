package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.spi.ExecutionHandle;
import java.util.Objects;

/**
 * Dispatch receipt pairing the resolved adapter identifier with an asynchronous {@link ExecutionHandle}.
 */
public record AgentDispatchResult(String adapterId, ExecutionHandle handle) {

    public AgentDispatchResult {
        if (adapterId == null || adapterId.isBlank()) {
            throw new IllegalArgumentException("adapterId must not be null or blank");
        }
        Objects.requireNonNull(handle, "handle must not be null");
    }
}
