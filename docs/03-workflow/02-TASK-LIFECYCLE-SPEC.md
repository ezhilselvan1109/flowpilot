# Task Lifecycle Specification

**Document ID:** DOC-302  
**Version:** 1.1.0  

---

## Purpose

This document defines every valid `TaskStatus` state, allowed state transitions, transition guards, and failure/recovery paths in the FLOWPILOT task lifecycle state machine.

## Scope

Applies to `ExecutionStateManager`, `WorkflowEngine`, `ApprovalManager`, `VerificationEngine`, and `RetryAndRecoveryEngine`.

---

## 1. Complete State Machine Diagram

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> READY : All dependencies COMPLETED
    PENDING --> SKIPPED : skip_if condition met

    READY --> WAITING_FOR_APPROVAL : Approval required (MANUAL/HYBRID)
    READY --> SUBMITTED : Auto-approved (AUTOMATIC/HYBRID)

    WAITING_FOR_APPROVAL --> SUBMITTED : Human APPROVED
    WAITING_FOR_APPROVAL --> PAUSED_FOR_INTERVENTION : Human REJECTED
    WAITING_FOR_APPROVAL --> STOPPED : User stopped run

    SUBMITTED --> RUNNING : Agent accepted prompt
    SUBMITTED --> FAILED : Adapter submission failure

    RUNNING --> VERIFYING : Agent returned completion
    RUNNING --> FAILED : Agent error / Timeout / Cancelled
    RUNNING --> STOPPED : User hard stop

    VERIFYING --> COMPLETED : All verification checks PASSED
    VERIFYING --> FAILED : Any verification check FAILED

    FAILED --> RETRYING : attempt < max_retries & retryable
    FAILED --> PAUSED_FOR_INTERVENTION : retries exhausted OR non-retryable

    RETRYING --> RUNNING : Backoff elapsed & recovery prompt sent

    PAUSED_FOR_INTERVENTION --> READY : Human fixed & resumed
    PAUSED_FOR_INTERVENTION --> STOPPED : User aborted run

    COMPLETED --> [*]
    SKIPPED --> [*]
    STOPPED --> [*]
```

---

## 2. State Definitions and Allowed Transitions

| State | Meaning | Allowed Next States |
| :--- | :--- | :--- |
| `PENDING` | Task registered; one or more dependencies are incomplete | `READY`, `SKIPPED` |
| `READY` | All dependencies satisfied; eligible for execution | `WAITING_FOR_APPROVAL`, `SUBMITTED`, `PAUSED` |
| `WAITING_FOR_APPROVAL` | Awaiting human approval decision | `SUBMITTED`, `PAUSED_FOR_INTERVENTION`, `STOPPED` |
| `SUBMITTED` | `idempotency_key` persisted and prompt dispatched to adapter | `RUNNING`, `FAILED` |
| `RUNNING` | AI coding agent is actively executing the task | `VERIFYING`, `FAILED`, `STOPPED` |
| `VERIFYING` | `VerificationEngine` is running independent checks | `COMPLETED`, `FAILED` |
| `COMPLETED` | Terminal success state **reached only after verification PASSES** | *(Terminal)* |
| `FAILED` | Agent failure, timeout, or verification failure | `RETRYING`, `PAUSED_FOR_INTERVENTION` |
| `RETRYING` | Backoff delay and failure-enriched recovery prompt preparation | `RUNNING` |
| `PAUSED_FOR_INTERVENTION` | Halted for human diagnosis and remediation | `READY`, `STOPPED` |
| `PAUSED` | Temporarily paused by user command (`flowpilot pause`) | `READY`, `STOPPED` |
| `STOPPED` | Permanently stopped by user command (`flowpilot stop`) | *(Terminal)* |
| `SKIPPED` | Bypassed via explicit `skip_if` predicate | *(Terminal)* |

---

## 3. Strictly Forbidden Transitions

- Direct `RUNNING -> COMPLETED` transitions are **forbidden** (`VERIFYING` is mandatory).
- Direct `PENDING -> SUBMITTED` transitions are **forbidden** (`READY` + `ApprovalManager` evaluation is mandatory).
- Terminal states (`COMPLETED`, `STOPPED`, `SKIPPED`) cannot automatically transition back to active states.

---

## Related Documents

- [Workflow Engine Specification](01-WORKFLOW-ENGINE-SPEC.md)
- [Verification and Recovery Specification](03-VERIFICATION-AND-RECOVERY-SPEC.md)
- [Domain Models](../02-architecture/03-DOMAIN-MODELS.md)
