# Dashboard Backend API & SSE Contract Specification

**Document ID:** DOC-207
- **Version:** 1.0.0 (Phase 2 Contract Baseline)
- **Authoritative OpenAPI Spec:** [dashboard-openapi-contract.yaml](../09-release/dashboard-openapi-contract.yaml)
- **Architectural Boundary:** [ADR-012](ADR/ADR-012-cli-primary-and-future-dashboard-api.md)

---

## 1. Scope and Approved Design Constraints

- **Server Runtime (`flowpilot-server`):** Java 21 `jdk.httpserver` (`com.sun.net.httpserver.HttpServer`) backed by virtual threads (`Executors.newVirtualThreadPerTaskExecutor()`), reusing existing Jackson `ObjectMapper` (`com.fasterxml.jackson.databind`), zero Spring Boot.
- **Network Binding:** Loopback-only `127.0.0.1:8080` default.
- **API Namespace:** REST + Server-Sent Events (SSE) under `/api/v1`.
- **Workspace Governance:** Explicit multi-project registry supplied at server startup; arbitrary filesystem browsing or unregistered path injection is forbidden.
- **Core Reuse & Separation:** All lifecycle state transitions, Kahn DAG scheduling, approvals, verification, lease checks, audit logging, and `SecretRedactor` enforcement remain exclusively inside `flowpilot-engine`, `flowpilot-workspace`, `flowpilot-persistence`, and `flowpilot-adapters`. `TASK-104` release verification remains independent and `PENDING`.

---

## 2. Endpoint Inventory (`/api/v1`)

