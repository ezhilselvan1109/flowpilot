package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RunId;

/**
 * Core orchestration contract executing validated FLOWPILOT workflows sequentially in deterministic
 * DAG order and supporting cooperative pause, stop, and checkpoint-based resume
 * (DOC-202, DOC-301, TASK-042, TASK-045).
 */
public interface WorkflowEngine {

    /**
     * Executes a sequential workflow run from start until completion or halt.
     *
     * @param request immutable run request
     * @return immutable summary of final task states and counters
     */
    WorkflowRunResult execute(WorkflowRunRequest request);

    /**
     * Requests cooperative pause of an active run at the next safe step boundary.
     *
     * @param runId target run identifier
     * @return {@code true} if the run is active and pause was scheduled, {@code false} otherwise
     */
    boolean pause(RunId runId);

    /**
     * Requests immediate termination of an active or paused run, cancelling any active handle,
     * updating task/run state cleanly to {@code STOPPED}, and preventing further task progression.
     *
     * @param runId target run identifier
     * @return {@code true} if stop was applied, {@code false} if unknown or already terminal
     */
    boolean stop(RunId runId);

    /**
     * Reconstructs a previously persisted run from its latest SQLite checkpoint and resumes execution
     * without re-executing completed tasks or duplicating submitted attempts.
     *
     * @param request immutable resume request including optional lease {@code forceClaim}
     * @return immutable summary of resumed run completion or halt
     */
    WorkflowRunResult resume(WorkflowResumeRequest request);
}
