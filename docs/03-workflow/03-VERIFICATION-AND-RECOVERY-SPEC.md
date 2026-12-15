# Verification and Recovery Specification

**Document ID:** DOC-303  
**Version:** 1.1.0  

---

## Purpose

This document defines how `VerificationEngine` independently validates task outputs after an agent reports completion, and how `RetryAndRecoveryEngine` manages retries, backoff, error-context injection, and human intervention.

## Scope

Applies to verification and recovery components inside `flowpilot-engine` and all task `# Verification Commands` / `# Expected Files` sections.

---

## 1. Independent Verification Pipeline

Before any task can enter `COMPLETED`, all applicable checks must pass:

1. **File Existence & Non-Empty Verifier:** Confirms every path in `# Expected Files` exists inside `workspaceRoot`, is a regular file, and is non-empty.
2. **Command Verifier:** Executes every command in `# Verification Commands` (e.g., `mvn test`, validation scripts) under `SecurityPolicyEnforcer` controls and verifies exit code `0`.
3. **Boundary & Git Diff Verifier:** Confirms no forbidden or out-of-scope files were modified (e.g., no `.java` files during documentation-only `PHASE-00`).
4. **Structured Output / Format Verifier (Optional):** Validates expected JSON/YAML/Markdown structure where configured.

```mermaid
flowchart LR
    AgentDone["Agent Outcome"] --> V1["1. Expected Files Check"]
    V1 -->|Pass| V2["2. Verification Commands (Exit Code 0)"]
    V1 -->|Fail| Fail["VerificationReport(FAILED)"]
    V2 -->|Pass| V3["3. Boundary & Format Check"]
    V2 -->|Fail| Fail
    V3 -->|Pass| Pass["VerificationReport(PASSED) -> COMPLETED"]
    V3 -->|Fail| Fail
```

---

## 2. Retry and Recovery Policy

| Failure Category | Retryable? | Backoff Strategy |
| :--- | :--- | :--- |
| Verification command exit code != `0` | Yes (up to `max_retries`) | Linear / Exponential (`5s`, `15s`, `30s`) |
| Expected file missing or empty | Yes (up to `max_retries`) | Immediate / `5s` with missing file paths injected |
| Agent transient timeout or rate limit | Yes (up to `max_retries`) | Exponential backoff (`10s`, `30s`, `60s`) |
| Security policy violation / denylisted command | **No** (Non-retryable) | Immediate transition to `PAUSED_FOR_INTERVENTION` |
| Invalid configuration / missing `agy` binary | **No** (Non-retryable) | Immediate transition to `PAUSED_FOR_INTERVENTION` |

## 3. Recovery Prompt Enrichment

On each retry attempt, `PromptEngine` prepends/injects:
- The attempt counter (`Attempt 2 of 3`).
- The failing verification check name and command.
- Redacted `stderr` / `stdout` (capped at the last 80 lines to fit token budgets).
- Explicit instructions directing the agent to resolve the root cause and re-verify before returning.

---

## Related Documents

- [Task Lifecycle Specification](02-TASK-LIFECYCLE-SPEC.md)
- [ADR-009: Independent Task Verification](../02-architecture/ADR/ADR-009-independent-task-verification.md)
- [Error Recovery Skill](../../skills/error-recovery/SKILL.md)
