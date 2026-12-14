---
id: TASK-024
title: Idempotency Lock and Run Lease Protection
phase: PHASE-02
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-023"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement duplicate submission protection via `execution_attempts.idempotency_key` (`UNIQUE`) and run-level lease locks (`lease_owner`, `lease_expires_at`).

# Scope
Lease acquisition/renewal/release and atomic idempotency registration before agent submission.

# Instructions
1. Implement `acquireLease(RunId, ownerId, ttl)` and `releaseLease(RunId, ownerId)`.
2. Implement `registerAttemptIdempotently(runId, taskId, attemptNumber, adapterId, promptHash)`.
3. Handle stale expired leases safely for `--force-claim` recovery.
4. Write concurrency tests simulating two threads attempting to claim the same run/attempt.

# Technical Requirements
- Duplicate key returns/throws deterministic `DuplicateSubmissionException`.

# Constraints
- Must be atomic in SQLite without race conditions.

# Expected Files
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/state/LeaseAndIdempotencyService.java`
- `flowpilot-persistence/src/test/java/dev/flowpilot/persistence/state/LeaseAndIdempotencyServiceTest.java`

# Acceptance Criteria
- Concurrent threads never acquire the same active lease or submit the same attempt twice.

# Verification Commands
- `mvn -pl flowpilot-persistence test`

# Failure Conditions
- Race condition allowing duplicate attempt registration.

# Completion Requirements
- All `flowpilot-persistence` tests pass with exit code `0`.

# Next Task
- `TASK-042`
