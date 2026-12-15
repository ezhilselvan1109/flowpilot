# Dashboard API Server Architecture & Operations Runbook

**Document ID:** DOC-802
- **Version:** 1.1.0
- **Target Module:** `flowpilot-server` (`dev.flowpilot:flowpilot-server`, Maven profile `-Pdashboard`)
- **Scope:** Phase 3 Backend REST & SSE Server (`ui` branch; paired with Phase 4 React/TypeScript/Vite frontend in `flowpilot-dashboard/` — [DOC-903](../09-release/DASHBOARD-FRONTEND-RUNBOOK.md))

---

## 1. Architecture Summary

The FLOWPILOT dashboard backend (`flowpilot-server`) is an optional Maven module activated only when building with `-Pdashboard`. The default 7-module reactor (`mvn clean verify`) excludes `flowpilot-server` so the shaded CLI artifact (`flowpilot-cli/target/flowpilot-cli-0.1.0-SNAPSHOT.jar`) and existing CLI workflows remain unchanged.

Key implementation components in `dev.flowpilot.server`:

| Component | Package | Responsibility |
| :--- | :--- | :--- |
| `FlowpilotServer` | `dev.flowpilot.server` | Embedded JDK `com.sun.net.httpserver.HttpServer` host with Java 21 virtual threads (`Executors.newVirtualThreadPerTaskExecutor()`), lifecycle management (`AutoCloseable`), and `--config`/`--project`/`--host`/`--port` CLI entrypoint |
| `ServerConfig` | `dev.flowpilot.server.config` | Immutable configuration loader supporting YAML (`snake_case`), relative workspace path resolution, loopback defaults (`127.0.0.1:8080`), allowed Origin policies, and `SecureRandom` local bearer token generation |
| `ProjectRegistry` | `dev.flowpilot.server.config` | Multi-project startup registry validating workspace directories with `ProjectConfig.enforceRealPathContainment(...)` and `ProjectManager.loadProject(...)` and maintaining isolated SQLite persistence handles (`SqliteConnectionManager`, repositories, `ExecutionStateManager`, `LeaseAndIdempotencyService`) |
| `SecurityFilter` | `dev.flowpilot.server.security` | Constant-time `MessageDigest.isEqual` bearer authentication (`flowpilot:control` / `flowpilot:read`), URL credential leakage rejection (`token` / `access_token` query params rejected), strict `Origin` allowlist checks on mutating requests and preflight, and `Content-Type: application/json` guards |
| `RunExecutionSupervisor` | `dev.flowpilot.server.execution` | Virtual-thread asynchronous supervisor invoking `DefaultWorkflowEngine.execute(...)` / `resume(...)` / `pause(...)` / `stop(...)`, preventing concurrent duplicate active runs per project, preserving run adapter selection on resume, and enforcing clean shutdown cancellation |
| `ExecutionEventHub` | `dev.flowpilot.server.sse` | Thread-safe SSE hub bridging `ExecutionEventListener`, `AgentEventListener`, and worker log lines into a bounded ring buffer with `Last-Event-ID` replay, periodic `HEARTBEAT` frames, `SecretRedactor` masking, and disconnected subscriber cleanup |
| `DashboardService` | `dev.flowpilot.server.service` | Orchestrates project, task, workflow, execution, approval, agent adapter, and atomic `ProjectManager.updateSettings(...)` calls without duplicating core engine/DAG/verification logic |
| `ApiRequestRouter` / `ApiErrorMapper` | `dev.flowpilot.server.http` | Routes all 18 path templates (19 HTTP operations) under `/api/v1` ([DOC-207](../02-architecture/07-DASHBOARD-API-CONTRACT.md)), enforces `FAIL_ON_UNKNOWN_PROPERTIES` and `max_request_bytes`, sets `nosniff`/`no-store`/`DENY` headers, and normalizes redacted `ErrorResponse` payloads |
| `DashboardDtos` | `dev.flowpilot.server.dto` | Immutable API DTO records aligned with [dashboard-openapi-contract.yaml](../09-release/dashboard-openapi-contract.yaml) |

---

## 2. Backend Setup & Maven Build Profiles

Prerequisites: **Java 21 LTS (`JDK 21+`)** and **Apache Maven `3.9+`**.

- **Default CLI build (7 core modules + parent, unchanged):**
  ```powershell
  mvn clean verify
  ```
- **Full build including shaded executable `flowpilot-server` JAR (8 modules + parent):**
  ```powershell
  mvn -Pdashboard clean verify
  ```
- **Targeted server verification during development:**
  ```powershell
  mvn -Pdashboard -pl flowpilot-server -am test
  ```

After `mvn -Pdashboard clean verify`, the standalone shaded server JAR is packaged at:

