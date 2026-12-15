# FLOWPILOT — Remaining Work Plan (Pre-v1.0.0)

**Document ID:** DOC-AUDIT-004  
**Audit Date:** 2026-12-15  
**Target Branch:** `ui` (`99bcb75c3372e4059f265856db44bd9069d1f1bc`)

Only explicitly confirmed outstanding work items required to reach a clean, reproducible `v1.0.0` release are listed below in dependency order.

---

## Dependency-Ordered Action Plan

### RW-01 — Repository Hygiene & `.gitignore` Hardening (Priority: `HIGH`)
- **Preconditions:** None (first step so test runs stop dirtying tracked files).
- **Required Changes:**
  - Add `**/.flowpilot/logs/`, `*.jsonl`, `*.jsonl.gz`, `*.db`, `*.sqlite*`, `__pycache__/`, and `*.pyc` to [.gitignore](../../.gitignore).
  - Untrack existing runtime logs/archives and compiled Python bytecode via `git rm --cached` on `.flowpilot/logs/...`, `flowpilot-cli/.flowpilot/logs/...`, `flowpilot-dashboard/.flowpilot/logs/flowpilot.jsonl`, and `python-bridge/flowpilot_sdk_bridge/__pycache__/*.pyc`.
- **Acceptance Criteria:** Running `mvn -B -ntp -Pdashboard clean verify` and `python -m py_compile` produces a clean `git status --short`.
- **Verification Commands:** `mvn -B -ntp -Pdashboard clean package`, `git status --short`, `git diff --check`.
- **Deliverables:** Updated `.gitignore` + clean Git index free of generated logs and `.pyc` files.

### RW-02 — Documentation & Metadata Synchronization (Priority: `MEDIUM`)
- **Preconditions:** None (can run alongside `RW-01`).
- **Required Changes:**
  - Resolve duplicate `DOC-902` Document ID between [RELEASE-v1.0.0-REPORT.md](../09-release/RELEASE-v1.0.0-REPORT.md) and [DASHBOARD-FRONTEND-RUNBOOK.md](../09-release/DASHBOARD-FRONTEND-RUNBOOK.md) (e.g., assign `DOC-903` to `DASHBOARD-FRONTEND-RUNBOOK.md`).
  - Update [README.md](../../README.md), [CHANGELOG.md](../../CHANGELOG.md), [02-DASHBOARD-SERVER-RUNBOOK.md](../08-operations/02-DASHBOARD-SERVER-RUNBOOK.md), and [05-TRACEABILITY-MATRIX.md](../01-requirements/05-TRACEABILITY-MATRIX.md) to reflect completed Phase 4 dashboard & Phase 4.8 CI/CD (`ui` branch).
  - Reconcile [TASK-044.md](../../tasks/phase-04/TASK-044.md) expected paths (`dev.flowpilot.engine.workflow.*` vs `dev.flowpilot.engine.approval.*`) or document package alignment.
- **Acceptance Criteria:** Zero stale Phase 4 status statements, unique Document IDs, and `0` broken relative Markdown links.
- **Verification Commands:** Markdown link audit script across all `.md` files + `git diff --check`.
- **Deliverables:** Synchronized documentation baseline across `README.md`, `CHANGELOG.md`, `docs/`, and `tasks/`.

### RW-03 — Security & Dependency Hardening (Priority: `HIGH`)
- **Preconditions:** `RW-01` recommended first.
- **Required Changes:**
  - Upgrade `react-router-dom` (to `7.18.7+` resolving `GHSA-wrjc-x8rr-h8h6`, `GHSA-337j-9hxr-rhxg`, `GHSA-7m2v-44vx-v55w`, `GHSA-x8j4-g9rr-8j87`) and update/triage vulnerable Vite/Vitest devDependencies in `flowpilot-dashboard/package.json` + `package-lock.json`, verifying zero breaking regressions in `AppShell`, router, Vitest, and Playwright E2E.
  - Enforce `Content-Type: application/json` in `SecurityFilter.requiresJsonBody(...)` for `POST` endpoints that accept JSON payloads cleanly without breaking empty-body `POST` operations.
  - Optionally add standalone `python-bridge` unit tests (`unittest` or `pytest`) verifying `BridgeWorker` NDJSON handling directly in Python.
