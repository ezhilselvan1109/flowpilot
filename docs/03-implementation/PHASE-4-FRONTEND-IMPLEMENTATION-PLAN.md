# Phase 4: Web Dashboard Frontend Implementation Plan

**Document Type:** Staged Implementation Plan
**Target Branch:** `ui`
**Frontend Workspace:** `flowpilot-dashboard/`
**Reference Architecture:** [DOC-208 — Dashboard Frontend Architecture](../02-architecture/08-DASHBOARD-FRONTEND-ARCHITECTURE.md)

---

## Sequential Delivery Gates

Every sub-phase MUST pass its verification gate (typecheck, lint, unit/integration tests, and production build where applicable) before advancing to the next sub-phase. Backend Java source (`flowpilot-server` and the 7 core modules) remains frozen unless a confirmed integration defect receives explicit maintainer approval.

| Phase | Scope | Mandatory Verification Gate | Status |
| :--- | :--- | :--- | :--- |
| **4.0** | Repository, Git, OpenAPI, DTO, error format, and SSE contract inspection; `DOC-208` & staged plan | Clean Git audit on `ui`, `0` broken documentation links, complete backend contract audit | `COMPLETED` |
| **4.1** | React + TypeScript + Vite scaffold in `flowpilot-dashboard/`, React Router, ESLint, Prettier, Vitest/RTL setup, CSS tokens/light & dark themes, responsive `AppShell` (8-route sidebar, header, breadcrumbs, project selector, global search, theme switcher, connection badge) | `npm run lint`, `npm run typecheck`, `npm test`, `npm run build` pass cleanly | `COMPLETED` |
| **4.2** | Accessible reusable shared UI library (`Button`, `IconButton`, `Input`, `SearchInput`, `Select`, `Checkbox`, `Modal`, `ConfirmationDialog`, `Dropdown`, `Tabs`, `Badge`, `StatusBadge`, `Card`, `DataTable`, `Pagination`, `Breadcrumb`, `Tooltip`, `Toast`, `Skeleton`, `EmptyState`, `ErrorState`, `LoadingState`, `CodeBlock`, `LogViewer`, `Timeline`, `StatCard`) + interactive showcase/docs view + unit/a11y tests | Component & keyboard a11y Vitest suite + build pass | `COMPLETED` |
| **4.3** | Typed API DTOs & client (`apiClient`, all 7 domain service modules), in-memory bearer token auth (`AuthProvider`), error normalization (`400, 401, 403, 404, 405, 409, 413, 429, 500, 503`), `Settings` backend connection/auth/preferences UI | API unit & contract tests + build pass | `COMPLETED` |
| **4.4** | Read-only features wired to real backend APIs: `Overview`, `Projects` (list, detail, metadata, settings editor wired safely), `Tasks` (search `<= 200` chars, filters, detail/verification), `Workflows` (catalog, task graph summary), `Agents` (status, capabilities, redacted diagnostics) | Integration tests + lint + typecheck + build pass | `COMPLETED` |
| **4.5** | Execution monitoring & live SSE: `Executions` list/detail/timeline/duration, interactive SVG `TaskDagViewer` + fallback table, `LogViewer` with follow/filter, single shared `fetch()` + `ReadableStream` SSE (`Last-Event-ID`, `HEARTBEAT`, exponential backoff, dedup) | SSE parser/reconnect + execution monitoring tests + build pass | `COMPLETED` |
| **4.6** | Operator controls: `Start Execution` modal/form (`ownerId`, `executionMode`, `adapterId`, `workflowPath`, `fromTaskId`), `Pause`, `Cancel` confirmation, `Approval Queue` (`approve`/`reject` with operator note, strictly separate `Resume` action enforcing no auto-resume) | Control action tests verifying HITL lifecycle separation + build pass | `COMPLETED` |
| **4.7** | Final integration, Playwright E2E browser tests against real `flowpilot-server` JAR + isolated temporary workspace (startup, auth, navigation, project switch, execution lifecycle, HITL approval & explicit resume, pause/cancel, disconnect/expired token/SSE reconnect, light/dark themes, mobile/desktop responsive, console/a11y/bundle checks) + `DASHBOARD-FRONTEND-RUNBOOK.md` | Full Vitest suite, Playwright suite against live server, `npm run lint`, `npm run typecheck`, `npm run build`, `git diff --check` | `COMPLETED` |
| **4.8** | GitHub Actions CI/CD integration (`.github/workflows/dashboard-ci.yml`: frontend validation, `-Pdashboard` Java 21 Maven build, real-backend Playwright E2E with portable Java resolution, diagnostics artifacts, and `DOC-803` CI/CD runbook) | Local Maven `-Pdashboard clean package`, `npm ci`, lint, `tsc` app/node, Vitest, Vite build, Playwright E2E, `git diff --check`, and live GitHub Actions verification on `ui` (Run `#2`: `https://github.com/ezhilselvan1109/flowpilot/actions/runs/49474593600`, commit `18a4a098a8bf1fcfce5e4e89d6951156004f1729`) | `COMPLETED` |
