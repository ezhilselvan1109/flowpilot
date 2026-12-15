package dev.flowpilot.engine.recovery;

/**
 * UI-agnostic callback receiving {@link InterventionRequiredEvent} notifications (ADR-012, TASK-074).
 */
@FunctionalInterface
public interface InterventionListener {

    void onInterventionRequired(InterventionRequiredEvent event);
}