`flowpilot-server/target/flowpilot-server-0.1.0-SNAPSHOT.jar`

---

## 3. Multi-Project Registry Configuration Reference (`server.yaml`)

Workspaces are registered explicitly at server startup; no API endpoint accepts arbitrary filesystem paths or registers new workspace roots at runtime.

```yaml
server:
  host: 127.0.0.1
  port: 8080
  bearer_token: "replace-with-local-control-token"
  read_token: "replace-with-optional-read-only-token"
  allowed_origins:
    - http://127.0.0.1:8080
    - http://localhost:8080
    - http://127.0.0.1:5173
    - http://localhost:5173
  max_request_bytes: 1048576
  sse_ring_buffer_capacity: 1000

projects:
  - id: flowpilot
    workspace: .
  - id: sample-service
    workspace: ../sample-service
```

Field validation rules:
- `server.host`: Non-blank bind host (defaults to `127.0.0.1`).
- `server.port`: `0..65535` (defaults to `8080`).
- `server.bearer_token`: Optional control token (`flowpilot:control`). When omitted or when starting purely via `--project` flags, `FlowpilotServer` generates a 256-bit `SecureRandom` URL-safe Base64 token and prints it once to stdout at startup. It is never exposed through API responses or logs.
- `server.read_token`: Optional read-only token (`flowpilot:read`).
- `server.allowed_origins`: Explicit Origin allowlist enforced on `PUT`/`POST` and `OPTIONS` preflight (defaults to loopback `8080` and `5173` variants).
- `server.max_request_bytes`: Minimum `1024`, default `1048576` (`1 MiB`).
- `server.sse_ring_buffer_capacity`: Minimum `16`, default `1000`.
- `projects[].id`: Unique slug matching `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`.
- `projects[].workspace`: Contained directory path resolved relative to `server.yaml`'s parent directory; missing `.flowpilot/project.yaml`, Windows drive-relative syntax, and symlinked workspace roots fail startup fast.

---

## 4. Startup Commands

Start using a `server.yaml` file:

```powershell
java -jar flowpilot-server/target/flowpilot-server-0.1.0-SNAPSHOT.jar --config server.yaml
```

Or launch directly with explicit workspace registrations:

```powershell
java -jar flowpilot-server/target/flowpilot-server-0.1.0-SNAPSHOT.jar `
  --project alpha=D:\workspaces\alpha `
  --host 127.0.0.1 `
  --port 8080
