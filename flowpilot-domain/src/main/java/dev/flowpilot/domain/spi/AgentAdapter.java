package dev.flowpilot.domain.spi;

/**
 * Service Provider Interface (SPI) decoupling FLOWPILOT's core orchestration engine from concrete
 * AI coding agent backends (DOC-401, ADR-006).
 */
public interface AgentAdapter {

    /**
     * Returns the unique adapter identifier (e.g., {@code "antigravity-cli"}, {@code "mock"}).
     *
     * @return non-blank adapter identifier
     */
    String adapterId();

    /**
     * Returns the static capability descriptor supported by this adapter.
     *
     * @return {@link AdapterCapabilities} descriptor
     */
    AdapterCapabilities capabilities();

    /**
     * Probes runtime prerequisites and returns the adapter's current health status.
     *
     * @return immutable {@link HealthStatus} snapshot
     */
    HealthStatus checkHealth();

    /**
     * Submits a rendered execution request asynchronously and streams events to {@code listener}.
     *
     * @param request  validated execution request
     * @param listener event listener notified of progress and completion
     * @return handle to await completion or request cancellation
     */
    ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener);

    /**
     * Attempts to cancel an active execution associated with {@code handle}.
     *
     * @param handle active execution handle returned by {@link #submit}
     */
    void cancel(ExecutionHandle handle);
}
