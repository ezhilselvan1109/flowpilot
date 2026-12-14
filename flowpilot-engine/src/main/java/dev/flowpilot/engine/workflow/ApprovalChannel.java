package dev.flowpilot.engine.workflow;

/**
 * Interface-agnostic callback channel used by {@link ApprovalManager} to collect operator approval
 * decisions from CLI, dashboard UI, or automated test harnesses (ADR-012, TASK-044).
 */
@FunctionalInterface
public interface ApprovalChannel {

    /**
     * Requests a human/operator approval decision for the supplied task and rendered prompt.
     *
     * @param request approval context and prompt payload
     * @return immutable operator decision
     */
    ApprovalDecision requestApproval(ApprovalRequest request);
}
