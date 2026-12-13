---
name: task-verification
description: >-
  Use this skill after an agent reports task completion to independently verify expected files, run verification commands, check workspace boundaries, and produce a pass/fail verification report.
---

# Task Verification Skill

## 1. Skill Name
`task-verification`

## 2. Description
A reusable Agent Skill that independently verifies expected output files, executes `# Verification Commands` (requiring exit code `0`), and checks workspace boundaries before allowing any task to reach `COMPLETED`.

## 3. When to Use
- Mandatory whenever a task transitions from `RUNNING` to `VERIFYING`.
- When running `flowpilot verify` manually.

## 4. When Not to Use
- Not applicable to `PENDING` tasks that have not been executed yet.

## 5. Required Input
- `TaskDefinition` (`Expected Files`, `Acceptance Criteria`, `Verification Commands`, `Constraints`).
- Workspace root path.

## 6. Execution Procedure
1. Verify every path in `Expected Files` exists, is a regular file inside `workspaceRoot`, and is non-empty.
2. Inspect `git status` / `git diff` to confirm phase/task boundary constraints were respected.
3. Execute each allowlisted command in `Verification Commands` within the verification timeout.
4. Confirm every command exits with code `0` and no required tests or assertions were skipped.
5. Produce a structured `VerificationReport` (`PASSED` or `FAILED`) recording per-check evidence.

## 7. Expected Output
- Structured `VerificationReport` containing pass/fail status and captured redacted command output.

## 8. Validation Rules
- Any missing expected file or non-zero command exit code must yield `FAILED`.
- Never mark a task `COMPLETED` based solely on agent prose.

## 9. Failure Handling
- When verification fails, capture the failing check, command, exit code, and bounded redacted stderr, then hand off to `error-recovery`.

## 10. Example Usage
```text
Use the `task-verification` skill to independently verify TASK-042 before transitioning it from VERIFYING to COMPLETED.
```
