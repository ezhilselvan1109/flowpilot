# Workflow Engine Specification

**Document ID:** DOC-301  
**Version:** 1.1.0  

---

## Purpose

This document specifies how the core `WorkflowEngine` resolves the task DAG sequentially, enforces execution modes, evaluates conditional transitions, handles timeouts, executes pause/resume/stop, recovers from checkpoints, and prevents duplicate submissions.

## Scope

Applies to `flowpilot-engine` and `workflows/*.yaml` definitions.

---

## 1. Sequential and Dependency-Aware Execution

1. `TaskManager` parses all task files and builds a Directed Acyclic Graph (`TaskGraph`).
2. `WorkflowEngine` computes a deterministic execution order using Kahn's topological sort (tie-breaker: Phase ascending, then `TASK-XXX` ID ascending).
3. A task transitions `PENDING -> READY` only after all of its `dependencies` reach `COMPLETED` (or conditionally `SKIPPED`).
4. Sequential default: Only one task runs at a time (`max_parallel_tasks: 1`) to avoid workspace file conflicts.

## 2. Execution Modes (`MANUAL`, `AUTOMATIC`, `HYBRID`)

| Mode | Behavior |
| :--- | :--- |
| **`MANUAL`** | Every `READY` task transitions to `WAITING_FOR_APPROVAL` and waits for explicit human approval before `SUBMITTED`. |
| **`AUTOMATIC`** | `READY` tasks auto-approve directly to `SUBMITTED -> RUNNING`; once verified, the next eligible task starts automatically. |
| **`HYBRID`** | Tasks with `execution_mode: MANUAL`, `priority: CRITICAL`, or belonging to gated phases pause in `WAITING_FOR_APPROVAL`; all others run automatically. |

## 3. Conditional Transitions

Workflows and tasks support the following conditional transition hooks:
- `on_success`: Advances to the next eligible `READY` task (default: `NEXT_IN_DAG`).
- `on_failure`: Evaluates `RETRY` (if `attempt < max_retries`), `PAUSE_FOR_INTERVENTION`, or `STOP_WORKFLOW`.
- `on_timeout`: Evaluates `CANCEL_AND_RETRY` or `PAUSE_FOR_INTERVENTION`.
- `skip_if`: If the configured predicate evaluates to `true` (e.g., `env.SKIP_OPTIONAL == true` or verified artifact checksum already present), transitions `PENDING -> SKIPPED`.

## 4. Timeout Handling

- Every task has a bounded `timeout_seconds` (workflow default e.g. `900s`).
- Upon expiration, `WorkflowEngine` immediately calls `AgentRouter.cancel(handle)` to terminate the subprocess or SDK turn (graceful `5s` window before forceful kill), then routes the failure to `RetryAndRecoveryEngine`.

## 5. Pause, Resume, Stop, and Checkpoint Recovery

- **Pause (`flowpilot pause`):** Allows the active step or verification boundary to finish cleanly, persists `WorkflowRun` status `PAUSED` in SQLite, and does not submit the next task.
- **Stop (`flowpilot stop`):** Cancels the active agent handle, releases the run lease lock, and marks the run `STOPPED`.
- **Resume (`flowpilot resume`):** Loads the latest checkpoint from SQLite:
  - `COMPLETED` tasks are skipped.
  - Stale `RUNNING` / `SUBMITTED` tasks are reconciled safely without duplicate submission.
  - `PAUSED_FOR_INTERVENTION` tasks return to `READY` after human remediation.

## 6. Duplicate Submission Protection

1. **Run-Level Lease Lock:** `workflow_runs.lease_owner` + `lease_expires_at` prevents two CLI processes from running the same `runId` simultaneously.
2. **Attempt-Level Idempotency Key:** `execution_attempts.idempotency_key` (`<runId>:<taskId>:<attempt>`) must be inserted under SQLite's `UNIQUE` constraint before `AgentAdapter.submit()` is invoked.

---

## Acceptance Criteria

- All three execution modes, conditional transitions, timeout cancellation, pause/resume/stop, and idempotency invariants are specified with explicit transition guards.

---

## Related Documents

- [Task Lifecycle Specification](02-TASK-LIFECYCLE-SPEC.md)
- [Verification and Recovery Specification](03-VERIFICATION-AND-RECOVERY-SPEC.md)
- [Database Design](../02-architecture/05-DATABASE-DESIGN.md)
