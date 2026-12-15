---
name: error-recovery
description: >-
  Use this skill when task execution or verification fails, to diagnose root causes from logs, decide retryability, prepare failure-enriched recovery prompts, or escalate to human intervention.
---

# Error Recovery Skill

## 1. Skill Name
`error-recovery`

## 2. Description
A reusable Agent Skill for diagnosing execution or verification failures, classifying retryability, preparing error-enriched retry prompts, or escalating cleanly to `PAUSED_FOR_INTERVENTION` with remediation steps.

## 3. When to Use
- When a task transitions `VERIFYING -> FAILED` or `RUNNING -> FAILED`.
- When a workflow enters `PAUSED_FOR_INTERVENTION`.

## 4. When Not to Use
- For normal first-attempt task execution (use `task-execution`).

## 5. Required Input
- Failed `VerificationReport` or `AgentOutcome.Failure`.
- Current `attempt_count`, `max_retries`, and redacted `stderr`/`stdout`.

## 6. Execution Procedure
1. Classify the failure: compile/test error, missing artifact, transient timeout, or non-retryable (security violation, invalid config, missing binary).
2. If non-retryable, transition immediately to `PAUSED_FOR_INTERVENTION`.
3. If retryable and `attempt_count < max_retries`, extract the concise root-cause lines from the failure output.
4. Inject the bounded failure diagnosis and remediation hints into `prompt-generation` for the next attempt.
5. If retries are exhausted, produce a concrete human remediation checklist before pausing in `PAUSED_FOR_INTERVENTION`.

## 7. Expected Output
- Root-cause diagnosis and recovery action (`RETRY_WITH_CONTEXT` or `PAUSE_FOR_INTERVENTION` with remediation steps).

## 8. Validation Rules
- Never exceed `max_retries`.
- Never auto-retry a security policy violation.

## 9. Failure Handling
- If two consecutive attempts fail with the exact same root error, request a changed approach or escalate to human intervention rather than repeating identical edits.

## 10. Example Usage
```text
Use the `error-recovery` skill to analyze the Maven compilation error from Attempt 1 of TASK-022 and prepare the retry context.
```
