# FLOWPILOT v1.0.0 — Final Project Closure Report

- **Document ID:** DOC-904
- **Version:** 1.0.0
- **Release Tag:** [`v1.0.0`](https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0)
- **Target Release Commit (`main`):** `7c2d4a032cd14b38ea935215b075c41673a09902`
- **Final Project Status:** `RELEASED WITH DOCUMENTED LIMITATIONS`
- **Closure Date:** `2026-12-15`

---

## 1. Project Overview

FLOWPILOT (*Sequential AI Task Orchestration Framework*) is a reusable Java 21 LTS and Apache Maven multi-module framework that coordinates software engineering workflows using declarative project configuration, YAML workflows, Markdown/YAML-frontmatter task specifications, deterministic prompt generation, pluggable AI agent adapters, SQLite WAL crash recovery, and independent post-execution verification.

## 2. Problem Statement

Manual prompting across multi-step software projects breaks context continuity, skips dependency ordering, lacks independent completion verification, and leaves no durable execution audit trail. FLOWPILOT replaces ad-hoc prompting with a deterministic, dependency-aware orchestration loop where no task reaches `COMPLETED` solely on an agent's self-reported success.

## 3. Requirements Summary

- **Functional Requirements (`DOC-101`):** `FR-001` through `FR-026` covering workspace scaffolding (`init`), document SHA-256 cataloging, task frontmatter parsing and DAG validation, sequential execution across `MANUAL` / `AUTOMATIC` / `HYBRID` modes, human approvals, pause/resume/stop recovery, idempotency leases, deterministic token-budgeted prompts, `AgentAdapter` routing (`AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, experimental `AntigravityIdeUiAdapter`), independent `VerificationEngine`, bounded retry/intervention, `SecurityPolicyEnforcer`, `SecretRedactor`, CLI subcommands, and Markdown/JSON reporting.
- **Non-Functional Requirements (`DOC-102`):** `NFR-001` through `NFR-012` specifying CLI responsiveness, zero committed state loss in SQLite WAL, zero duplicate idempotent invocations, `ServiceLoader` adapter extensibility, cross-platform Java 21 execution, secret redaction and path containment, immutable audit events, offline testability, `runId`/`taskId` MDC correlation, circular-dependency prevention, 500-task DAG validation `< 200 ms`, and out-of-process bridge fault isolation.
- **Task Tracking (`tasks/phase-00/` – `tasks/phase-10/`):** All `47/47` baseline specification/implementation/verification tasks (`TASK-001` through `TASK-104`) reached `COMPLETED` prior to release, including `TASK-094` (`APPROVED` `2026-12-14`) and `TASK-104` (`APPROVED` `2026-12-15`).

## 4. System Architecture

FLOWPILOT uses strict inward-pointing layer boundaries rooted in `flowpilot-domain`, separating domain models/SPIs from SQLite persistence, workspace/DAG loading, prompt construction, workflow orchestration, external agent adapters, and thin CLI/dashboard interfaces (`ADR-002`, `ADR-012`). State transitions persist atomically in SQLite WAL before and after agent submission, and independent verification gates every task completion.

## 5. Technology Stack

- **Core Runtime & Build:** Java 21 LTS (`maven.compiler.release=21`), Apache Maven `3.9+` (`maven-enforcer-plugin` `3.5.0`, `maven-shade-plugin` `3.6.0`).
- **Core Libraries (`pom.xml`):** Picocli `4.7.6`, Jackson (`2.18.2` BOM + `jackson-dataformat-yaml`), `sqlite-jdbc` `3.47.1.0`, SLF4J `2.0.16`, Logback `1.5.15`, JUnit Jupiter `5.11.4`, AssertJ `3.27.2`, Mockito `5.14.2`.
- **Dashboard Stack (Optional `-Pdashboard` + `flowpilot-dashboard/`):** JDK `com.sun.net.httpserver.HttpServer` + Java 21 virtual threads (`flowpilot-server`), React `18.3.1`, TypeScript `~5.6.2`, Vite `^8.4.3`, `react-router-dom` `^7.18.7`, `lucide-react` `^0.468.0`, ESLint `^9.16.0`, Vitest `^5.1.2`, Playwright `^1.49.1`.
- **Optional Python IPC Bridge (`python-bridge/`):** Python `3.12+` standard-library NDJSON worker over `stdin`/`stdout` (`PROTOCOL_VERSION = "v1"`).

## 6. Module Breakdown

| Module | Artifact / Location | Role | Included in GitHub Release? |
| :--- | :--- | :--- | :--- |
| `flowpilot-domain` | `flowpilot-domain/` | Core models, `AgentOutcome`, `SecretRedactor`, SPI interfaces | Shaded inside CLI JAR (no Maven Central publish) |
| `flowpilot-persistence` | `flowpilot-persistence/` | SQLite WAL `MigrationRunner` (`V001`), repositories, `ExecutionStateManager`, leases | Shaded inside CLI JAR |
| `flowpilot-workspace` | `flowpilot-workspace/` | `ProjectConfig` containment, `DocumentManager`, `TaskParser`, `TaskGraph` DAG | Shaded inside CLI JAR |
| `flowpilot-prompt` | `flowpilot-prompt/` | `PromptTemplateEngine`, `PromptContextAssembler`, `TokenBudgeter`, deterministic hash | Shaded inside CLI JAR |
| `flowpilot-engine` | `flowpilot-engine/` | Workflow loop, `ApprovalManager`, `VerificationEngine`, recovery, `SecurityPolicyEnforcer`, `WorkflowDashboardFacade` | Shaded inside CLI JAR |
| `flowpilot-adapters` | `flowpilot-adapters/` | `MockAgentAdapter`, `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, `AntigravityIdeUiAdapter` | Shaded inside CLI JAR |
| `flowpilot-cli` | `flowpilot-cli/` | Picocli CLI entrypoint (`FlowpilotCli`), Logback JSONL, `ReportGenerator`, shaded CLI JAR | **Yes** (`flowpilot-cli-1.0.0.jar` + archives) |
| `flowpilot-server` | `flowpilot-server/` (`-Pdashboard`) | Optional JDK `HttpServer` REST/SSE backend over `/api/v1` | **Excluded** (source-built via `-Pdashboard`) |
| `flowpilot-dashboard` | `flowpilot-dashboard/` | Optional React + TypeScript + Vite Web Dashboard SPA | **Excluded** (source-built via npm/Vite) |
| `python-bridge` | `python-bridge/` | Optional NDJSON Python worker bridging `google-antigravity` | **Excluded** (source repository only) |

## 7. CLI Functionality

Delivered via `dev.flowpilot.cli.FlowpilotCli` (`VERSION = "flowpilot 1.0.0"`) and wrappers [bin/flowpilot](../../bin/flowpilot) / [bin/flowpilot.cmd](../../bin/flowpilot.cmd):
- Workspace & inspection: `init`, `validate`, `plan`, `status`.
- Controlled orchestration: `run`, `approve`, `pause`, `resume`, `stop`, `verify`, `report` (Markdown and JSON).
- Standardized exit codes: `0` (`OK`), `1` (`FAILURE`), `2` (`CONFIG_ERROR`), `3` (`PAUSED_FOR_INPUT`).

## 8. Dashboard Functionality

Implemented as optional source-built components (`flowpilot-server` under Maven `-Pdashboard` and `flowpilot-dashboard/`):
- Embedded `127.0.0.1:8080` JDK `HttpServer` with virtual threads, OpenAPI 3.1 contract ([dashboard-openapi-contract.yaml](dashboard-openapi-contract.yaml), `0.2.0-contract`), bearer-token security, `SecurityFilter` JSON `Content-Type` enforcement, SSE `ExecutionEventHub`, and multi-project workspace validation backed by `WorkflowDashboardFacade`.
- React + TypeScript SPA featuring in-memory-only bearer token session handling, 8 navigation routes, SVG task DAG viewer with tabular toggle, live execution/log streaming, and separate explicit HITL approval vs resume actions.

## 9. Agent Adapter Architecture

- `MockAgentAdapter` (`mock`): Deterministic offline simulation and contract testing.
- `AntigravityCliAdapter` (`antigravity-cli`): Invokes `agy --print=<prompt> --output-format stream-json`, parses NDJSON via virtual threads (`StreamJsonParser`), supports staged prompt files above `8,192` chars, process-tree cancellation, and stderr redaction.
- `PythonSdkBridgeAdapter` (`python-sdk-bridge`): Manages an isolated Python subprocess over stdin/stdout NDJSON (`worker.py`), avoiding any open TCP listener (`ADR-011`).
- `AntigravityIdeUiAdapter` (`antigravity-ide-ui`): Marked `experimental = true`, disabled by default (`allow_experimental_adapters: false`), fails fast with redacted diagnostics ([DOC-403](../04-agent-integration/03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)).

## 10. Python Bridge

Located in [python-bridge/](../../python-bridge), exporting `PROTOCOL_VERSION = "v1"` (`worker.py`). Supports `--mock` offline verification without `google-antigravity` installed; live SDK turns require Python `3.12+` and an installed `google-antigravity` package.

## 11. Security Controls

- **Path & Symlink Containment:** Canonical workspace root resolution with segment-by-segment symlink traversal inspection in `ProjectConfig` / `DocumentManager` / `TaskParser` / `TaskGraph` / `FileExistsVerifier` / `ServerConfigAndRegistry`.
- **Command & Shell Hardening:** `SecurityPolicyEnforcer` executes direct OS `argv` commands without shell interpolation, enforces allowlist prefixes, rejects denylist patterns, and enforces execution timeouts.
- **Credential Redaction:** `SecretRedactor` scrubs API keys, Bearer tokens, and secret assignments across logs, prompts, verification outputs, CLI/HTTP responses, and SQLite `audit_events`.
- **Run Leases & Idempotency:** SQLite lease fencing and `execution_attempts.idempotency_key` uniqueness prevent overlapping run mutations and duplicate submissions.

## 12. Testing Strategy

Aligned with [Testing Strategy (DOC-701)](../07-testing/01-TESTING-STRATEGY.md) and `RW-04` policy records:
- Offline JUnit 5 unit, integration, `AgentAdapterContractTest` behavioral contract suite, E2E crash/recovery simulations, and 500/2000-task DAG benchmarks using `MockAgentAdapter` and `--mock` Python worker.
- Frontend ESLint, TypeScript typecheck, Vitest + Testing Library unit/integration suites, and Chromium Playwright E2E against a live `flowpilot-server` JAR.
- `RW-04` accepted `7` Windows unprivileged symlink `Assumptions` skips while requiring Linux CI verification of all `7` symlink tests with zero skips, and waived automated Checkstyle/Spotless enforcement for `v1.0.0`.

## 13. Maven Test Evidence (Verified on Integrated `main` `7c2d4a0`)

| Scope | Tests Run | Passed | Failures | Errors | Skipped | Notes |
| :--- | ---: | ---: | ---: | ---: | ---: | :--- |
| Core 8-Module Reactor (`mvn -B -ntp clean verify`) | 239 | 233 | 0 | 0 | 6 | Windows unprivileged symlink `Assumptions` skips (`workspace`: 4, `engine`: 2) |
| Dashboard 9-Module Reactor (`mvn -B -ntp -Pdashboard clean package`) | 251 | 244 | 0 | 0 | 7 | Adds `flowpilot-server`: 12 run, 11 passed, 1 Windows symlink skip |

## 14. Dashboard Test Evidence (Verified on Integrated `main` `7c2d4a0` & `ui`/`dev`)

- On `main` (`7c2d4a0`): `npm run lint` (`0` errors), `npm run typecheck` (`0` errors), `npm run test` (`vitest v5.1.2`: `8` files / `24` passed), `npm run build` (`vite v8.4.3`: built cleanly in `1.07s`).
- Prior to `--no-ff` merge onto tree-identical `dev` (`716192a`): `npm ci` (`284` packages), `npm audit` (`0` vulnerabilities), `npx tsc --noEmit -p tsconfig.node.json` (`0`), and Playwright `npm run test:e2e` (`1 passed` in Chromium against live `flowpilot-server-1.0.0.jar`).
- `FLOWPILOT Dashboard CI` Run `#11` (`49514738959`) on `origin/ui` (`3374373`) passed all `3` jobs including the Linux zero-skip gate across all `7` symlink security tests.

## 15. Python Test Evidence (Verified on Integrated `main` `7c2d4a0`)

- `python -m unittest discover -s python-bridge/tests -t python-bridge -v`: `Ran 3 tests in 0.086s` (`OK`) covering cancellation interruption, streaming delta/usage completion, and malformed JSON/request error handling.

## 16. Ubuntu and Windows CI Evidence

- **`FLOWPILOT CI` Run `#11` (`49533449216`) on `main` `7c2d4a032cd14b38ea935215b075c41673a09902`:** `completed` / `success` on both `Build and Verify (ubuntu-latest)` (`152503474959`) and `Build and Verify (windows-latest)` (`152503475396`), covering `mvn clean verify` plus POSIX (`bin/flowpilot`) and Windows (`bin\flowpilot.cmd`) launcher smoke tests.
- **`FLOWPILOT Release` Run `#1` (`49541383847`) on tag `v1.0.0`:** `completed` / `success` on `ubuntu-latest`, running `mvn --batch-mode --no-transfer-progress clean verify`, Linux `bin/flowpilot` smoke test, archive assembly, `sha256sum -c SHA256SUMS.txt`, artifact upload, and public GitHub Release publication.

## 17. Git Integration History

- `ui` (`337437322ded595a062a3a3475580812ac442685`) → `dev` (`517a1a7`, `RW-05`, `--no-ff`)
- Version alignment (`RW-06`: `30e8575`), `TASK-104` sign-off (`189f52e`), release docs finalization (`RW-07A`: `716192a`)
- `dev` (`716192a`) → `main` (`7c2d4a032cd14b38ea935215b075c41673a09902`, `RW-08`, `--no-ff` merge commit `"release: integrate FLOWPILOT v1.0.0 into main"`, zero conflicts)

## 18. Release Tag and Signature Details

- **Tag:** `v1.0.0`
- **Tag Object SHA:** `2d17026c064ce5793e06f8da189d1ae94570674f`
- **Target Commit SHA:** `7c2d4a032cd14b38ea935215b075c41673a09902`
- **Signing Method:** SSH-signed annotated Git tag (`gpg.format = ssh`, ED25519)
- **Tagger & Identity:** `ezhilselvan1109 <ezhilselvan1109@gmail.com>`
- **Signing Key Fingerprint:** `SHA256:P8z5MlDiHQ/bMejHm3gnBWglUAdmpCXTWmj5jDnJ75w`
- **GitHub Registration:** Confirmed on account `ezhilselvan1109` (`id = 1430308`, title `"FLOWPILOT Release Signing"`, created `2026-12-15T12:27:10.663Z`)
- **Verification:** Local `git tag -v v1.0.0` returned `Good "git" signature`; GitHub tag API confirmed `verified: True`, `reason: valid`.

## 19. GitHub Release URL

- **URL:** [https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0](https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0)
- **Release ID:** `483202888` (`draft: false`, `prerelease: false`, `published_at: 2026-12-15T12:37:01Z`)

## 20. Published Asset Inventory

| Asset | Size (bytes) | Type | Download URL |
| :--- | ---: | :--- | :--- |
| `flowpilot-cli-1.0.0.jar` | 18,972,912 | Executable shaded CLI JAR | `https://github.com/ezhilselvan1109/flowpilot/releases/download/v1.0.0/flowpilot-cli-1.0.0.jar` |
| `flowpilot-v1.0.0.zip` | 18,508,363 | Windows/cross-platform CLI archive | `https://github.com/ezhilselvan1109/flowpilot/releases/download/v1.0.0/flowpilot-v1.0.0.zip` |
| `flowpilot-v1.0.0.tar.gz` | 18,506,588 | POSIX/cross-platform CLI tarball | `https://github.com/ezhilselvan1109/flowpilot/releases/download/v1.0.0/flowpilot-v1.0.0.tar.gz` |
| `flowpilot-skills-v1.0.0.zip` | 11,710 | Agent Skills bundle (ZIP) | `https://github.com/ezhilselvan1109/flowpilot/releases/download/v1.0.0/flowpilot-skills-v1.0.0.zip` |
| `flowpilot-skills-v1.0.0.tar.gz` | 6,510 | Agent Skills bundle (TAR.GZ) | `https://github.com/ezhilselvan1109/flowpilot/releases/download/v1.0.0/flowpilot-skills-v1.0.0.tar.gz` |
| `SHA256SUMS.txt` | 458 | SHA-256 checksum manifest | `https://github.com/ezhilselvan1109/flowpilot/releases/download/v1.0.0/SHA256SUMS.txt` |

## 21. SHA-256 Verification

All `6` assets were downloaded from GitHub Release `v1.0.0` during `RW-11` and hashed via `Get-FileHash -Algorithm SHA256`. Every binary/archive matched `SHA256SUMS.txt` (`5/5 PASS`, manifest `ee0679ab4c309b785ffef750160082b4137173330bb106b81189e11f86bffe77`):
- `flowpilot-cli-1.0.0.jar`: `b66f1dde26e9ab0c21fbc453f127da81af2714eeba59686748f28613e539c641` (`PASS`)
- `flowpilot-v1.0.0.zip`: `7900e7e75704e60770f200af73f2a94ce411ed3dd86e384c6e6c6ea4d23eb030` (`PASS`)
- `flowpilot-v1.0.0.tar.gz`: `8a863a988f91e6b7e26171d8a3b4d17fbb4ff4f08a61f855b5d66d6f6f4bc166` (`PASS`)
- `flowpilot-skills-v1.0.0.zip`: `0be17fc89e1b754f5e70b50649c897e5087191ab748983939e1c06c5782820d2` (`PASS`)
- `flowpilot-skills-v1.0.0.tar.gz`: `3cb802a415e5e56a35bdc1ae9e579a005cbcc4e65a5db326331b8c93403dc44e` (`PASS`)
- Downloaded CLI runtime verification confirmed `java -jar flowpilot-cli-1.0.0.jar --version` (`flowpilot 1.0.0`), `bin\flowpilot.cmd --version`, `--help`, `validate --workspace .`, `init` + `validate` on a clean temporary workspace, POSIX `bin/flowpilot` LF-only line endings, and extraction of all `8` `skills/*/SKILL.md` files from both skills archives.

## 22. Installation Instructions

1. Ensure Java `21+` (`java -version`) is installed.
2. Download `flowpilot-v1.0.0.zip` (Windows) or `flowpilot-v1.0.0.tar.gz` (Linux/macOS) and `SHA256SUMS.txt` from [GitHub Release `v1.0.0`](https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0).
3. Verify checksum (`sha256sum -c SHA256SUMS.txt --ignore-missing` on Linux/macOS, or `Get-FileHash` on Windows).
4. Extract the archive and run `bin\flowpilot.cmd --version` (Windows) or `chmod +x bin/flowpilot && ./bin/flowpilot --version` (Linux/macOS).
5. Optionally extract `flowpilot-skills-v1.0.0.zip` / `.tar.gz` to install the `8` portable `skills/*/SKILL.md` definitions.

## 23. Usage Examples

```bash
flowpilot init --workspace ./my-project --mode HYBRID
flowpilot validate --workspace ./my-project --workflow workflows/hybrid.yaml
flowpilot plan --workspace ./my-project --workflow workflows/hybrid.yaml
flowpilot run --workspace ./my-project --adapter mock --non-interactive
flowpilot status --workspace ./my-project --json
flowpilot report --workspace ./my-project --format markdown --out reports/summary.md
```

## 24. Known Limitations

- Live AI inference via `antigravity-cli` requires an installed authenticated `agy` CLI (`-Plive-smoke` separated from offline CI).
- Live Python SDK execution requires Python `3.12+` plus the optional `google-antigravity` package.
- `AntigravityIdeUiAdapter` (`antigravity-ide-ui`) remains an `experimental = true` fail-fast prototype due to missing official IDE turn/cancellation IPC (`DOC-403`).
- Automated Checkstyle/Spotless checks are waived for `v1.0.0`, and unprivileged Windows symlink tests (`6` core / `7` dashboard) skip via JUnit `Assumptions` locally while running with zero skips in Linux CI (`RW-04`).
- `pom.xml` omits `<project.build.outputTimestamp>`, so independent clean local Maven builds produce different shaded JAR SHA-256 checksums than the runner-generated `SHA256SUMS.txt`.

## 25. Excluded Distribution Components

Not packaged or published by [`.github/workflows/release.yml`](../../.github/workflows/release.yml); built/executed from source only:
- Maven Central / GitHub Packages library JARs (`flowpilot-domain`, `flowpilot-engine`, etc.)
- `flowpilot-server-1.0.0.jar` (`mvn -Pdashboard clean package`)
- `flowpilot-dashboard` frontend bundle (`npm run build` in `flowpilot-dashboard/`)
- `python-bridge` PyPI package (`python-bridge/flowpilot_sdk_bridge/`)

## 26. Operational Considerations

- Maintain SQLite WAL database files (`.flowpilot/flowpilot.db*`) inside contained local storage; never run concurrent external writers against the same lease.
- Store agent API tokens via environment variables only; never commit secrets into `.flowpilot/project.yaml` or `tasks/`.
- Treat `flowpilot-server` strictly as a local loopback (`127.0.0.1:8080`) operator control plane with rotating random bearer tokens ([DOC-802](../08-operations/02-DASHBOARD-SERVER-RUNBOOK.md)).

## 27. Remaining Risks

- **Downstream Reproducible Build Verification:** Users verifying `SHA256SUMS.txt` must verify downloaded release artifacts rather than comparing locally rebuilt JARs until `<project.build.outputTimestamp>` is added in a follow-up release.
- **Live Adapter Version Drift:** Future `agy` CLI or `google-antigravity` SDK protocol changes require re-running `-Plive-smoke` against an authenticated environment.
- **Dashboard Packaging Scope:** Future minor releases (`v1.1.0`) should decide whether to include `flowpilot-server` and `flowpilot-dashboard` static assets in `.github/workflows/release.yml`.

## 28. Final Release Decision

**Decision:** **RELEASED WITH DOCUMENTED LIMITATIONS**

`FLOWPILOT v1.0.0` is integrated on `main` (`7c2d4a032cd14b38ea935215b075c41673a09902`), signed with a GitHub-verified SSH Signing Key (`v1.0.0`, `2d17026c064ce5793e06f8da189d1ae94570674f`), publicly released on GitHub (`483202888`), independently verified across all `6/6` published release assets and CLI/skills runtime smoke checks, and accompanied by transparent documentation of source-only excluded components and waived/environmental constraints.
