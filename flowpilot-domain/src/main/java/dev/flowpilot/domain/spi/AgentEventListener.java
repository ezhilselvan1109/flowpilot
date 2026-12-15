package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.AgentOutcome;

/**
 * Callback listener receiving streaming progress and completion events from an
 * {@link AgentAdapter} execution (DOC-401).
 */
public interface AgentEventListener {

    /**
     * Invoked when the agent emits an incremental text output chunk.
     *
     * @param delta incremental output text
     */
    void onTextDelta(String delta);

    /**
     * Invoked when the agent emits an incremental reasoning or thought delta.
     *
     * @param delta incremental thought text
     */
    void onThoughtDelta(String delta);

    /**
     * Invoked when the agent executes or reports a tool invocation.
     *
     * @param toolName name of the invoked tool
     * @param summary  redacted summary of the tool call
     */
    void onToolCall(String toolName, String summary);

    /**
     * Invoked once when the execution reaches its terminal {@link AgentOutcome}.
     *
     * @param outcome sealed execution outcome
     */
    void onCompleted(AgentOutcome outcome);
}
