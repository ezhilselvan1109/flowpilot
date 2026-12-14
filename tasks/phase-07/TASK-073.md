---
id: TASK-073
title: RetryAndRecoveryEngine and Exponential Backoff
phase: PHASE-07
priority: HIGH
status: COMPLETED
dependencies: ["TASK-072"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `RetryAndRecoveryEngine` handling `VERIFYING -> FAILED -> RETRYING -> RUNNING` cycles with linear/exponential backoff and failure classification.

# Scope
Retry eligibility, backoff calculation, non-retryable error detection, and bounded error summary extraction.

# Instructions
1. Classify failures into retryable vs non-retryable (`SECURITY_VIOLATION`, `MISSING_BINARY`, `INVALID_CONFIGURATION`).
2. Compute delay using `RetryPolicy` (`LINEAR` or `EXPONENTIAL` with cap).
3. Track `attempt_count <= max_retries`; trigger `PAUSED_FOR_INTERVENTION` when exhausted.
4. Write unit tests for retry counts, backoff delays, and non-retryable short-circuiting.

# Technical Requirements
- Inject `Clock` / `Sleeper` abstraction so backoff unit tests run instantaneously without real sleeps.

# Constraints
- Never exceed `max_retries`.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/recovery/RetryAndRecoveryEngine.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/recovery/RetryAndRecoveryEngineTest.java`

# Acceptance Criteria
- Retryable errors retry up to `max_retries`; non-retryable errors pause immediately.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=RetryAndRecoveryEngineTest`

# Failure Conditions
- Infinite retry loop or auto-retrying a security violation.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-074`
