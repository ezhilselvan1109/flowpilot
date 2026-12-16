# Changelog

**Document ID:** DOC-006  
**Version:** 1.0.1

All notable changes to FLOWPILOT are recorded here. `v1.0.0` was published via SSH-signed tag on `main` (`7c2d4a032cd14b38ea935215b075c41673a09902`, Release ID `483202888`, verified via `RW-11`), and `v1.0.1` delivers a Windows CLI prompt-staging bugfix.

## [1.0.1] - 2026-12-16

### Fixed
- **`AntigravityCliAdapter` Windows prompt staging (`flowpilot-adapters`):** Staged prompts containing embedded double quotes (`"`), `\n`, or `\r` into `.flowpilot/tmp-prompts/prompt-*.md` on Windows even when shorter than `maxInlinePromptChars` (`8,192`), preventing Windows `ProcessBuilder` unescaped quote corruption and multiline argument splitting (`AntigravityCliAdapterTest.stagesShortQuotedAndMultilinePromptsIntoTempFileOnWindows`).
- Aligned project metadata (`pom.xml` + `8` submodules, `FlowpilotCli.VERSION`, `.flowpilot/project.yaml`, `flowpilot-dashboard/package.json` + lockfile, `README.md`, `CHANGELOG.md`, and dashboard runbooks) to `1.0.1`.

## [1.0.0] - 2026-12-15

### Added
- **Phase 01 Core & CLI Skeleton (`flowpilot-domain`, `flowpilot-cli`):**
  - Multi-module Maven architecture targeting Java 21 LTS (`TASK-011`).
  - Immutable domain records, sealed `AgentOutcome`, domain exception hierarchy, and SPI contracts (`TASK-012`, `TASK-013`).
  - `SecretRedactor` credential masking and structured Logback JSONL configuration with `runId` / `taskId` MDC correlation (`TASK-014`).
  - Picocli `FlowpilotCli` entrypoint and standardized `ExitCode` constants `0..3` (`TASK-015`).
- **Phase 02 SQLite WAL Persistence (`flowpilot-persistence`):**
  - `SqliteConnectionManager`, `TransactionManager`, and `MigrationRunner` with `V001__initial_schema.sql` covering `schema_migrations`, `workflow_runs`, `task_executions`, `execution_attempts`, `verification_reports`, `approval_records`, and `audit_events` (`TASK-021`).
  - `SqliteRunRepository`, `SqliteTaskExecutionRepository`, `SqliteAuditEventRepository`, `ExecutionStateManager` (`TaskStateMachineValidator`), and `LeaseAndIdempotencyService` (`TASK-022`–`TASK-024`).
- **Phase 03 Workspace, Documents & Task DAG (`flowpilot-workspace`):**
  - `ProjectConfig` and `ProjectManager` with YAML loading, drive-relative rejection, and segment-by-segment symlink containment hardening (`TASK-031`).
  - `DocumentManager` UTF-8 loader and SHA-256 catalog (`TASK-032`).
  - `TaskParser` strict YAML frontmatter/Markdown parser (`TASK-033`) and `TaskManager` / `TaskGraph` deterministic Kahn topological DAG validator (`TASK-034`).
- **Phase 04 Workflow Engine (`flowpilot-engine`):**
  - `WorkflowParser` and `WorkflowValidator` (`TASK-041`), `DefaultWorkflowEngine` sequential execution loop (`TASK-042`), conditional skip/retry transitions and `TaskTimeoutExecutor` (`TASK-043`), `ApprovalManager` supporting `MANUAL` / `AUTOMATIC` / `HYBRID` modes (`TASK-044`), and `CheckpointRecoveryService` pause/resume/stop recovery (`TASK-045`).
- **Phase 05 Prompt Engine, Routing & Simulation (`flowpilot-prompt`, `flowpilot-engine`, `flowpilot-adapters`):**
  - `PromptTemplateEngine`, `PromptContextAssembler` with retry failure injection, `TokenBudgeter`, and deterministic LF-normalized SHA-256 `DefaultPromptEngine` (`TASK-051`–`TASK-053`).
  - `DefaultAgentRouter` capability and experimental gating (`TASK-054`), `MockAgentAdapter`, and full engine simulation tests (`TASK-055`).
- **Phase 06 Agent Integration (`flowpilot-adapters`, `python-bridge`):**
  - Runtime verification spike against `agy.exe 1.5.30` and captured NDJSON fixture (`TASK-061`), plus production `AntigravityCliAdapter` and `StreamJsonParser` (`TASK-062`).
  - Optional `PythonSdkBridgeAdapter` and `python-bridge/flowpilot_sdk_bridge/` stdin/stdout NDJSON IPC worker (`TASK-063`, `ADR-011` `ACCEPTED` for IPC v1).
  - Empirical `Antigravity IDE 1.107.0` CLI spike (`DOC-403`) and guarded fail-fast experimental `AntigravityIdeUiAdapter` (`experimental = true`, `TASK-064`).
