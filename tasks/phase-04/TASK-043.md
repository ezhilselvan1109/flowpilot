---
id: TASK-043
title: Conditional Transitions and Task Timeout Handling
phase: PHASE-04
priority: HIGH
status: COMPLETED
dependencies: ["TASK-042"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Add conditional transition evaluation (`on_success`, `on_failure`, `on_timeout`, `skip_if`) and per-task timeout cancellation to `WorkflowEngine`.

# Scope
Transition evaluator and scheduled/virtual-thread timeout supervisor.

# Instructions
1. Implement `skip_if` evaluation before moving `PENDING -> READY`.
2. Enforce `timeout_seconds` using bounded wait and `AgentRouter.cancel(handle)` on expiry.
3. Route timeouts according to `timeout_policy.on_timeout`.
4. Write unit tests simulating slow agent execution exceeding timeout.

# Technical Requirements
- Clean cancellation without leaking background threads.

# Constraints
- Must respect `graceful_cancel_seconds` before forceful termination.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/TransitionEvaluator.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/workflow/TimeoutAndTransitionTest.java`

# Acceptance Criteria
- Timed-out task triggers `cancel(handle)` and transitions to `FAILED` / `RETRYING` or `PAUSED_FOR_INTERVENTION`.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=TimeoutAndTransitionTest`

# Failure Conditions
- Hanging thread after timeout or ignored `skip_if` condition.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-045`
