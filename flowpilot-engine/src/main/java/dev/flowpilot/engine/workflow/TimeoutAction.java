package dev.flowpilot.engine.workflow;

/**
 * Recovery action executed when a task or verification step times out (DOC-310, TASK-041, TASK-043).
 */
public enum TimeoutAction {
    CANCEL_AND_RETRY,
    PAUSE_FOR_INTERVENTION
}
