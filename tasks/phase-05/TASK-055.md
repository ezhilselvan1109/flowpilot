---
id: TASK-055
title: MockAgentAdapter and Full Engine Simulation Tests
phase: PHASE-05
priority: HIGH
status: COMPLETED
dependencies: ["TASK-053", "TASK-054"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `MockAgentAdapter` in `flowpilot-adapters` for deterministic offline testing and simulate full prompt-to-verification engine flows.

# Scope
Scriptable `MockAgentAdapter` (success, failure, timeout, cancellation, file generation) and integration test suite.

# Instructions
1. Implement `MockAgentAdapter` supporting scripted per-task outcomes and simulated file writes in temp workspaces.
2. Simulate streaming `AgentEventListener` callbacks and cancellation.
3. Run multi-task engine simulation test combining `PromptEngine` + `AgentRouter` + `MockAgentAdapter`.

# Technical Requirements
- Zero network calls; 100% deterministic.

# Constraints
- Must respect `ExecutionRequest.timeout()` and respond to `cancel()`.

# Expected Files
- `flowpilot-adapters/src/main/java/dev/flowpilot/adapters/mock/MockAgentAdapter.java`
- `flowpilot-adapters/src/test/java/dev/flowpilot/adapters/mock/MockAgentAdapterTest.java`

# Acceptance Criteria
- Scripted success, failure, and cancellation tests pass deterministically.

# Verification Commands
- `mvn -pl flowpilot-adapters test -Dtest=MockAgentAdapterTest`

# Failure Conditions
- Flaky timing or unhandled cancellation.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-091`
