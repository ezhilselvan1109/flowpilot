# Web Dashboard Frontend Architecture Specification

**Document ID:** DOC-208
- **Version:** 1.0.0 (Phase 4.0 Architecture Baseline)
- **Target Application Directory:** `flowpilot-dashboard/` (React 18+ / TypeScript / Vite, built independently from Maven default builds)
- **Backend Authority:** `flowpilot-server` (`0fbe94d`, `/api/v1` REST + SSE) — [DOC-207](07-DASHBOARD-API-CONTRACT.md), [OpenAPI Contract](../09-release/dashboard-openapi-contract.yaml), [DOC-802](../08-operations/02-DASHBOARD-SERVER-RUNBOOK.md)
- **Architectural Boundary:** [ADR-012](ADR/ADR-012-cli-primary-and-future-dashboard-api.md)

---

## 1. Architectural Principles & Strict Constraints

1. **Single Backend Source of Truth:** All workflow execution, Kahn DAG computation, task eligibility, SQLite WAL state transitions, human approval persistence, verification execution, lease protection, and secret redaction live exclusively inside the Java backend (`flowpilot-domain`–`flowpilot-server`). The React frontend never executes workflows, computes eligibility locally, or persists mock backend state.
2. **Independent Frontend Toolchain:** `flowpilot-dashboard/` manages npm dependencies, Vite bundling, TypeScript checking (`tsc`), ESLint, Prettier, Vitest + React Testing Library, and Playwright without coupling to Maven's 7-module CLI build or `-Pdashboard` server JAR.
3. **Zero Third-Party UI/CSS Frameworks:** Styled strictly with plain CSS custom properties (`tokens.css`, `themes.css`, `global.css`) and CSS Modules (`*.module.css`). Tailwind CSS, Bootstrap, Material UI, Ant Design, and Chakra UI are forbidden.
4. **In-Memory Session Authentication Only:** Local bearer tokens (`flowpilot:control` or `flowpilot:read`) exist strictly inside React application memory for the active browser tab session. Tokens are **never** stored in `localStorage`, `sessionStorage`, URL query strings, cookies, or console logs. Only non-secret UI preferences (`backendBaseUrl`, `theme`, `defaultProjectId`) may be persisted client-side.

---

## 2. Backend Contract Audit Findings & Integration Design

Based on live inspection of `flowpilot-server` (`SecurityFilter`, `ApiRequestRouter`, `ApiErrorMapper`, `DashboardDtos`, `DashboardService`, `ExecutionEventHub`) and [dashboard-openapi-contract.yaml](../09-release/dashboard-openapi-contract.yaml):