| Method | Path | Scope | Delegation Target | Success Status |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/projects` | `flowpilot:read` | Registered workspace catalog + `TaskManager` + `RunRepository` | `200 OK` |
| `GET` | `/projects/{projectId}` | `flowpilot:read` | `ProjectConfig` + `TaskManager` + `WorkflowParser` | `200 OK` |
| `PUT` | `/projects/{projectId}/settings` | `flowpilot:control` | `ProjectConfig` validation + `ProjectManager` atomic YAML write | `200 OK` |
| `GET` | `/tasks` | `flowpilot:read` | `TaskManager` / `TaskGraph` + `TaskExecutionRepository` | `200 OK` |
| `GET` | `/tasks/{taskId}` | `flowpilot:read` | `TaskDefinition` + `TaskGraph` + attempts + `VerificationReport`s | `200 OK` |
| `GET` | `/workflows` | `flowpilot:read` | `WorkflowParser` + `WorkflowValidator` + baseline `TaskGraph` | `200 OK` |
| `GET` | `/executions` | `flowpilot:read` | `WorkflowDashboardFacade.listRuns()` filtered by project/status | `200 OK` |
| `POST` | `/executions` | `flowpilot:control` | `WorkflowEngine.execute(WorkflowRunRequest)` (async virtual thread) | `202 Accepted` |
| `GET` | `/executions/{executionId}` | `flowpilot:read` | `WorkflowDashboardFacade.getRunDetails()` + verification reports | `200 OK` |
| `GET` | `/executions/{executionId}/dag` | `flowpilot:read` | `WorkflowDashboardFacade.getTaskDag()` + `eligible` markers | `200 OK` |
| `GET` | `/executions/{executionId}/logs` | `flowpilot:read` | Redacted `AuditEventRepository` + in-run execution event ring buffer | `200 OK` |
| `POST` | `/executions/{executionId}/pause` | `flowpilot:control` | `WorkflowDashboardFacade.pause(RunId)` (`WorkflowEngine.pause`) | `200 OK` |
| `POST` | `/executions/{executionId}/resume` | `flowpilot:control` | `WorkflowDashboardFacade.resume(...)` (`WorkflowEngine.resume`) | `202 Accepted` |
| `POST` | `/executions/{executionId}/cancel` | `flowpilot:control` | `WorkflowEngine.stop(RunId)` | `200 OK` |
| `GET` | `/approvals` | `flowpilot:read` | `TaskRecord` (`WAITING_FOR_APPROVAL`) + `findApprovalsByRun` | `200 OK` |
| `POST` | `/approvals/{approvalId}/approve` | `flowpilot:control` | `ApprovalManager.recordExplicitApproval` (`PRE_APPROVED`) | `200 OK` |
| `POST` | `/approvals/{approvalId}/reject` | `flowpilot:control` | `WorkflowDashboardFacade.submitApproval(..., false, ...)` (`REJECTED`) | `200 OK` |
| `GET` | `/agents` | `flowpilot:read` | `DefaultAgentRouter` + `AgentAdapter` health + redacted last attempt | `200 OK` |
| `GET` | `/events` | `flowpilot:read` | SSE `ExecutionEventHub` (`ExecutionEventListener` + `AgentEventListener`) | `200 OK` (`text/event-stream`) |

---

## 3. DTO Validation Rules & Error Envelope

- **Identifiers:**
  - `projectId`: `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`
  - `taskId`: `^TASK-[0-9]{3,}$`
  - `executionId`: non-blank, length `1..128`
  - `approvalId`: `{executionId}:{taskId}` matching `^[A-Za-z0-9._-]+:TASK-[0-9]{3,}$`
- **Strict JSON Deserialization:** Unknown JSON fields rejected (`additionalProperties: false`, Jackson `FAIL_ON_UNKNOWN_PROPERTIES = true`).
- **Settings Mutation Guardrails (`UpdateProjectSettingsRequest`):**
  - Only `defaultWorkflow`, `executionMode`, `preferredAdapter`, `fallbackAdapters`, `allowExperimentalAdapters`, `sandboxEnabled`, `maxPromptTokens` (`500..200000`), `taskTimeoutSeconds` (`5..86400`), `maxRetries` (`0..10`), `requireIndependentVerification`, `commandAllowlistPrefixes`, and `commandDenylistPatterns` may be updated.
  - `paths.*` and `project.id` remain immutable via HTTP API to prevent workspace containment bypasses; every proposed change is re-validated via `ProjectConfig` before atomic write.
- **Standard Error Envelope (`ErrorResponse`):**
  - Schema: `{ errorCode, message, path?, details?, timestamp }` (`SecretRedactor` applied to `message` and `details`).
  - Domain exception to HTTP status mapping:
    - `ConfigurationException` (validation / schema / path errors) → `400 Bad Request` (`INVALID_CONFIGURATION`)
    - Missing registered project / run / task / pending approval → `404 Not Found` (`NOT_FOUND`)
    - Unauthenticated / invalid bearer token → `401 Unauthorized` (`UNAUTHORIZED`)
    - `SecurityPolicyException` / untrusted Origin / missing control scope → `403 Forbidden` (`FORBIDDEN`)
    - `IllegalStateTransitionException`, `LeaseConflictException`, `DuplicateSubmissionException` → `409 Conflict` (`STATE_CONFLICT`)
    - `DagValidationException` → `400 Bad Request` (`DAG_VALIDATION_ERROR`)
    - `AdapterUnavailableException` → `503 Service Unavailable` (`ADAPTER_UNAVAILABLE`)

---

## 4. Execution State & Approval Lifecycle Representation

- **Canonical `TaskStatus` Values:** `PENDING`, `READY`, `WAITING_FOR_APPROVAL`, `SUBMITTED`, `RUNNING`, `VERIFYING`, `COMPLETED`, `FAILED`, `RETRYING`, `PAUSED_FOR_INTERVENTION`, `PAUSED`, `STOPPED`, `SKIPPED`.
- **DAG Eligibility (`nextEligibleTaskId`, `TaskDagNode.eligible`):** Computed exclusively on the server from `TaskGraph` dependencies + persisted `TaskStatus` (`PENDING`/`READY` whose dependencies are all `COMPLETED` or `SKIPPED`). Frontend never unlocks blocked tasks or mutates dependency edges.
- **Approval Flow:**
  1. Engine pauses a gated `MANUAL`/`HYBRID` task into `WAITING_FOR_APPROVAL` and emits `APPROVAL_REQUESTED`.
  2. Dashboard `Approvals` page renders `PendingApprovalItem` (`approvalId = "{executionId}:{taskId}"`) with explicit confirmation UI.
  3. `POST /approvals/{approvalId}/approve` records `PRE_APPROVED` via `ApprovalManager`; operator then clicks Resume (or explicitly confirms resume) to run `POST /executions/{executionId}/resume` cleanly through `CheckpointRecoveryService`.
  4. `POST /approvals/{approvalId}/reject` records `REJECTED` + audit event without advancing dependent tasks.

---

## 5. Server-Sent Events (SSE) Schema (`GET /api/v1/events`)

- **Wire Format (`text/event-stream`):**
  ```text
  id: 42
  event: TASK_TRANSITIONED
  data: {"eventId":"42","eventType":"TASK_TRANSITIONED","projectId":"flowpilot","runId":"run-01","taskId":"TASK-012","fromStatus":"READY","toStatus":"RUNNING","message":"Starting TASK-012","occurredAt":"2026-12-15T02:55:00Z"}

  ```
- **`eventType` Enum:** Matches all `15` `ExecutionEventType` values plus `LOG_LINE` and `HEARTBEAT` (15–30s keep-alive).
- **Resilience & Security:** Supports optional `Last-Event-ID` replay from a bounded in-memory ring buffer. Frontend uses authenticated `fetch()` streaming instead of query-string tokens so bearer credentials never appear in browser URLs or server access logs.

---

## 6. Security Model

1. **Loopback-Only Default:** `127.0.0.1:8080` binding rejects remote interfaces unless explicitly overridden.
2. **Constant-Time Bearer Auth:** Every `/api/v1/*` request requires `Authorization: Bearer <token>` verified using `MessageDigest.isEqual`. Tokens distinguish `flowpilot:read` vs `flowpilot:control`.
3. **Origin / CSRF Protection:** All `POST` / `PUT` handlers verify `Origin` (or absent non-browser `Origin` when accompanied by explicit `Authorization: Bearer` header and `application/json` `Content-Type`) against exact loopback Vite/server origins (`http://127.0.0.1:*`, `http://localhost:*`).
4. **Secret Redaction Invariant:** `SecretRedactor` masks credentials (`AIza...`, `sk-...`, `ghp_...`, Bearer tokens, key/value pairs) across `WorkflowDashboardFacade`, `ExecutionEventHub` SSE messages, `ExecutionLogEntry`, `AgentAdapterStatus`, and `ErrorResponse`.
5. **No Arbitrary Filesystem Access:** Workspaces must be registered at `flowpilot-server` startup; workflow paths, active rules, and task files are always containment-checked by `ProjectConfig` and `SecurityPolicyEnforcer`.

---

## 7. Phase 2 Test Plan & Unresolved Implementation Dependencies

### Contract & Integration Test Plan (Phase 2 -> Phase 3+)
1. **Phase 2 (Active in `WorkflowDashboardFacadeTest`):**
   - OpenAPI `3.1.0` schema structure, server URL, `bearerAuth`, all `18` path templates (`19` HTTP operations) & methods, parameter patterns, `$ref` resolution, `ErrorResponse`, `DashboardSseEvent`, and JSON serialization/redaction of facade DTOs.
2. **Phase 3 (`flowpilot-server` JUnit 5 Suite):**
   - `401`/`403` tests (missing token, wrong token, untrusted `Origin`, read-only token calling mutating endpoint).
   - Multi-project registry containment (`404` unknown project, traversal path rejected in `startExecution`/`updateProjectSettings`).
   - Full lifecycle via HTTP + SSE: `POST /executions` -> SSE events -> `WAITING_FOR_APPROVAL` -> `POST /approvals/{id}/approve` -> `resume` -> `GET /executions/{id}/logs` -> `cancel` -> `409` lease/transition conflict checks.
3. **Phase 4–7 (React + Vitest + E2E):**
   - Component tests (`StatusBadge`, `ConfirmModal`, `DagViewer`, theme toggle), API mock/integration wiring tests, responsive & ARIA keyboard checks.

### Unresolved Implementation Dependencies (Track Before Phase 3)
1. **Multi-Project Registry Source (`flowpilot-server` startup):** Decide whether registered workspace paths are supplied solely via CLI arguments / startup JSON/YAML config file (e.g., `~/.flowpilot/server.yaml` or `--workspace id=path` flags) and validate every path at server boot with `ProjectManager`.
2. **Maven Reactor Inclusion vs. `TASK-104` Isolation:** Decide whether `flowpilot-server` is added as an optional Maven module enabled via profile (e.g., `-Pdashboard`) or directly to root `pom.xml` `<modules>` without altering `flowpilot-cli`'s shaded JAR dependencies.
3. **Async Execution Supervisor & Graceful Shutdown:** `WorkflowEngine.execute`/`resume` currently block the calling thread (`WorkflowEngineLoop`); Phase 3 needs an in-memory `RunExecutionSupervisor` in `flowpilot-server` tracking active virtual-thread futures and calling `WorkflowEngine.stop(runId)` cleanly on JVM shutdown.
4. **Live Log Streaming Source:** Decide whether `GET /executions/{executionId}/logs` merges SQLite `audit_events` + an in-memory per-run `ExecutionEventHub` ring buffer + redacted `.flowpilot/logs/flowpilot.jsonl` tail.
5. **Settings Persister Method in `ProjectManager`:** `ProjectManager` currently offers `initProject(Path, ProjectInitOptions)` (creates defaults). Phase 3 needs a dedicated atomic `updateSettings(Path, SettingsPatch)` method preserving existing `project.metadata` and `paths.*` while validating through `ProjectConfig`.
