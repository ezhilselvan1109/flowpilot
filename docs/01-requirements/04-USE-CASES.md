# Use Cases

**Document ID:** DOC-104  
**Version:** 1.1.0  

---

## Purpose

This document describes the step-by-step interaction flows (main, alternate, and exception paths) between users, FLOWPILOT components, and external AI coding agents.

## Scope

Covers project initialization, automatic sequential execution, manual/hybrid human approval, verification failure and intervention, and crash recovery.

---

## UC-001: Sequential Automatic Execution

- **Actors:** Developer, AI Coding Agent (`AntigravityCliAdapter`)
- **Preconditions:** `.flowpilot/project.yaml` and `workflows/automatic.yaml` are valid; tasks exist under `tasks/`; `flowpilot validate` passes.
- **Main Flow:**
  1. The Developer executes `flowpilot run --workflow workflows/automatic.yaml`.
  2. `WorkflowEngine` creates a new `WorkflowRun` record in SQLite.
  3. The first eligible task with satisfied dependencies transitions `PENDING -> READY -> SUBMITTED -> RUNNING`.
  4. `PromptEngine` builds a deterministic prompt from task metadata, active rules, and prior context.
  5. `AgentRouter` routes the request to the selected `AgentAdapter`.
  6. When the agent finishes, the task transitions `RUNNING -> VERIFYING`.
  7. `VerificationEngine` independently checks expected files and runs all `Verification Commands`.
  8. When all checks pass, the task is marked `COMPLETED`, and the next dependent task automatically becomes `READY`.
- **Exception Flow:** If verification fails, `UC-003` (Retry and Recovery) is triggered.

```mermaid
sequenceDiagram
    actor Dev as Developer
    participant CLI as CLI Interface
    participant WE as WorkflowEngine
    participant PE as PromptEngine
    participant AA as AgentAdapter
    participant VE as VerificationEngine
    participant DB as SQLite Store

    Dev->>CLI: flowpilot run --workflow automatic.yaml
    CLI->>WE: startRun(workflowId)
    WE->>DB: saveRun(RUNNING)
    loop Next READY Task
        WE->>PE: buildPrompt(task, context)
        PE-->>WE: RenderedPrompt
        WE->>DB: updateState(SUBMITTED, idempotencyKey)
        WE->>AA: submit(request)
        AA-->>WE: AgentResult(FINISHED)
        WE->>VE: verify(task)
        alt Verification Passed
            VE-->>WE: VerificationReport(PASS)
            WE->>DB: updateState(COMPLETED)
        else Verification Failed
            VE-->>WE: VerificationReport(FAIL, logs)
            WE->>DB: updateState(FAILED -> RETRYING)
        end
    end
    WE-->>CLI: RunCompletedSummary
```

---

## UC-002: Manual and Hybrid Approval Flow

- **Actors:** Developer / Tech Lead
- **Preconditions:** Workflow is running in `MANUAL` or `HYBRID` mode; a task is in `READY` state.
- **Main Flow:**
  1. `ApprovalManager` evaluates whether approval is required (`MANUAL`: always; `HYBRID`: for `HIGH`/`CRITICAL` priority or `execution_mode: MANUAL` tasks).
  2. The task transitions `READY -> WAITING_FOR_APPROVAL` and renders a prompt preview.
  3. The Developer approves via `flowpilot approve --run <runId> --task TASK-XXX` (or interactively).
  4. `ApprovalManager` writes the decision to `approval_records` and `audit_events`, and the task proceeds to `SUBMITTED -> RUNNING`.
- **Alternate Flow:** If the Developer rejects the task, it transitions to `PAUSED_FOR_INTERVENTION`.

---

## UC-003: Verification Failure, Retry, and Human Intervention

- **Actors:** System (`RetryAndRecoveryEngine`), Developer
- **Preconditions:** `VerificationEngine` detects a missing expected file or a non-zero verification command exit code.
- **Main Flow:**
  1. The task transitions `VERIFYING -> FAILED`.
  2. If `retryCount < maxRetries` and the failure is retryable, it transitions `FAILED -> RETRYING -> RUNNING` with redacted failure logs injected into the retry prompt.
  3. If `retryCount == maxRetries`, it transitions `FAILED -> PAUSED_FOR_INTERVENTION` and pauses the run.
  4. After fixing the root cause, the Developer runs `flowpilot resume --run <runId>`, returning the task to `READY`.

---

## UC-004: Crash Recovery and Resume

- **Actors:** Developer / CI Engineer
- **Preconditions:** A prior `WorkflowRun` terminated unexpectedly leaving an active or stale lease lock.
- **Main Flow:**
  1. The user runs `flowpilot resume --run <runId>` (with `--force-claim` if reclaiming an expired/stale lease).
  2. `ExecutionStateManager` loads the latest checkpoint from SQLite.
  3. Stale `RUNNING` / `SUBMITTED` tasks are reconciled safely without duplicate submission.
  4. Already `COMPLETED` tasks are skipped, and execution resumes from the next eligible task.

---

## Related Documents

- [Functional Requirements](01-FUNCTIONAL-REQUIREMENTS.md)
- [Workflow Engine Specification](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Task Lifecycle Specification](../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
