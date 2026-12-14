---
id: TASK-042
title: Sequential WorkflowEngine Core Loop
phase: PHASE-04
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-024", "TASK-041"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement the core sequential orchestration loop in `WorkflowEngine` driving tasks through `PENDING -> READY -> SUBMITTED -> RUNNING -> VERIFYING -> COMPLETED`.

# Scope
Sequential task scheduling, lease acquisition, idempotency enforcement, and event emission.

# Instructions
1. Acquire run lease before starting execution; release cleanly on finish.
2. Pick next `READY` task in deterministic DAG order.
3. Enforce idempotency registration before calling `AgentRouter`.
4. Route agent completion strictly to `VERIFYING` (never directly to `COMPLETED`).

# Technical Requirements
- Emit `ExecutionEvent` updates via `ExecutionEventListener` (`ADR-012`).

# Constraints
- Never call `System.out` or `System.in` inside `WorkflowEngine`.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/WorkflowEngine.java`
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/DefaultWorkflowEngine.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/workflow/WorkflowEngineLoopTest.java`

# Acceptance Criteria
- Multi-task sequential chain completes end-to-end with stubbed dependencies.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=WorkflowEngineLoopTest`

# Failure Conditions
- Out-of-order task execution or direct `RUNNING -> COMPLETED` transition.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-043`, `TASK-044`, `TASK-054`, `TASK-072`
