---
id: TASK-023
title: Execution State Manager and Transition Validator
phase: PHASE-02
priority: HIGH
status: COMPLETED
dependencies: ["TASK-022"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `ExecutionStateManager` enforcing the legal `TaskStatus` state machine transitions (`DOC-302`) and persisting atomic checkpoints.

# Scope
State transition validation, checkpoint save/load, and audit event emission.

# Instructions
1. Encode the legal transition matrix matching `DOC-302` (forbidding `RUNNING -> COMPLETED` and `PENDING -> SUBMITTED`).
2. Persist state change + `audit_events` record inside one SQLite transaction.
3. Implement `loadLatestCheckpoint(RunId)` for crash recovery.
4. Test all allowed and forbidden transitions.

# Technical Requirements
- Illegal transitions throw `IllegalStateTransitionException`.

# Constraints
- Every transition must record timestamp and reason.

# Expected Files
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/state/ExecutionStateManager.java`
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/state/TaskStateMachineValidator.java`
- `flowpilot-persistence/src/test/java/dev/flowpilot/persistence/state/ExecutionStateManagerTest.java`

# Acceptance Criteria
- Allowed transitions persist atomically; forbidden transitions throw cleanly without DB mutation.

# Verification Commands
- `mvn -pl flowpilot-persistence test -Dtest=ExecutionStateManagerTest`

# Failure Conditions
- Any illegal state transition succeeds or leaves partial DB state.

# Completion Requirements
- State manager tests pass with exit code `0`.

# Next Task
- `TASK-024`