```

Supported CLI flags (`FlowpilotServer.main`):
- `--config <path>`: Load `ServerConfig` YAML file.
- `--project <id>=<workspacePath>`: Register a workspace (repeatable; appends to `--config` registrations if combined).
- `--host <host>`: Override bind address (defaults to `127.0.0.1`).
- `--port <port>`: Override listen port (defaults to `8080`).

---

## 5. Authentication & Origin Security

- **Token scopes:**
  - `bearer_token` (`flowpilot:control`): Permitted for all `GET` reads, `GET /api/v1/events`, and mutating `PUT` / `POST` operations.
  - `read_token` (`flowpilot:read`, optional): Permitted for `GET` reads and `/api/v1/events` only; mutating `PUT` / `POST` requests return `403 FORBIDDEN`.
- **Token transport:** Pass `Authorization: Bearer <token>`. Requests carrying `?token=` or `?access_token=` in URL query parameters are rejected with `401 UNAUTHORIZED` even if a valid `Authorization` header is also present.
- **Origin & CSRF defense:** Mutating requests (`PUT`/`POST`) with an `Origin` outside `allowed_origins`, as well as disallowed `OPTIONS` preflight requests, fail with `403 FORBIDDEN`.
- **Settings immutability:** `PUT /api/v1/projects/{projectId}/settings` delegates to `ProjectManager.updateSettings(...)`, writing atomically via temp file + `ATOMIC_MOVE` fallback while preserving `project.*`, `paths.*`, and `rules.active` as immutable. `ProjectSummary`/`ProjectDetail` omit raw absolute filesystem paths.
- **Secret redaction (`SecretRedactor`):** Applied consistently to API DTOs, error payloads, logs, audit entries, approval prompt previews/comments, and SSE event payloads.

---

## 6. REST API Endpoint Reference (`/api/v1`)

All 18 path templates (19 HTTP operations) match [DOC-207](../02-architecture/07-DASHBOARD-API-CONTRACT.md) and [dashboard-openapi-contract.yaml](../09-release/dashboard-openapi-contract.yaml):

| Group | Method & Path | Scope | Success |
| :--- | :--- | :--- | :--- |
| **Projects (3)** | `GET /api/v1/projects` | `flowpilot:read` | `200` `ProjectSummary[]` |
| | `GET /api/v1/projects/{projectId}` | `flowpilot:read` | `200` `ProjectDetail` |
| | `PUT /api/v1/projects/{projectId}/settings` | `flowpilot:control` | `200` `ProjectDetail` |
| **Tasks (2)** | `GET /api/v1/tasks?projectId=...` (`runId`, `phase`, `status`, `priority`, `executionMode`, `search<=200`) | `flowpilot:read` | `200` `TaskSummary[]` |
| | `GET /api/v1/tasks/{taskId}?projectId=...` (`runId`) | `flowpilot:read` | `200` `TaskDetail` |
| **Workflows (1)** | `GET /api/v1/workflows?projectId=...` | `flowpilot:read` | `200` `WorkflowCatalog` |
| **Executions (8 ops / 7 paths)** | `GET /api/v1/executions` (`projectId`, `status`, `limit 1..200`) | `flowpilot:read` | `200` `RunSummary[]` |
| | `POST /api/v1/executions` | `flowpilot:control` | `202` `ControlActionResult` |
| | `GET /api/v1/executions/{executionId}` | `flowpilot:read` | `200` `RunDetail` |
| | `GET /api/v1/executions/{executionId}/dag` | `flowpilot:read` | `200` `TaskDag` |
| | `GET /api/v1/executions/{executionId}/logs` (`limit 1..1000`, `afterSequence >= 0`) | `flowpilot:read` | `200` `ExecutionLogsPage` |
| | `POST /api/v1/executions/{executionId}/pause` | `flowpilot:control` | `200` `ControlActionResult` |
| | `POST /api/v1/executions/{executionId}/resume` | `flowpilot:control` | `202` `ControlActionResult` |
| | `POST /api/v1/executions/{executionId}/cancel` | `flowpilot:control` | `200` `ControlActionResult` |
| **Approvals (3)** | `GET /api/v1/approvals` (`projectId`, `executionId`) | `flowpilot:read` | `200` `ApprovalQueue` |
| | `POST /api/v1/approvals/{approvalId}/approve` (`{executionId}:{taskId}`) | `flowpilot:control` | `200` `ApprovalActionResult` |
| | `POST /api/v1/approvals/{approvalId}/reject` (`{executionId}:{taskId}`) | `flowpilot:control` | `200` `ApprovalActionResult` |
| **Agents (1)** | `GET /api/v1/agents` (`projectId`) | `flowpilot:read` | `200` `AgentAdapterStatus[]` |
| **Events (1)** | `GET /api/v1/events` (`projectId`, `executionId`, header `Last-Event-ID`) | `flowpilot:read` | `200` `text/event-stream` |

*(Count note: `/executions` exposes 2 methods on the same path, totaling 18 OpenAPI path-method operations across 7 tags.)*

---

## 7. Server-Sent Events (SSE) & Interactive Approvals

### SSE Connection & Fetch-Based Streaming
- Browser `EventSource` cannot attach custom `Authorization` headers, and URL query tokens are blocked (`401`). Frontend and CLI HTTP clients should connect to `GET /api/v1/events` using `fetch()` (or Java `HttpClient` / `curl`) with `Authorization: Bearer <token>` and `Accept: text/event-stream`, parsing `id:`, `event:`, and `data:` lines from the `ReadableStream`.
- Each frame emits a secret-redacted `DashboardSseEvent` JSON payload (`RUN_STARTED`, `TASK_TRANSITIONED`, `APPROVAL_REQUESTED`, `LOG_LINE`, `HEARTBEAT`, etc.).
- Pass the last seen numeric `id` in the `Last-Event-ID` header on reconnect to replay missed buffered events without duplicates.

### HITL Approval Lifecycle (`MANUAL` / `HYBRID`)
1. When an execution encounters an operator-gated task, `RunExecutionSupervisor` uses a non-interactive dashboard `ApprovalChannel` so worker virtual threads do not block stdin and SQLite leases are released cleanly in `PAUSED_FOR_INTERVENTION`.
2. Pending items appear in `GET /api/v1/approvals`.
3. Operators submit explicit `POST /api/v1/approvals/{approvalId}/approve` (`PRE_APPROVED`) or `POST /api/v1/approvals/{approvalId}/reject` (`REJECTED`) decisions without auto-starting execution, then resume via `POST /api/v1/executions/{executionId}/resume`.

---

## 8. Error Handling Reference

All error responses return an `ErrorResponse` JSON body (`errorCode`, `message`, `path`, `details`, `timestamp`) with secrets redacted:

| HTTP Status | `errorCode` | Trigger |
| :--- | :--- | :--- |
| `400` | `INVALID_CONFIGURATION`, `INVALID_JSON`, `INVALID_CONTENT_TYPE`, `DAG_VALIDATION_ERROR` | Malformed JSON or unknown JSON fields (`FAIL_ON_UNKNOWN_PROPERTIES`), missing/invalid `Content-Type: application/json` on JSON payloads, out-of-range query bounds, path traversal, invalid project settings, DAG failures |
| `401` | `UNAUTHORIZED` | Missing/invalid Bearer token or forbidden `?token=`/`?access_token=` query param |
| `403` | `FORBIDDEN` | Read-only token on `PUT`/`POST`, untrusted `Origin`, or `SecurityPolicyException` |
| `404` | `NOT_FOUND` | Unknown project, task, workflow file, execution run, approval target, or unknown endpoint |
| `405` | `METHOD_NOT_ALLOWED` | Unsupported HTTP method for a defined `/api/v1` path (including `POST /events`) |
| `409` | `STATE_CONFLICT` | Concurrent active run already executing for the same project, lease conflict, or invalid state transition (e.g., pausing a completed run or resuming a stopped run) |
| `413` | `PAYLOAD_TOO_LARGE` | Request payload exceeds `max_request_bytes` |
| `500` | `INTERNAL_ERROR` | Unexpected internal failure (stack trace never returned to client) |
| `503` | `ADAPTER_UNAVAILABLE` | No enabled/healthy adapter satisfies the run's `RoutingPolicy` |

---

## 9. Testing, Troubleshooting & Security Limitations

### Test Suites
- **Registry & config tests:** `ServerConfigAndRegistryTest` (YAML parsing, token generation, duplicate/invalid project IDs, relative path containment, symlink rejection).
- **Security & REST query tests:** `FlowpilotServerSecurityAndRestTest` (read/control scoping, constant-time Bearer rejections, Origin/preflight CORS blocks, `413` size limit, `FAIL_ON_UNKNOWN_PROPERTIES`, atomic settings writes, redaction).
- **Execution, approval & SSE tests:** `FlowpilotServerExecutionApprovalSseTest` (async `MockAgentAdapter` runs, DAG/log queries, SSE streaming + `Last-Event-ID` + `HEARTBEAT`, bounded ring buffer eviction, HYBRID approval/reject/resume, cooperative cancel, duplicate-run `409`).
- **OpenAPI contract & CLI parity tests:** `OpenApiContractComplianceTest` (parses `dashboard-openapi-contract.yaml`, asserts 18 operations, executes all 18 endpoints live, verifies response schemas against `required` + `additionalProperties: false`, verifies parameter bounds + `405`, and tests `FlowpilotServer.parseCliArgs`).

### Troubleshooting
- **Bind failure (`Address already in use`):** Change `server.port` in `server.yaml` or pass `--port <free-port>`.
- **`403 FORBIDDEN` from browser/Vite dev server:** Ensure your frontend origin (`http://localhost:5173`, etc.) is listed under `server.allowed_origins`.
- **`503 ADAPTER_UNAVAILABLE` on live run start:** Verify the project's `preferred_adapter` (`antigravity-cli`, etc.) is installed and healthy, or pass `"adapterId": "mock"` for simulation tests.
- **Windows skipped symlink tests:** OS symlink creation tests (`ServerConfigAndRegistryTest` and workspace/engine symlink suites) skip gracefully via JUnit `Assumptions` if Windows lacks Developer Mode / symlink privilege; run on Linux CI or elevated Windows privilege to execute them.

### Security Limitations
- SSE replay is bounded in memory by `sse_ring_buffer_capacity` (`16..`, default `1000`); older history is retrieved from SQLite via `GET /api/v1/executions/{executionId}/logs`.
- `FlowpilotServer` binds plain HTTP via JDK `HttpServer` for local loopback (`127.0.0.1`) use; non-loopback exposure requires a TLS-terminating reverse proxy/tunnel and firewall controls.
- Linux runtime validation (`mvn -Pdashboard clean verify` on Ubuntu) has not yet been executed locally; cross-platform verification is tracked via GitHub Actions CI.

---

## 10. Related Documents

- [Dashboard REST and SSE API Contract (DOC-207)](../02-architecture/07-DASHBOARD-API-CONTRACT.md)
- [Dashboard OpenAPI Contract](../09-release/dashboard-openapi-contract.yaml)
- [ADR-012 — CLI Primary and Future Dashboard API](../02-architecture/ADR/ADR-012-cli-primary-and-future-dashboard-api.md)
- [Operations & Runbook (DOC-801)](01-LOGGING-MONITORING-AND-RUNBOOK.md)
- [Requirements Traceability Matrix (DOC-105)](../01-requirements/05-TRACEABILITY-MATRIX.md)
