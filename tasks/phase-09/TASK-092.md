---
id: TASK-092
title: Crash Recovery and Duplicate Submission Chaos Tests
phase: PHASE-09
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-082"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement end-to-end chaos and crash-recovery tests simulating JVM interruption mid-workflow and verifying zero duplicate submissions and clean checkpoint resume.

# Scope
Full-stack E2E tests in `flowpilot-cli` using temp workspaces, SQLite WAL files, and `MockAgentAdapter`.

# Instructions
1. Simulate workflow running Task 1 -> Completed, Task 2 -> Interrupted mid-run (stale lease left in DB).
2. Invoke `flowpilot resume --force-claim` and assert Task 1 is never re-submitted.
3. Verify `execution_attempts.idempotency_key` blocks duplicate attempt submission.
4. Test `MANUAL`, `AUTOMATIC`, and `HYBRID` workflows end-to-end.

# Technical Requirements
- Verify SQLite DB integrity (`PRAGMA integrity_check`) after recovery.

# Constraints
- No flaky timing sleeps; use deterministic synchronization latches (`CountDownLatch`).

# Expected Files
- `flowpilot-cli/src/test/java/dev/flowpilot/e2e/CrashRecoveryE2ETest.java`
- `flowpilot-cli/src/test/java/dev/flowpilot/e2e/WorkflowModesE2ETest.java`

# Acceptance Criteria
- Zero duplicate submissions, 0 skipped assertions, and 100% E2E pass rate.

# Verification Commands
- `mvn -pl flowpilot-cli verify`

# Failure Conditions
- Flaky test execution or duplicate invocation of `COMPLETED` tasks.

# Completion Requirements
- Full E2E suite passes with exit code `0`.

# Next Task
- `TASK-101`
