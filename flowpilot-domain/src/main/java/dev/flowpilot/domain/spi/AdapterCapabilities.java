package dev.flowpilot.domain.spi;

/**
 * Immutable capability flags advertised by an {@link AgentAdapter} for routing decisions
 * in accordance with DOC-401.
 *
 * @param supportsStreaming      whether incremental output events are emitted during execution
 * @param supportsCancellation   whether active executions can be cancelled reliably
 * @param supportsSessionResume  whether an existing agent conversation/session can be resumed
 * @param supportsSandbox        whether workspace sandbox isolation is supported
 * @param supportsStructuredJson whether structured JSON output mode is supported
 * @param experimental           whether this adapter is experimental and disabled by default
 */
public record AdapterCapabilities(
        boolean supportsStreaming,
        boolean supportsCancellation,
        boolean supportsSessionResume,
        boolean supportsSandbox,
        boolean supportsStructuredJson,
        boolean experimental
) {
}