- **Acceptance Criteria:** `npm audit --omit=dev` reports `0` high/critical vulnerabilities; all dashboard Vitest + Playwright E2E and `flowpilot-server` security tests pass.
- **Verification Commands:** From `flowpilot-dashboard/`: `npm ci`, `npm audit --omit=dev`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`, `npm run test:e2e`; from root: `mvn -B -ntp -Pdashboard clean package`.
- **Deliverables:** Updated `package.json` / `package-lock.json` and hardened `SecurityFilter` / tests.

### RW-04 — Quality Gate & Maintainer Policy Decisions (Priority: `HIGH`)
- **Preconditions:** Maintainer decision required.
- **Required Changes / Decisions:**
  - **Checkstyle / Spotless Gate:** Maintainer chooses either (a) explicit waiver for `v1.0.0` relying on `maven-enforcer-plugin` + `DOC-602`, OR (b) adding a project `checkstyle.xml` / Spotless formatting pass across all Java modules.
  - **Zero-Skipped Assertions Gate (`DOC-901`):** Confirm that `ci.yml` on `ubuntu-latest` executes the 7 OS-symlink tests with `0` skipped tests across all modules (satisfying Linux CI zero-skip gate), and document Windows privilege prerequisite if releasing with Windows unprivileged runner skips.
- **Acceptance Criteria:** Written maintainer decision recorded in release report / governance docs.
- **Verification Commands:** `mvn -B -ntp clean verify` on `ubuntu-latest` (`0` skipped tests) and Checkstyle/Enforcer check if enabled.
- **Deliverables:** Recorded quality-gate resolution in `docs/09-release/RELEASE-v1.0.0-REPORT.md`.

### RW-05 — Branch Integration (`ui` -> `dev`) & Dual-OS CI Verification (Priority: `CRITICAL`)
- **Preconditions:** `RW-01` through `RW-04` completed on `ui` (or reconciled onto `dev` per maintainer branch strategy).
- **Required Changes:**
  - Integrate verified changes (`PromptContextAssembler` cross-platform fix and dashboard/CI/hygiene updates) into `dev` cleanly when maintainer authorizes, triggering both `FLOWPILOT CI` (`ci.yml`: Ubuntu + Windows matrix + POSIX `bin/flowpilot` and Windows `bin\flowpilot.cmd` smoke tests) and `FLOWPILOT Dashboard CI` (`dashboard-ci.yml`).
- **Acceptance Criteria:** Both `FLOWPILOT CI` (`ubuntu-latest` and `windows-latest`, including `bin/flowpilot` native Linux smoke check) and `FLOWPILOT Dashboard CI` pass with conclusion `success` and `0` skipped/failed tests on Linux.
- **Verification Commands:** GitHub Actions run inspection confirming `success` across all jobs + downloadable Surefire confirmation.
- **Deliverables:** Passing CI evidence on target release commit.

### RW-06 — Version Bump, Release Report Update & `TASK-104` Sign-Off (Priority: `CRITICAL`)
- **Preconditions:** `RW-05` green and maintainer explicit approval.
- **Required Changes:**
  - Bump Maven POMs (`0.1.0-SNAPSHOT` -> `1.0.0`), `FlowpilotCli.VERSION` (`1.0.0`), `.flowpilot/project.yaml` (`1.0.0`), `flowpilot-dashboard/package.json` (`1.0.0` if version-aligned), and `CHANGELOG.md` (`[1.0.0] - <date>`).
  - Regenerate [RELEASE-v1.0.0-REPORT.md](../09-release/RELEASE-v1.0.0-REPORT.md) with fresh SHA-256 checksums, final CI run URLs, and maintainer sign-off.
  - Mark [TASK-104.md](../../tasks/phase-10/TASK-104.md) `COMPLETED` only after owner sign-off, then create signed `v1.0.0` tag to execute `.github/workflows/release.yml`.
- **Acceptance Criteria:** All 47 tasks `COMPLETED`, `release.yml` succeeds, archives and `SHA256SUMS.txt` verified.
- **Verification Commands:** `mvn -B -ntp -Pdashboard clean verify`, `sha256sum -c SHA256SUMS.txt`, tag release run verification.
- **Deliverables:** Verified `v1.0.0` GitHub Release artifacts.
