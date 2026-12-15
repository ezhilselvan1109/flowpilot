# Dashboard API Server Architecture & Operations Runbook

**Document ID:** DOC-802  
**Version:** 1.0.0  
**Target Module:** `flowpilot-server` (`dev.flowpilot:flowpilot-server`, Maven profile `-Pdashboard`)  
**Scope:** Phase 3 Backend REST & SSE Server (`ui` branch; Phase 4 React/Vite frontend not yet implemented)

---

## 1. Architecture Summary

The FLOWPILOT dashboard backend (`flowpilot-server`) is an optional Maven module built only when activating `-Pdashboard`. The default 7-module reactor (`mvn clean verify`) excludes `flowpilot-server` so the shaded CLI artifact (`flowpilot-cli/target/flowpilot-cli-0.1.0-SNAPSHOT.jar`) and existing CLI workflows remain unchanged.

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
| `ApiRequestRouter` / `ApiErrorMapper` | `dev.flowpilot.server.http` | Routes all 18 REST and SSE path templates under `/api/v1` ([DOC-207](../02-architecture/07-DASHBOARD-API-CONTRACT.md)), enforces `FAIL_ON_UNKNOWN_PROPERTIES` and `max_request_bytes`, sets `nosniff`/`no-store`/`DENY` headers, and normalizes redacted `ErrorResponse` payloads |
| `DashboardDtos` | `dev.flowpilot.server.dto` | Immutable API DTO records aligned with [dashboard-openapi-contract.yaml](../09-release/dashboard-openapi-contract.yaml) |

---

## 2. Maven Build Profiles

- **Default CLI build (7 core modules + parent, unchanged):**
  ```powershell
  mvn clean verify
  ```
- **Full build including `flowpilot-server` (8 modules + parent):**
  ```powershell
  mvn -Pdashboard clean verify
  ```
- **Targeted server verification during development:**
  ```powershell
  mvn -Pdashboard -pl flowpilot-server -am test
  ```

---

## 3. Multi-Project Registry Configuration (`server.yaml`)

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

Notes:
- Relative `workspace` entries resolve against the directory containing `server.yaml`.
- Duplicate project IDs, malformed IDs (`^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`), Windows drive-relative syntax, missing `.flowpilot/project.yaml`, and symlinked workspace roots fail startup fast.
- If `bearer_token` is omitted or started purely via `--project` flags, `FlowpilotServer` generates a 256-bit `SecureRandom` URL-safe Base64 control token and prints it once to stdout at startup. It is never returned through HTTP responses or API logs.

---

## 4. Startup Commands

Start from a YAML registry:

```powershell
java -cp "flowpilot-server/target/*" dev.flowpilot.server.FlowpilotServer --config server.yaml
```

Or launch directly with explicit workspace registrations:

```powershell
java -cp "flowpilot-server/target/*" dev.flowpilot.server.FlowpilotServer `
  --project alpha=D:\workspaces\alpha `
  --host 127.0.0.1 `
  --port 8080
```

CLI options supported by `FlowpilotServer`:
- `--config <path>`: Load `ServerConfig` YAML file.
- `--project <id>=<workspacePath>`: Register a workspace (repeatable; merges with `--config` when both are supplied).
- `--host <host>`: Override bind address (defaults to `127.0.0.1`).
- `--port <port>`: Override listen port (defaults to `8080`).

---

## 5. Authentication, Security Controls & Limitations

- **Token scopes:**
  - `bearer_token` (`flowpilot:control`): Permitted for all `GET` reads, SSE `/api/v1/events`, and mutating `PUT` / `POST` operations.
  - `read_token` (`flowpilot:read`, optional): Permitted for `GET` reads and `/api/v1/events` only; rejected with `403 FORBIDDEN` on `PUT` / `POST`.
- **Token transport:** Clients must pass `Authorization: Bearer <token>`. Requests carrying `?token=` or `?access_token=` in URL query parameters are rejected with `401 UNAUTHORIZED` even when a valid `Authorization` header is also sent (preventing browser history/log leakage).
- **Origin & CSRF defense:** Mutating requests (`PUT`/`POST`) with an `Origin` header outside `allowed_origins`, as well as disallowed `OPTIONS` preflight requests, receive `403 FORBIDDEN`.
- **Settings immutability:** `PUT /api/v1/projects/{projectId}/settings` delegates to `ProjectManager.updateSettings(...)`, writing atomically via a temp file + `ATOMIC_MOVE` fallback. Fields under `project.*`, `paths.*`, and `rules.active` are strictly immutable and rejected before any filesystem write (`ProjectSummary`/`ProjectDetail` also omit raw absolute filesystem paths).
- **Redaction (`SecretRedactor`):** Applied consistently to API DTOs, error responses, logs, audit payloads, approval prompts/comments, and SSE event payloads.
- **Known operational boundaries & limitations:**
  - The backend serves `/api/v1/*` JSON and SSE only; static frontend UI bundling belongs to Phase 4 (`flowpilot-dashboard/`).
  - SSE replay is bounded in memory by `sse_ring_buffer_capacity` (minimum `16`, default `1000` events); historical execution logs and audit events beyond the ring buffer are served from SQLite via `GET /api/v1/executions/{executionId}/logs`.
  - Under default HTTP/1.1 keep-alive/CORS loopback assumptions, non-loopback binding requires an explicit firewall/TLS tunnel because `FlowpilotServer` binds plain HTTP via JDK `HttpServer`.
  - Symlinked workspace root rejection tests (`ServerConfigAndRegistryTest.rejectsSymlinkedWorkspaceRootWhenOsPermitsSymlinks`, plus pre-existing workspace symlink tests) assume OS symlink creation privilege (`mklink`/Developer Mode on Windows; native on Linux).

---

## 6. Interactive Approvals & SSE Recovery Flow

1. When a run under `MANUAL` or `HYBRID` execution encounters a task requiring human approval, `RunExecutionSupervisor` uses a non-interactive dashboard `ApprovalChannel` so worker virtual threads do not block stdin and SQLite leases are released cleanly in `PAUSED_FOR_INTERVENTION`.
2. Pending tasks appear in `GET /api/v1/approvals`.
3. Operators submit explicit `POST /api/v1/approvals/{approvalId}/approve` (`PRE_APPROVED`) or `POST /api/v1/approvals/{approvalId}/reject` (`REJECTED`) decisions (without auto-starting execution), then explicitly resume execution via `POST /api/v1/executions/{executionId}/resume`.
4. Live subscribers consume `GET /api/v1/events` (`text/event-stream`) with optional `?projectId=`, `?executionId=`, and `Last-Event-ID` header replay.

---

## 7. Related Documents

- [Dashboard REST and SSE API Contract (DOC-207)](../02-architecture/07-DASHBOARD-API-CONTRACT.md)
- [Dashboard OpenAPI Contract](../09-release/dashboard-openapi-contract.yaml)
- [ADR-012 — CLI Primary and Future Dashboard API](../02-architecture/ADR/ADR-012-cli-primary-and-future-dashboard-api.md)
- [Operations & Runbook (DOC-801)](01-LOGGING-MONITORING-AND-RUNBOOK.md)
- [Requirements Traceability Matrix (DOC-105)](../01-requirements/05-TRACEABILITY-MATRIX.md)
