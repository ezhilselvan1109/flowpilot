# FLOWPILOT — Technical Quality, Security, DevOps & Hygiene Report

**Document ID:** DOC-AUDIT-003  
**Audit Date:** 2026-12-15  
**Target Branch:** `ui` (`99bcb75c3372e4059f265856db44bd9069d1f1bc`)

---

## 1. Java Backend Module Audit (8 Modules + `python-bridge`)

| Module | Main / Test Java Files | Latest Local Test Result | Audit Assessment |
| :--- | :---: | :--- | :--- |
| `flowpilot-domain` | `34 / 4` | `60/60` passed | Immutable records, sealed `AgentOutcome`, clean SPIs (`AgentAdapter`, `Verifier`, repositories), comprehensive `SecretRedactor`. |
| `flowpilot-persistence` | `10 / 4` | `19/19` passed | SQLite WAL, foreign keys, `V001__initial_schema.sql`, parameterized `PreparedStatement` queries (`createStatement()` limited to PRAGMA/static migration DDL), lease fencing & attempt idempotency key enforcement. |
| `flowpilot-workspace` | `7 / 5` | `30` run (`26` passed, `4` OS-symlink skips) | Fail-closed segment-by-segment symlink containment (`ProjectConfig`), UTF-8 SHA-256 `DocumentManager`, YAML frontmatter `TaskParser`, deterministic Kahn DAG (`TaskGraph`). |
| `flowpilot-prompt` | `8 / 4` | `13/13` passed | Deterministic LF-normalized SHA-256 `DefaultPromptEngine`, `P3->P2->P1` `TokenBudgeter`, cross-platform `PromptContextAssembler.normalizeWorkspaceRootPath`. |
| `flowpilot-engine` | `54 / 12` | `55` run (`53` passed, `2` OS-symlink skips) | Full sequential DAG loop, conditional transitions, bounded timeouts, `ApprovalManager` (`MANUAL`/`AUTOMATIC`/`HYBRID`/`RESPECT_TASK_EXECUTION_MODE`), `CheckpointRecoveryService`, `SecurityPolicyEnforcer`, `FileExistsVerifier`, `CommandVerifier` (`CommandPolicy`), `WorkflowDashboardFacade`. Note: approval classes reside in `dev.flowpilot.engine.workflow` rather than `dev.flowpilot.engine.approval`. |
| `flowpilot-adapters` | `5 / 6` | `36/36` passed | `MockAgentAdapter` works offline; `AntigravityCliAdapter` wraps `ProcessBuilder` safely without shell; `PythonSdkBridgeAdapter` communicates over stdin/stdout NDJSON with `python-bridge/flowpilot_sdk_bridge/worker.py` (`py_compile` exit `0`, no standalone pytest suite); `AntigravityIdeUiAdapter` is a guarded fail-fast prototype (`experimental = true`). |
| `flowpilot-cli` | `18 / 7` | `26/26` passed | Thin Picocli commands (`init`, `validate`, `plan`, `status`, `run`, `approve`, `pause`, `resume`, `stop`, `verify`, `report`), standardized `ExitCode` `0..3`, shaded JAR `18.97 MB`, `bin/flowpilot` (`100755`) & `bin/flowpilot.cmd` verified. |
| `flowpilot-server` (`-Pdashboard`) | `10 / 4` | `11` run (`10` passed, `1` OS-symlink skip) | Embedded JDK `HttpServer` + Java 21 virtual threads, loopback `127.0.0.1:8080`, `MessageDigest.isEqual` bearer auth, query-token rejection, Origin allowlist, SSE `ExecutionEventHub`, strict separation of `PRE_APPROVED` vs explicit `/resume`, OpenAPI contract tests. |

---

## 2. React Dashboard Audit (`flowpilot-dashboard/`)

