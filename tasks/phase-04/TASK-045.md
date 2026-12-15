---
id: TASK-045
title: Pause, Resume, Stop and Checkpoint Recovery
phase: PHASE-04
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-043", "TASK-044"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `pause(RunId)`, `stop(RunId)`, and `resume(RunId)` in `WorkflowEngine` using SQLite checkpoint reconstruction.

# Scope
Graceful pause, hard stop with cancellation, and crash-safe resume skipping `COMPLETED` tasks.

# Instructions
1. Implement `pause`: marks run `PAUSED` after active step boundary.
2. Implement `stop`: cancels active handle, releases lease, marks run `STOPPED`.
3. Implement `resume`: reloads checkpoint, skips `COMPLETED`, recovers stale `RUNNING` or `PAUSED_FOR_INTERVENTION` tasks safely without duplicate submission.
4. Write integration tests simulating mid-run pause, stop, and crash recovery.

# Technical Requirements
- Respect `--force-claim` only when lease expired or explicitly requested.

# Constraints
- Never re-execute already `COMPLETED` tasks on resume.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/CheckpointRecoveryService.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/workflow/PauseResumeStopTest.java`

# Acceptance Criteria
- Pause/resume/stop lifecycle tests pass with zero duplicate task runs.

# Verification Commands
- `mvn -pl flowpilot-engine test`

# Failure Conditions
- `COMPLETED` task re-runs on resume or lease remains orphaned after stop.

# Completion Requirements
- All `flowpilot-engine` tests pass with exit code `0`.

# Next Task
- `TASK-074`, `TASK-103`