| Area | Audited Backend Behavior | Frontend Integration Requirement |
| :--- | :--- | :--- |
| **Endpoint Inventory** | `18` path templates / `19` HTTP operations across `7` tags (`Projects`: 3, `Tasks`: 2, `Workflows`: 1, `Executions`: 8 across 7 paths, `Approvals`: 3, `Agents`: 1, `Events`: 1) | Strict typed API services covering all 19 operations with zero invented routes (`no /overview`, `/health`, or `/workflows` mutations) |
| **CORS & Allowed Headers** | `ApiRequestRouter` allows `GET, POST, PUT, OPTIONS` and headers `Authorization, Content-Type, Last-Event-ID` for configured `allowed_origins` (`127.0.0.1:5173`, `localhost:5173`, `:8080`) | Only send `Authorization`, `Content-Type`, `Accept`, and `Last-Event-ID` headers; Vite dev proxy (`/api` -> `127.0.0.1:8080`) also supported alongside configurable loopback URL |
| **HTTP Error Mapping** | Backend emits `400` (`INVALID_CONFIGURATION`, `INVALID_JSON`, `INVALID_CONTENT_TYPE`, `DAG_VALIDATION_ERROR`), `401`, `403`, `404`, `405`, `409` (`STATE_CONFLICT`), `413`, `500`, `503` (`ADAPTER_UNAVAILABLE`). `429` is not emitted by JDK `HttpServer` today | `ApiClient` parses `ErrorResponse` (`errorCode`, `message`, `path`, `details`, `timestamp`) and normalizes `400, 401, 403, 404, 405, 409, 413, 429, 500, 503` + network timeouts cleanly |
| **Derived Overview Metrics** | Backend provides no `/overview` aggregate endpoint | Compute presentation totals strictly from `GET /projects`, `GET /executions`, and `GET /approvals.pendingApprovals` (documented in Section 4) |
| **Async Start Timing** | `POST /api/v1/executions` returns `202` before the virtual thread inserts the initial SQLite `workflow_runs` row | Run Detail polls past transient `404` for up to 3 seconds right after `POST /executions` navigation |
| **Execution Logs `afterSequence`** | `DashboardService.getExecutionLogs` offsets live `ExecutionEventHub` events by `+1,000,000` over SQLite `audit_events` `eventId` | Load initial log page with `afterSequence=0`, append live SSE `LOG_LINE`/lifecycle events deduplicated by ID, and perform explicit full refresh when requested |
| **Authenticated SSE Stream** | `GET /api/v1/events` sends `: connected` comment frame, monotonic `id`, `event`, `DashboardSseEvent` JSON `data`, and periodic `HEARTBEAT` frames (`projectId: null`, `runId: null`) | Single app-scoped `fetch()` + `ReadableStream` + `AbortController` manager using `Authorization: Bearer <token>`, `Last-Event-ID` reconnect header, exponential backoff, comment ignoring, heartbeat health tracking, and event deduplication |
| **HITL Approval Separation** | `POST /approvals/{id}/approve` records `PRE_APPROVED`; task remains paused until explicit `POST /executions/{id}/resume` | Never auto-call `resume` after `approve`; display explicit post-approval "Resume Execution" banner/action |
| **Settings Immutability** | `PUT /projects/{id}/settings` mutates supported `defaults.*` and `verification.*` fields only; `project.*`, `paths.*`, `rules.active` are read-only and raw host paths are never returned | Render metadata/paths/active rules read-only; only submit patched editable fields with client+server validation |

---

## 3. Application Structure & Routing (`flowpilot-dashboard/src/`)

```text
src/
├── app/
│   ├── App.tsx
│   ├── router.tsx
│   └── providers/
│       ├── AuthProvider.tsx        # In-memory bearer token, active project, backend URL, theme preferences
│       ├── SseProvider.tsx         # Single shared fetch-based SSE subscription & reconnect state
│       └── ToastProvider.tsx       # Transient notification queue
├── components/
│   ├── layout/                     # AppShell, Sidebar (8 routes), TopBar, Breadcrumbs, MobileNav
│   ├── common/                     # Button, IconButton, Badge, StatusBadge, Card, DataTable, Pagination,
│   │                               # Tabs, Dropdown, Breadcrumb, Tooltip, CodeBlock, StatCard
│   ├── forms/                      # Input, SearchInput, Select, Checkbox
│   ├── feedback/                   # Modal, ConfirmationDialog, Toast, Skeleton, EmptyState, ErrorState, LoadingState
│   └── charts/                     # ExecutionDagViewer (SVG + fallback table), LogViewer, Timeline
├── features/
│   ├── overview/
│   ├── projects/
│   ├── tasks/
│   ├── workflows/
│   ├── executions/
│   ├── approvals/
│   ├── agents/
│   └── settings/
├── services/
│   ├── api/
│   │   ├── apiClient.ts
│   │   ├── projectsApi.ts
│   │   ├── tasksApi.ts
│   │   ├── workflowsApi.ts
│   │   ├── executionsApi.ts
│   │   ├── approvalsApi.ts
│   │   └── agentsApi.ts
│   └── sse/
│       ├── eventParser.ts
│       └── eventStream.ts
├── hooks/
├── types/
│   └── api.ts                      # Strict TypeScript contracts matching dashboard-openapi-contract.yaml
├── utils/
├── styles/
│   ├── tokens.css                  # Typography, spacing, radius, shadows, z-index, layout dimensions
│   ├── themes.css                  # Light & Dark accessible CSS variables
│   └── global.css                  # Reset, focus rings, semantic helpers
└── main.tsx
```