- **Architecture & Dependencies:** React `18.3.1`, TypeScript strict (`tsconfig.app.json` + `tsconfig.node.json`), Vite `6.0.3`, React Router `6.28.0`, CSS Modules + plain CSS variables (`tokens.css`, `themes.css`, `global.css`), Lucide icons. Zero Tailwind CSS, Bootstrap, MUI, Ant Design, Chakra UI, or `dangerouslySetInnerHTML`/`eval` calls exist.
- **UI & Operator Lifecycle:** All 8 routes (`/overview`, `/projects`, `/tasks`, `/workflows`, `/executions`, `/approvals`, `/agents`, `/settings`) implement `LoadingState`, `EmptyState`, and `ErrorState`. Approvals (`POST /approvals/{id}/approve`) strictly record `PRE_APPROVED` without triggering execution; operators must explicitly invoke `Resume Execution` (`POST /executions/{id}/resume`). Zero duplicate workflow engine logic in React.
- **Auth & SSE:** Bearer tokens reside solely in React `SessionProvider` memory (`useState`), never written to `localStorage`, `sessionStorage`, cookies, or URL query strings. `AuthenticatedSseClient` streams `/api/v1/events` via `fetch()` + `ReadableStream` with `Authorization: Bearer <token>`, `Last-Event-ID`, `HEARTBEAT` tracking, deduplication, and backoff reconnect.
- **Local Verification Results (`flowpilot-dashboard/`):**
  - `npm ci`: PASS (300 packages)
  - `npm run lint` (`eslint .`): PASS (`0` errors)
  - `npm run typecheck` (`tsc --noEmit -p tsconfig.app.json`) & `npx tsc --noEmit -p tsconfig.node.json`: PASS (`0` errors)
  - `npm run build`: PASS (`6.71s`, `dist/index.html` `0.45 kB`, CSS `24.23 kB`, JS `273.66 kB`)
  - `npm test`: PASS (`8` suites, `24/24` tests, `11.61s`)
  - `npm run test:e2e`: PASS (`1/1` Playwright Chromium test against real `flowpilot-server-0.1.0-SNAPSHOT.jar` in `14.5s` test / `27.3s` total)

---

## 3. Security Audit Findings

