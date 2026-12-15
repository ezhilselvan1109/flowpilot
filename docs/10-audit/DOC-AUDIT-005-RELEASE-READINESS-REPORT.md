# FLOWPILOT — v1.0.0 Release Readiness Report (Branch `ui` Audit)

**Document ID:** DOC-AUDIT-005  
**Audit Date:** 2026-12-15  
**Target Branch:** `ui` (`99bcb75c3372e4059f265856db44bd9069d1f1bc`)  
**Release Readiness Decision:** `NOT_READY`

---

## 1. Release Gate Checklist (`DOC-901`, `DOC-902`, `TASK-101`–`TASK-104`)

| Gate | Requirement Source | Status | Evidence & Notes |
| :--- | :--- | :--- | :--- |
| **G1: Default 8-Module Build (`mvn clean verify`)** | `DOC-901` §3, `TASK-104` | **CONDITIONAL PASS (Local)** / **FAIL (Remote `dev` Linux)** | Local Windows `mvn -B -ntp clean verify` exited `0` (`BUILD SUCCESS`, `02:22 min`, `0` failures/errors, `6` unprivileged-Windows symlink skips). Remote `FLOWPILOT CI` (`ci.yml`) on `dev` `94d21c5` failed on `ubuntu-latest` (pre-`PromptContextAssembler` fix) and does not run on `ui`. |
| **G2: Dashboard Backend & Frontend (`-Pdashboard`, Vite, Playwright E2E)** | Phase 3/4, `dashboard-ci.yml` | **PASS** | Local `mvn -B -ntp -Pdashboard clean package` (`BUILD SUCCESS`, `02:51 min`, `250` tests across `50` suites: `243` passed, `0` failures/errors, `7` Win symlink skips); `npm ci`, ESLint, `tsc` app/node, `vite build`, Vitest (`8` suites/`24` tests), and Playwright E2E (`1/1`) all passed locally and in `FLOWPILOT Dashboard CI` Run `#3` (`49476535446`). |
| **G3: Zero Skipped Assertions** | `DOC-901` §3, `TASK-104` #19 | **FAILED / UNVERIFIED** | `7` symlink tests skip via `Assumptions` on unprivileged Windows (`6` core + `1` `flowpilot-server`); remote Ubuntu stdout counts could not be downloaded unauthenticated (`403 Forbidden`). |
| **G4: Checkstyle / Spotless Checks** | `TASK-104` #20, `DOC-902` §8 | **FAILED / OWNER DECISION PENDING** | `maven-checkstyle-plugin` `3.6.0` is defined only in parent `<pluginManagement>` with no `<execution>` and no `checkstyle.xml`; no Spotless plugin exists. |
| **G5: Shaded JAR & OS Launchers** | `TASK-101`, `DOC-901` §2 | **PARTIAL PASS** | `flowpilot-cli-0.1.0-SNAPSHOT.jar` & `flowpilot-server-0.1.0-SNAPSHOT.jar` built cleanly; `bin\flowpilot.cmd --version` and `validate --workspace .` passed locally. Native Linux `bin/flowpilot` execution remains skipped in latest `ci.yml` run (`49335711078`). |
| **G6: Security & Dependency Vulnerabilities** | Phase 8, `TASK-104` #41 | **CONDITIONAL / REMEDIATION NEEDED** | Backend path/symlink containment, `CommandPolicy`, SQL parameterization, `SecretRedactor`, loopback `SecurityFilter`, and in-memory UI token handling verified; however `npm audit --omit=dev` flags 2 `react-router` advisories (`1` high, `1` moderate; `8` total including dev deps). |
| **G7: Task Completion (`TASK-001`–`TASK-104`)** | `DOC-901` §3 | **FAILED (Incomplete)** | `45` `VERIFIED_COMPLETE`, `1` `STATUS_MISMATCH` (`TASK-044` package doc drift), `1` `PENDING` (`TASK-104`). |
| **G8: Version Alignment & Documentation Sync** | `DOC-901` §3, `TASK-104` #21 | **FAILED** | POMs and `FlowpilotCli.VERSION` remain `0.1.0-SNAPSHOT`; `.flowpilot/project.yaml` is `0.2.0`; `CHANGELOG.md` and `README.md` are `0.3.0-dev` and omit Phase 4 dashboard changes on `ui`; `DOC-902` ID is duplicated. |
| **G9: Git & Repository Hygiene** | Release hygiene | **FAILED** | Runtime `.jsonl` / `.jsonl.gz` logs and `__pycache__/*.pyc` are tracked in Git and missing from `.gitignore`. |
| **G10: Release Workflow, Checksums & Human Sign-Off** | `TASK-102`, `TASK-104`, `release.yml` | **PENDING (MANUAL)** | `.github/workflows/release.yml` has never executed (`0` `v*.*.*` tags); `TASK-104` explicitly remains `PENDING` awaiting manual `v1.0.0` approval. |

---

## 2. Passed, Failed, and Unverified Summary

- **Passed Requirements:** Core 8-module architecture & offline tests on Windows, SQLite WAL & crash recovery, Kahn DAG & symlink security containment, cross-platform `PromptContextAssembler` fix, `flowpilot-server` REST/SSE & OpenAPI tests, React dashboard unit/lint/build/E2E tests, and `FLOWPILOT Dashboard CI` Ubuntu Run `#3` (`49476535446`).
- **Failed Requirements:** Zero-skip gate on local Windows (`7` skipped symlink tests), Checkstyle/Spotless execution binding, version bump to `1.0.0`, `README`/`CHANGELOG`/`DOC-902` sync, `react-router` production `npm audit`, tracked runtime-log/bytecode hygiene, and `TASK-104` completion.
- **Unverified Requirements:** Native Ubuntu `bin/flowpilot` CLI launcher smoke check in `ci.yml`, `FLOWPILOT CI` (`ci.yml`) on `ui` / after `PromptContextAssembler` fix, raw remote CI Surefire stdout counts (`403 Forbidden`), and live `release.yml` tag execution (`SHA256SUMS.txt` & release archive generation).

---

## 3. Manual Approval Requirements (`TASK-104`)

Before marking `TASK-104` `COMPLETED` or tagging `v1.0.0`, the maintainer must explicitly:
1. Decide whether to waive Checkstyle/Spotless (`maven-enforcer-plugin` + `DOC-602`) or enforce a custom `checkstyle.xml` / Spotless pass (`RW-04`).
2. Approve runtime-log/bytecode cleanup (`RW-01`), `react-router` upgrade (`RW-03`), documentation alignment (`RW-02`), and `ui` -> `dev` integration (`RW-05`).
3. Authorize bumping all version fields to `1.0.0`, updating `CHANGELOG.md` and `RELEASE-v1.0.0-REPORT.md`, and creating a signed `v1.0.0` Git tag (`RW-06`).

---

## 4. Final Recommendation

**Decision: `NOT_READY`.** Keep `TASK-104` `PENDING`, preserve `dev` and `main` untouched, and execute [DOC-AUDIT-004](DOC-AUDIT-004-REMAINING-WORK-PLAN.md) (`RW-01` -> `RW-06`) sequentially with maintainer approval before tagging `v1.0.0`.
