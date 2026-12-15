# FLOWPILOT Web Dashboard Frontend Runbook

**Document ID:** DOC-902  
**Version:** 1.0.0  
**Target Directory:** `flowpilot-dashboard/` (`React 18` + `TypeScript` + `Vite` + CSS Modules)  
**Backend Integration:** `flowpilot-server` (`/api/v1` REST + SSE, [DOC-207](../02-architecture/07-DASHBOARD-API-CONTRACT.md), [DOC-802](../08-operations/02-DASHBOARD-SERVER-RUNBOOK.md))

---

## 1. Prerequisites & Setup

- **Node.js:** `v22+` (`npm 11+`)
- **Backend JAR:** Java 21 + Apache Maven `3.9+` (`mvn -Pdashboard clean verify`)

Install frontend dependencies inside `flowpilot-dashboard/`:

```powershell
cd flowpilot-dashboard
npm install
```

---

## 2. Development & Production Commands

| Command | Purpose |
| :--- | :--- |
| `npm run dev` | Start Vite dev server on `http://127.0.0.1:5173` (with `/api` -> `http://127.0.0.1:8080` dev proxy) |
| `npm run lint` | Run ESLint across all TypeScript/TSX sources |
| `npm run typecheck` | Run strict `tsc --noEmit -p tsconfig.app.json` |
| `npm test` | Run Vitest + React Testing Library unit/integration suite |
| `npm run build` | Typecheck and build production bundle to `flowpilot-dashboard/dist/` |
| `npm run preview` | Serve production `dist/` bundle locally |
| `npm run test:e2e` | Run Playwright Chromium browser E2E suite against real `flowpilot-server` |

---

## 3. Starting Backend + Frontend Together

1. Build and start the Java REST + SSE backend (`flowpilot-server`):
   ```powershell
   mvn -Pdashboard clean verify
   java -jar flowpilot-server/target/flowpilot-server-0.1.0-SNAPSHOT.jar --config server.yaml
   ```
   Copy the one-time bearer token printed on stdout (or configured in `server.yaml`).
   Ensure your frontend origin (`http://127.0.0.1:5173` or preview origin) is included in `server.allowed_origins`.
2. Start the frontend dev server (or serve `dist/` behind a same-origin loopback reverse proxy):
   ```powershell
   cd flowpilot-dashboard
   npm run dev
   ```
3. Open `http://127.0.0.1:5173`, navigate to **Settings** (or use the inline session connect prompt), enter the backend URL (`http://127.0.0.1:8080/api/v1` or `/api/v1` when proxied) and session bearer token, and click **Connect Session**.

---

## 4. Authentication & Security Boundaries

- **Session-only in-memory tokens:** Bearer tokens live exclusively in React state memory for the open browser tab and are automatically cleared on reload, tab close, or **Clear Session Token** / `401`. Tokens never enter `localStorage`, `sessionStorage`, cookies, or URL query strings.
- **Role scoping:** `read_token` (`flowpilot:read`) allows all `GET` pages and SSE streaming; mutating settings, run controls, and approvals (`PUT` / `POST`) require `bearer_token` (`flowpilot:control`).
- **Safe styling & dependencies:** Built exclusively with plain CSS variables (`tokens.css`, `themes.css`, `global.css`) and CSS Modules (zero Tailwind, Bootstrap, or external UI component kits).

---

## 5. Architecture, SSE Streaming & Testing Details

- **Architecture specification:** [DOC-208 — Dashboard Frontend Architecture Specification](../02-architecture/08-DASHBOARD-FRONTEND-ARCHITECTURE.md)
- **Implementation plan:** [PHASE-4-FRONTEND-IMPLEMENTATION-PLAN.md](../03-implementation/PHASE-4-FRONTEND-IMPLEMENTATION-PLAN.md)
- **SSE client (`src/services/sse/eventStream.ts`):** Uses `fetch()` + `ReadableStream` with `Authorization: Bearer <token>`, ignores `: connected` comments, tracks `HEARTBEAT` timestamps for live status without flooding logs, sends `Last-Event-ID` on exponential-backoff reconnects, deduplicates events by `eventId`, and aborts cleanly on unmount or sign-out.
- **Explicit HITL approval lifecycle:** `POST /approvals/{approvalId}/approve` records `PRE_APPROVED` and unlocks an explicit **Resume Execution** modal in the UI. Dependent tasks never auto-resume until the operator separately confirms `POST /executions/{executionId}/resume`.

---

## 6. Known Limitations

- Reloading or opening a new browser tab intentionally requires re-entering the session bearer token (by design so secrets are never written to browser storage).
- Previewing built `dist/` (`vite preview` on port `4173`) connecting directly to `http://127.0.0.1:8080/api/v1` requires that origin (`http://127.0.0.1:4173`) to be listed in `server.allowed_origins` for mutating `PUT`/`POST` CORS requests.
- Browser E2E tests validate desktop & mobile Chromium locally against `MockAgentAdapter` on Windows; live `agy` CLI execution requires local `agy` authentication and Linux CI validation runs separately.
