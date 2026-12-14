---
id: TASK-074
title: Human Intervention Pause and Remediation Resume Flow
phase: PHASE-07
priority: HIGH
status: COMPLETED
dependencies: ["TASK-045", "TASK-073"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement end-to-end `FAILED -> PAUSED_FOR_INTERVENTION` transition, remediation diagnostic summary, and human-triggered `READY` reset on resume.

# Scope
Intervention state persistence, diagnostic payload generation, and recovery integration tests.

# Instructions
1. Record structured remediation summary when retries exhaust.
2. Allow `resume` to reset an intervened task back to `READY` (with optional `--reset-retries` flag).
3. Test full failure -> max retries -> `PAUSED_FOR_INTERVENTION` -> human fix -> `resume` -> `COMPLETED` flow using `MockAgentAdapter`.

# Technical Requirements
- Emit `InterventionRequiredEvent` for CLI and future Dashboard listeners.

# Constraints
- Preserve full failure history in `execution_attempts` and `verification_reports`.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/recovery/InterventionCoordinator.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/recovery/InterventionFlowIntegrationTest.java`

# Acceptance Criteria
- Integration test verifies complete intervention and successful post-fix completion.

# Verification Commands
- `mvn -pl flowpilot-engine test`

# Failure Conditions
- Resuming an intervened task silently skips it instead of re-verifying/re-running.

# Completion Requirements
- All `flowpilot-engine` tests pass with exit code `0`.

# Next Task
- `TASK-082`