- **Phase 07 Independent Verification & Intervention Recovery (`flowpilot-engine`):**
  - `FileExistsVerifier` and boundary containment verifier (`TASK-071`), `CommandVerifier` and `DefaultVerificationEngine` (`TASK-072`), `RetryAndRecoveryEngine` capped backoff (`TASK-073`), and `InterventionCoordinator` remediation flow (`TASK-074`).
- **Phase 08 CLI Subcommands, Security Hardening & Reporting (`flowpilot-cli`, `flowpilot-engine`):**
  - `init`, `validate`, `plan`, `status`, `run`, `approve`, `pause`, `resume`, `stop`, and `verify` commands (`TASK-081`, `TASK-082`).
  - `SecurityPolicyEnforcer` prefix allowlist, denylist, and zero-shell execution checks (`TASK-083`).
  - `ReportGenerator` and `flowpilot report` Markdown/JSON export (`TASK-084`).
- **Phase 09 Contract Suite, Reliability E2E & Benchmarks (`flowpilot-adapters`, `flowpilot-cli`, `flowpilot-workspace`, `flowpilot-prompt`):**
  - Reusable `AgentAdapterContractTest` behavioral contract suite covering `MockAgentAdapter`, `AntigravityCliAdapter` (stub), `PythonSdkBridgeAdapter` (`--mock` worker), and experimental gating of `AntigravityIdeUiAdapter` (`TASK-091`).
  - Child-JVM crash recovery, `--force-claim` lease fencing, SQLite `idempotency_key` deduplication, `PRAGMA integrity_check`, and `MANUAL`/`AUTOMATIC`/`HYBRID` E2E tests (`TASK-092`).
  - 500-task and 2000-task `TaskGraph` / `TaskParser` benchmarks (`NFR-011` `< 200 ms` satisfied) and `TokenBudgeter` large-payload trimming benchmark (`TASK-093`).
- **Phase 10 Packaging, CI/CD & Future Dashboard Contract (`flowpilot-cli`, `flowpilot-engine`, `bin/`, `.github/workflows/`, `docs/09-release/`):**
  - Configured `maven-shade-plugin` (`3.6.0`) on `flowpilot-cli` (`Main-Class: dev.flowpilot.cli.FlowpilotCli`) and added OS launcher wrappers `bin/flowpilot` (POSIX LF) and `bin/flowpilot.cmd` (Windows) (`TASK-101`).
  - Added SHA-pinned GitHub Actions CI (`.github/workflows/ci.yml` for `ubuntu-latest` and `windows-latest` with Java 21) and release tag automation (`.github/workflows/release.yml` for `v*.*.*` packaging and `SHA256SUMS.txt`) (`TASK-102`).
  - Added UI-agnostic `WorkflowDashboardFacade` with immutable Jackson-serializable DTOs (`WorkflowDashboardFacadeTest`) and OpenAPI 3.1 contract stub `docs/09-release/dashboard-openapi-contract.yaml` (`TASK-103`, `ADR-012`).
- **Web Dashboard & CI Extension (`ui` branch — `flowpilot-server`, `flowpilot-dashboard`, `.github/workflows/dashboard-ci.yml`):**
  - Implemented Phase 3 embedded JDK `HttpServer` + virtual-thread REST & SSE backend (`flowpilot-server`, activated via `-Pdashboard`, `DOC-207`, `DOC-802`).
  - Implemented Phase 4 React 18 + TypeScript + Vite Web Dashboard (`flowpilot-dashboard/`, `DOC-208`, `DOC-903`) with in-memory bearer auth, authenticated SSE streaming, SVG task DAG, explicit HITL approval vs resume separation, Vitest unit/integration tests, and real-backend Playwright E2E coverage.
  - Added `.github/workflows/dashboard-ci.yml` (`DOC-803`) validating frontend lint/typecheck/unit/build, Maven `-Pdashboard` build (including a zero-skip Linux Surefire XML check across all `7` OS-symlink security tests), and Chromium Playwright E2E on `ui` and PRs to `dev`/`main`.
- **Governance & Release Quality Policy (`RW-04`, `2026-12-15`):**
  - Recorded maintainer approval waiving automated Checkstyle/Spotless enforcement for `v1.0.0` (`maven-enforcer-plugin` `3.5.0`, compilation, unit/integration/E2E/security suites, and CI remain mandatory) and accepting the `7` OS-conditional Windows `Assumptions` skips with Linux CI symlink verification (`DOC-701`, `DOC-902`).
- **Branch Integration & Dual-OS CI (`RW-05`, `2026-12-15`):**
  - Integrated `origin/ui` (`3374373`) cleanly into `dev` via `--no-ff` merge (`517a1a7`, zero conflicts) and verified `FLOWPILOT CI` Run `#6` (`49517883221`) passed across both `ubuntu-latest` (including native POSIX `bin/flowpilot` smoke checks) and `windows-latest`.
- **Version Alignment & Release Preparation (`RW-06`, `2026-12-15`):**
  - Aligned parent/module POMs (`pom.xml` + `8` modules), `FlowpilotCli.VERSION` (`"flowpilot 1.0.0"`), `.flowpilot/project.yaml` (`1.0.0`), `flowpilot-dashboard/package.json` + `package-lock.json` (`1.0.0`), `README.md`, `CHANGELOG.md`, and runbooks for the `1.0.0` release candidate.