| Severity | Finding | Affected File(s) & Evidence | Impact & Recommended Remediation |
| :--- | :--- | :--- | :--- |
| **HIGH** | Production dependency advisory in `react-router` / `react-router-dom` | [package.json](../../flowpilot-dashboard/package.json) (`^6.28.0`); `npm audit --omit=dev` flags `1` high + `1` moderate (`react-router 6.0.0 - 7.18.2`: open redirect via backslash/tab, SSR `deserializeErrors` constructor injection, ReDoS). Full `npm audit` flags `8` vulnerabilities total (`4` moderate, `2` high, `2` critical including dev tools `vitest`, `vite`, `esbuild`, `tinypool`). | Although client SPA routing avoids SSR hydration (`deserializeErrors`) and binds to local operator flows, upgrading `react-router-dom` (`7.18.7+`) and dev tooling (`vite`/`vitest`) eliminates known CVEs. |
| **LOW** | `SecurityFilter.requiresJsonBody` enforces `Content-Type: application/json` only on `PUT` | [SecurityFilter.java](../../flowpilot-server/src/main/java/dev/flowpilot/server/security/SecurityFilter.java#L163-L165) (`return "PUT".equalsIgnoreCase(method);`) | Browser CSRF via simple `<form>` is still prevented because `Authorization: Bearer` + CORS preflight + `Origin` checks block unauthenticated requests; however, enforcing `Content-Type: application/json` when a JSON body is supplied on `POST` endpoints hardens defense-in-depth. |
| **INFO** | 7 OS-symlink security tests skipped via `Assumptions` on unprivileged Windows | `ProjectManagerTest`, `DocumentManagerTest`, `TaskParserTest`, `TaskGraphTest`, `SecurityPolicyEnforcerTest`, `FileExistsVerifierTest`, `ServerConfigAndRegistryTest` | Symlink escape defenses are tested via `SymlinkOps` simulation on Windows and real OS symlinks on Linux; execute full Maven `ci.yml` on `ubuntu-latest` to confirm `0` skips. |
| **PASSED** | Secret redaction, command allowlist/denylist, SQL parameterization, path containment, token storage | `SecretRedactor`, `CommandPolicy`, `CommandVerifier`, `ProjectConfig`, `Sqlite*Repository`, `SessionProvider` | Zero shell invocation (`ProcessBuilder` token lists), parameterized SQL across all repositories, RAM-only UI bearer tokens, `X-Content-Type-Options: nosniff` / `no-store` / `DENY`. |

---

## 4. DevOps & CI/CD Audit

| Workflow | Trigger | Latest Verified Run | Status & Gaps |
| :--- | :--- | :--- | :--- |
| `FLOWPILOT Dashboard CI` ([dashboard-ci.yml](../../.github/workflows/dashboard-ci.yml)) | `push` (`ui`), `pull_request` (`dev`, `main`), `workflow_dispatch` | Run `#3` (`49476535446`, commit `99bcb75`) — **SUCCESS** across `Frontend Validation`, `Backend Dashboard Build`, `Playwright E2E` | Passes cleanly on `ubuntu-latest`; raw remote stdout logs are `403` unauthenticated (`gh` absent / Chrome remote debugging unavailable), so remote per-test stdout counts were not directly inspected. |
| `FLOWPILOT CI` ([ci.yml](../../.github/workflows/ci.yml)) | `push` (`dev`, `main`), `pull_request` (`dev`, `main`), `workflow_dispatch` | Run `#5` (`49335711078`, commit `94d21c5` on `dev`) — **FAILURE** (`ubuntu-latest` failed Step 5 before `ui`'s `PromptContextAssembler` fix; `windows-latest` **SUCCESS**) | Does **not** trigger on `ui`; `windows-latest` + native Linux `bin/flowpilot` launcher smoke tests have not been executed on the `ui` commit chain. |
| `FLOWPILOT Release` ([release.yml](../../.github/workflows/release.yml)) | `push` tags `v*.*.*` | Never triggered (`0` tags in repository) | Packaging, `SHA256SUMS.txt`, and `v1.0.0` release publishing unverified in a live tag run. |

---

## 5. Git & Repository Hygiene Audit

- **Tracked Runtime Logs & Archives:** Git currently tracks `.flowpilot/logs/flowpilot.jsonl`, `.flowpilot/logs/archive/flowpilot.2026-12-14.0.jsonl.gz` (from `0fbe94d`), `flowpilot-cli/.flowpilot/logs/flowpilot.jsonl`, `flowpilot-cli/.flowpilot/logs/archive/flowpilot.2026-12-14.0.jsonl.gz`, and `flowpilot-dashboard/.flowpilot/logs/flowpilot.jsonl`. Running Maven tests appends entries to `flowpilot-cli/.flowpilot/logs/flowpilot.jsonl`.
- **Tracked Python Bytecode:** `python-bridge/flowpilot_sdk_bridge/__pycache__/__init__.cpython-312.pyc` and `worker.cpython-312.pyc` are tracked in Git; running Java bridge tests or `py_compile` immediately leaves dirty `.pyc` diffs.
- **`.gitignore` Gaps:** [.gitignore](../../.gitignore) covers Maven `target/`, `*.class`, Node `node_modules/`, `dist/`, `.vite/`, `playwright-report/`, `test-results/`, and `*.log`, **but omits** `**/.flowpilot/logs/`, `*.jsonl`, `*.jsonl.gz`, `*.db`, `*.sqlite*`, `__pycache__/`, and `*.pyc`.
- **Safe Cleanup Proposal (Non-Destructive):** Update `.gitignore` with log/DB/Python bytecode exclusions, then run `git rm --cached` (never deleting working files silently without review or altering Git history) on the tracked `.jsonl`, `.jsonl.gz`, and `.pyc` files in an explicit hygiene commit.
