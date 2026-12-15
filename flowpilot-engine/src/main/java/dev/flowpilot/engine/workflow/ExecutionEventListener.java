package dev.flowpilot.engine.workflow;

/**
 * Observer callback receiving immutable {@link ExecutionEvent} notifications emitted by {@link WorkflowEngine}
 * without introducing any CLI or I/O coupling inside {@code flowpilot-engine} (ADR-012).
 */
@FunctionalInterface
public interface ExecutionEventListener {

    void onEvent(ExecutionEvent event);
}