Route map (`react-router-dom`):
- `/` → Redirects to `/overview`
- `/overview` → `OverviewPage`
- `/projects` and `/projects/:projectId` → `ProjectsPage` / `ProjectDetailPage`
- `/tasks` and `/tasks/:taskId` → `TasksPage` / `TaskDetailPage`
- `/workflows` → `WorkflowsPage`
- `/executions` and `/executions/:executionId` → `ExecutionsPage` / `ExecutionDetailPage`
- `/approvals` → `ApprovalsPage`
- `/agents` → `AgentsPage`
- `/settings` → `SettingsPage`

---

## 4. Derived Overview Metrics Specification

Since no dedicated overview summary endpoint exists in `dashboard-openapi-contract.yaml`, `OverviewPage` derives metrics solely from live API responses:

- **Total Projects:** `projects.length` (`GET /api/v1/projects`)
- **Total Tasks:** $\sum_{p \in \text{projects}} p.\text{totalTasks}$
- **Active Executions:** count of `executions` (`GET /api/v1/executions?limit=200`) with `status` in `['RUNNING', 'WAITING_FOR_APPROVAL', 'PAUSED', 'PAUSED_FOR_INTERVENTION']` (also breaking out strictly `RUNNING` vs paused/waiting in status distribution)
- **Completed Executions:** count of `executions` with `status === 'COMPLETED'`
- **Failed Executions:** count of `executions` with `status === 'FAILED'`
- **Pending Approvals:** `approvalQueue.pendingApprovals.length` (`GET /api/v1/approvals`)
- **Project Health Overview:** per-project completion percentage (`p.completionPercentage`) and `p.latestRunStatus` directly from `ProjectSummary`
- **Live Activity Feed:** recent SSE `DashboardSseEvent` frames (excluding `HEARTBEAT`) merged with latest runs

---

## 5. Authentication & Session Lifecycle

1. Unauthenticated users or users whose token triggers `401 UNAUTHORIZED` see an explicit **Connect / Authenticate** session panel (or inline reconnect prompt while preserving context) where they enter:
   - **Backend Base URL** (default `/api` when served/proxied via Vite or `http://127.0.0.1:8080/api/v1`)
   - **Bearer Token** (stored only in React state ref/context, masked in inputs, validated via `GET /api/v1/projects`)
2. When `403 FORBIDDEN` occurs because a `flowpilot:read` token attempts a `PUT`/`POST` mutation, the UI leaves the session active and informs the operator that `flowpilot:control` scope (or an allowed loopback `Origin`) is required.
3. Clicking **Sign Out / Clear Token** aborts the active SSE `AbortController`, clears the in-memory token, resets authenticated caches, and closes the session cleanly.

---

## 6. Design System & Accessibility

- **Light & Dark Themes:** `data-theme="light" | "dark"` on `document.documentElement`, high-contrast text/surface tokens (`#ffffff`/`#f8fafc` light; `#0f172a`/`#1e293b` dark), muted semantic status accents (`COMPLETED`, `RUNNING`, `WAITING_FOR_APPROVAL`, `FAILED`, `PAUSED`, `STOPPED`, `PENDING`).
- **Developer-Tool Density:** Monospace font stack for IDs (`TASK-XXX`, `runId`), logs, JSON payloads, prompts, and command strings; sans-serif stack for navigation and labels.
- **Accessibility:** Semantic landmarks (`nav`, `main`, `header`), `aria-current="page"`, keyboard-navigable tables/tabs/modals (`Escape` close, focus return), `aria-live="polite"` status and toast notifications, and SVG DAG fallback list/table view.

---

## 7. Related Documents

- [Phase 4 Frontend Implementation Plan](../03-implementation/PHASE-4-FRONTEND-IMPLEMENTATION-PLAN.md)
- [Dashboard Backend API & SSE Contract (DOC-207)](07-DASHBOARD-API-CONTRACT.md)
- [Dashboard OpenAPI Contract](../09-release/dashboard-openapi-contract.yaml)
- [Dashboard Server Runbook (DOC-802)](../08-operations/02-DASHBOARD-SERVER-RUNBOOK.md)