- **Verification Sign-Off (`TASK-104`, `2026-12-15`):**
  - Recorded maintainer verification sign-off (`APPROVED` `2026-12-15` in `tasks/phase-10/TASK-104.md`, commit `189f52e`) and passed `FLOWPILOT CI` Run `#9` (`49526542596`) and Run `#10` (`49529796392`) on both `ubuntu-latest` and `windows-latest`.
- **Main Integration, Signed Tag & GitHub Release Publication (`RW-08` – `RW-12`, `2026-12-15`):**
  - Integrated `dev` (`716192a`) into `main` via `--no-ff` merge (`7c2d4a032cd14b38ea935215b075c41673a09902`) and passed `FLOWPILOT CI` Run `#11` (`49533449216`) on both `ubuntu-latest` and `windows-latest`.
  - Created and pushed SSH-signed annotated tag `v1.0.0` (`2d17026c064ce5793e06f8da189d1ae94570674f`, fingerprint `SHA256:P8z5MlDiHQ/bMejHm3gnBWglUAdmpCXTWmj5jDnJ75w`, GitHub Signing Key `1430308`, GitHub signature status `verified: True`).
  - Executed `FLOWPILOT Release` Run `#1` (`49541383847`) publishing public GitHub Release `v1.0.0` (`483202888`, `https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0`) with `flowpilot-cli-1.0.0.jar`, `flowpilot-v1.0.0.tar.gz`, `flowpilot-v1.0.0.zip`, `flowpilot-skills-v1.0.0.tar.gz`, `flowpilot-skills-v1.0.0.zip`, and `SHA256SUMS.txt`.
  - Independently downloaded and verified all `6` published assets against `SHA256SUMS.txt`, extracted CLI/skills bundles, and smoke-tested CLI `--version`, `--help`, `init`, and `validate` (`RW-11`), documented in `DOC-902` and `DOC-904`.

### Fixed
- Cleared residual `HYBRID` conditional approval predicates in `CliEngineContext` when `--mode AUTOMATIC` or `--mode MANUAL` is explicitly specified, and preserved persisted run execution mode on `flowpilot resume` when `--workflow` is omitted.
- Hardened `SecurityFilter` to enforce `Content-Type: application/json` (`400 INVALID_CONTENT_TYPE`) on JSON-body `POST` routes (`/executions`, `/executions/{id}/resume`, `/approvals/{id}/approve`, `/approvals/{id}/reject`) while keeping empty-body `/pause` and `/cancel` routes exempt (`SecurityFilterTest`), upgraded `flowpilot-dashboard` dependencies (`react-router-dom` `^7.18.7`, `vite` `^8.4.3`, `vitest` `^5.1.2`, `@vitejs/plugin-react` `^5.2.0`) to resolve all `npm audit` findings, and added standalone `python-bridge/tests/test_worker.py` `unittest` coverage.

### Limitations and Non-Production Items
- `AntigravityCliAdapter` and `PythonSdkBridgeAdapter` offline tests use stub scripts/captured NDJSON fixtures and `worker.py --mock`; live AI calls require installed authenticated `agy` or the optional `google-antigravity` Python package and credentials.
- `AntigravityIdeUiAdapter` is an experimental fail-fast prototype (`experimental = true`) disabled by default; Antigravity IDE `1.107.0` provides no verified programmatic UI turn-completion or cancellation IPC API.
- `TASK-094` manual documentation review (`APPROVED` and `COMPLETED` on `2026-12-14`) and `TASK-104` verification sign-off (`APPROVED` and `COMPLETED` on `2026-12-15`, `189f52e`) remain preserved unchanged; `v1.0.0` is published via `.github/workflows/release.yml` Run `#1` (`49541383847`).
- **Excluded distribution components:** `.github/workflows/release.yml` publishes CLI shaded JAR, CLI OS archives, Agent Skills archives, and `SHA256SUMS.txt` only. Maven library JARs (`flowpilot-domain`, `flowpilot-engine`), `flowpilot-server-1.0.0.jar`, `flowpilot-dashboard` frontend `dist/`, and PyPI `python-bridge` are excluded from automated release publication and remain source-built.
- **Reproducible build timestamps:** `pom.xml` does not define `<project.build.outputTimestamp>`, so independent clean local Maven rebuilds produce different shaded JAR SHA-256 digests than `SHA256SUMS.txt` generated on the GitHub Actions release runner.

## [0.2.0] - 2026-12-13

### Changed
- Established English as the mandatory language for all human-readable repository content.
- Updated the project entry point and contributor governance to enforce the English-only policy.
- Updated project configuration metadata to declare English as the primary documentation language.

### Preserved
- Existing project requirements, architecture decisions, task identifiers, workflow identifiers, YAML schema keys, Java package names, and task dependency relationships.

## [0.1.0-phase00] - 2026-12-13

### Added
- Phase 00 project governance and documentation foundation, requirements, ADRs, workflows, Agent Skills, and 47 phase-wise task definitions.
