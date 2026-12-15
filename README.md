# FLOWPILOT — Sequential AI Task Orchestration Framework

**Document ID:** DOC-000  
**Version:** 1.0.0 *(Released `v1.0.0` on `2026-12-15` — SSH-signed tag `v1.0.0` on `main` `7c2d4a0`, [GitHub Release](https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0))*
**Language Baseline:** Java 21 LTS + Apache Maven Multi-Module

## Purpose

FLOWPILOT is a reusable, document-driven orchestration framework for running sequential software development tasks with AI coding agents. Developers define project configuration, rules, workflow policies, and Markdown/YAML task specifications; FLOWPILOT validates the task DAG, generates deterministic secret-redacted prompts within token budgets, dispatches tasks to pluggable `AgentAdapter` implementations, enforces independent verification before completion, and persists crash-safe checkpoints and audit trails in SQLite WAL.

```mermaid
flowchart LR
    Docs["Project Config & Rules (.flowpilot/)"] --> Tasks["Markdown Tasks / DAG (tasks/)"]
    Tasks --> Engine["Workflow Engine (flowpilot-engine)"]
    Engine --> Prompt["Prompt Engine & TokenBudgeter"]
    Prompt --> Router["Agent Router (Capabilities & Policy)"]
    Router --> Adapter["AgentAdapter (CLI / Python Bridge / Mock)"]
    Adapter --> Verify["Independent Verification (Files & Allowlisted Commands)"]
    Verify -->|PASS| Next["Next Eligible Task"]
    Verify -->|FAIL| Recovery["Retry / Human Intervention"]
    Recovery --> Engine
```

## Prerequisites and Build Setup

- **Java:** Java 21 LTS (`JDK 21+`)
- **Build tool:** Apache Maven `3.9+`
- **Optional runtime dependencies:**
  - `agy` CLI (`antigravity-cli` adapter; live execution requires authenticated runtime credentials)
  - Python `3.12+` (`python-bridge/flowpilot_sdk_bridge/` IPC bridge; live SDK mode requires optional `google-antigravity` package)

### Prebuilt Release Distribution (`v1.0.0`)

Prebuilt CLI and Agent Skills release archives are published on [GitHub Releases (`v1.0.0`)](https://github.com/ezhilselvan1109/flowpilot/releases/tag/v1.0.0):
- `flowpilot-v1.0.0.zip` / `flowpilot-v1.0.0.tar.gz` — Shaded CLI JAR (`lib/flowpilot-cli-1.0.0.jar`), OS launchers (`bin/flowpilot`, `bin/flowpilot.cmd`), `README.md`, `CHANGELOG.md`, and `LICENSE`.
- `flowpilot-cli-1.0.0.jar` — Standalone executable shaded JAR (`java -jar flowpilot-cli-1.0.0.jar --version`).
- `flowpilot-skills-v1.0.0.zip` / `flowpilot-skills-v1.0.0.tar.gz` — Portable `skills/` directory (`8` Agent Skills).
- `SHA256SUMS.txt` — Release SHA-256 verification manifest.

Note: Maven library modules (`flowpilot-domain`, `flowpilot-engine`), `flowpilot-server-1.0.0.jar` (`-Pdashboard`), `flowpilot-dashboard` frontend bundle, and `python-bridge` are **excluded from automated GitHub Release packaging** and are built/run from source.

### Building from Source

Verify the toolchain, run the offline test and verification suite, and package the shaded executable CLI JAR:

```powershell
mvn clean test
mvn verify
mvn -Pdashboard clean verify
mvn -pl flowpilot-cli -am package
```

After packaging, the shaded executable JAR is at `flowpilot-cli/target/flowpilot-cli-1.0.0.jar` and can be invoked directly or through the OS launcher wrappers (`bin/flowpilot` on Linux/macOS or `bin\flowpilot.cmd` on Windows):

```powershell
bin\flowpilot.cmd --version
bin\flowpilot.cmd validate --workspace .
```

All default unit, integration, performance benchmark, and E2E simulation tests run offline without network access or live LLM credentials. The optional Phase 3 dashboard REST/SSE backend (`flowpilot-server`) is activated via `-Pdashboard` (`mvn -Pdashboard clean package`) and paired with the Phase 4 React + TypeScript + Vite Web Dashboard in `flowpilot-dashboard/` ([DOC-903](docs/09-release/DASHBOARD-FRONTEND-RUNBOOK.md)). Live CLI smoke verification is separated from default CI (`-Plive-smoke` when configured). Automated CI verification runs via `.github/workflows/ci.yml` (`dev` and `main`), `.github/workflows/dashboard-ci.yml` (`ui` pushes and PRs to `dev`/`main`), and `.github/workflows/release.yml` (`v*.*.*` tag pushes).

## Multi-Module Architecture

| Module | Package Root | Responsibility |
| :--- | :--- | :--- |
| `flowpilot-domain` | `dev.flowpilot.domain` | Immutable domain models/records, sealed `AgentOutcome`, `SecretRedactor`, `AgentAdapter` / repository / verifier SPIs |
| `flowpilot-persistence` | `dev.flowpilot.persistence` | SQLite WAL `SqliteConnectionManager`, `MigrationRunner` (`V001__initial_schema.sql`), repositories, `ExecutionStateManager`, `LeaseAndIdempotencyService` |
| `flowpilot-workspace` | `dev.flowpilot.workspace` | `.flowpilot/project.yaml` loader & containment guard (`ProjectConfig`, `ProjectManager`), `DocumentManager` SHA-256 catalog, `TaskParser`, `TaskGraph` Kahn DAG |
| `flowpilot-prompt` | `dev.flowpilot.prompt` | `PromptTemplateEngine`, `PromptContextAssembler`, priority `TokenBudgeter`, deterministic LF-normalized SHA-256 `DefaultPromptEngine` |
| `flowpilot-engine` | `dev.flowpilot.engine` | `WorkflowParser`, `DefaultWorkflowEngine`, `ApprovalManager`, `CheckpointRecoveryService`, `DefaultAgentRouter`, `SecurityPolicyEnforcer`, `DefaultVerificationEngine`, `RetryAndRecoveryEngine`, `InterventionCoordinator`, `WorkflowDashboardFacade` |
| `flowpilot-adapters` | `dev.flowpilot.adapters` | `MockAgentAdapter`, `AntigravityCliAdapter` (`StreamJsonParser`), `PythonSdkBridgeAdapter`, experimental `AntigravityIdeUiAdapter` (`ServiceLoader` registered) |
| `flowpilot-cli` | `dev.flowpilot.cli`, `dev.flowpilot.reporting` | Picocli entrypoint (`FlowpilotCli`), thin CLI subcommands (`ADR-012`), Logback JSONL config, `ReportGenerator` |
| `flowpilot-server` (`-Pdashboard`) | `dev.flowpilot.server` | Embedded JDK `HttpServer` + virtual-thread `/api/v1` REST & SSE backend (`FlowpilotServer`, multi-project registry, bearer/Origin security, `RunExecutionSupervisor`, `ExecutionEventHub`; paired with `flowpilot-dashboard/`) |
| `flowpilot-dashboard` (source-built) | `src/` (React + TS + Vite) | Authenticated Web Dashboard SPA over `/api/v1` REST + SSE (in-memory bearer auth, 8 routes, SVG task DAG, explicit HITL approval vs resume, CSS Modules, Vitest + Playwright E2E) |
| `python-bridge` | `flowpilot_sdk_bridge` | Optional out-of-process Python NDJSON stdin/stdout IPC worker (`worker.py`, zero open TCP ports) |

## Quickstart and CLI Reference

### 1. Initialize Workspace (`flowpilot init`)

```bash
flowpilot init --workspace <dir> [--project-id <id>] [--project-name <name>] [--mode MANUAL|AUTOMATIC|HYBRID] [--force]
```

Scaffolds `.flowpilot/project.yaml`, `.flowpilot/rules/` (`coding-standards.md`, `verification-rules.md`, `security-policy.md`), `.flowpilot/templates/` (`prompt-template.md`, `task-template.md`), and starter `workflows/hybrid.yaml`.

### 2. Configuration (`.flowpilot/project.yaml`) and Workflows (`workflows/*.yaml`)

- **Project configuration (`.flowpilot/project.yaml`):** Defines `project` metadata, contained `paths` (`docs_dir`, `tasks_dir`, `workflows_dir`, `skills_dir`, `rules_dir`, `templates_dir`, `database_file`, `logs_dir`), `defaults` (`workflow`, `execution_mode`, `preferred_adapter`, `fallback_adapters`, `allow_experimental_adapters`, `sandbox_enabled`, `max_prompt_tokens`, `task_timeout_seconds`, `max_retries`), `rules.active`, and `verification` (`require_independent_verification`, `command_allowlist_prefixes`, `command_denylist_patterns`).
- **Workflows:** Reference definitions live in `workflows/hybrid.yaml`, `workflows/manual.yaml`, and `workflows/automatic.yaml` covering `execution_strategy`, `approval_policy` (`MANUAL`, `AUTOMATIC`, `HYBRID`), `retry_policy`, `timeout_policy`, `task_dependencies`, `completion_conditions`, and `failure_handling`.

### 3. Task Specification Format (`tasks/phase-XX/TASK-XXX.md`)

Each task file uses strict YAML frontmatter (`id`, `title`, `phase`, `priority`, `status`, `dependencies`, `execution_mode`, `max_retries`, optional `timeout_seconds`) followed by `# Objective`, `# Expected Files`, and `# Verification Commands` (plus optional `# Scope`, `# Instructions`, `# Technical Requirements`, `# Constraints`, `# Acceptance Criteria`).

### 4. Validation and Planning (`validate`, `plan`, `status`)

```bash
flowpilot validate --workspace <dir> [--workflow workflows/hybrid.yaml]
flowpilot plan --workspace <dir> [--workflow workflows/hybrid.yaml] [--json]
flowpilot status --workspace <dir> [--db <path>] [--run <runId>] [--json]
```

### 5. Execution, Approval, and Control (`run`, `approve`, `pause`, `resume`, `stop`, `verify`)

```bash
flowpilot run --workspace <dir> [--workflow <yaml>] [--mode MANUAL|AUTOMATIC|HYBRID] \
  [--adapter <id>] [--from-task TASK-XXX] [--run <runId>] [--owner <ownerId>] [--non-interactive]

flowpilot approve --workspace <dir> --run <runId> --task <taskId> [--by <actor>] [--comment <note>]
flowpilot pause --workspace <dir> --run <runId>
flowpilot resume --workspace <dir> --run <runId> [--workflow <yaml>] [--adapter <id>] \
  [--owner <ownerId>] [--force-claim] [--reset-retries] [--note <text>] [--non-interactive]
flowpilot stop --workspace <dir> --run <runId>
flowpilot verify --workspace <dir> [--task <taskId>] [--attempt 1] [--timeout-seconds 120]
```

- **Execution modes:**
  - `MANUAL`: Prompts operator (`[y]es / [n]o / [e]dit`) or pauses with exit code `3` in `--non-interactive` until `flowpilot approve` is recorded.
  - `AUTOMATIC`: Auto-approves tasks via policy while enforcing security denylist and independent verification.
  - `HYBRID`: Auto-approves low/medium-risk `AUTOMATIC` tasks while gating `MANUAL`, `CRITICAL`, or configured phase tasks (`workflows/hybrid.yaml`).

### 6. Reports and Standardized Exit Codes

```bash
flowpilot report --workspace <dir> [--run <runId>] --format markdown|json [--out <path>] [--allow-external-out]
```

| Exit Code | Constant | Meaning |
| :--- | :--- | :--- |
| `0` | `ExitCode.OK` | Command or workflow run completed successfully |
| `1` | `ExitCode.FAILURE` | Execution, verification, security policy, or lease conflict failure |
| `2` | `ExitCode.CONFIG_ERROR` | Invalid CLI usage, configuration, state transition, or DAG validation error |
| `3` | `ExitCode.PAUSED_FOR_INPUT` | Paused awaiting explicit approval or human intervention remediation |

## Agent Adapters and Experimental Boundaries

- `antigravity-cli` (`AntigravityCliAdapter`): Primary production adapter invoking `agy --print=<prompt> --output-format stream-json` with virtual-thread NDJSON streaming (`StreamJsonParser`), temp-file staging for prompts over `8,192` chars, process-tree cancellation, and stderr redaction. Live AI inference requires an authenticated local `agy` binary.
- `python-sdk-bridge` (`PythonSdkBridgeAdapter`): Optional out-of-process Python NDJSON stdin/stdout worker (`python-bridge/flowpilot_sdk_bridge/worker.py`). Remains optional if Python or the `google-antigravity` SDK is absent; verified offline with `--mock` worker tests.
- `antigravity-ide-ui` (`AntigravityIdeUiAdapter`): **Experimental prototype (`experimental = true`)**. Disabled by default (`allow_experimental_adapters: false` in `project.yaml`) and fails fast with redacted diagnostics because Antigravity IDE `1.107.0` does not expose an official programmatic turn-completion or cancellation IPC API ([DOC-403](docs/04-agent-integration/03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)).
- `mock` (`MockAgentAdapter`): Deterministic in-process test and offline simulation adapter.

## Security Boundaries and Persistence

- **Containment:** Canonical workspace root and segment-by-segment symlink containment protect config, rules, templates, tasks, SQLite overrides, and external file verification targets.
- **Verification hardening (`SecurityPolicyEnforcer`):** Direct OS argv execution without shell expansion, prefix allowlist enforcement, denylist pattern rejection, and strict command timeout enforcement.
- **Secret redaction (`SecretRedactor`):** Masks Google (`AIza...`), OpenAI-style (`sk-...`), GitHub (`ghp_...`), Bearer tokens, and key/value credential assignments across logs, rendered prompts, verification output, CLI output, and SQLite audit events.
- **SQLite WAL persistence (`V001__initial_schema.sql`):** Stores `schema_migrations`, `workflow_runs`, `task_executions`, `execution_attempts` (unique `idempotency_key`), `verification_reports`, `approval_records`, and `audit_events`. Run leases and shutdown hooks prevent conflicting concurrent execution and skip already-`COMPLETED` tasks on resume.

## Documentation and Governance Links

- [Project Overview](docs/00-overview/00-PROJECT-OVERVIEW.md)
- [Functional Requirements](docs/01-requirements/01-FUNCTIONAL-REQUIREMENTS.md) & [Traceability Matrix (DOC-105)](docs/01-requirements/05-TRACEABILITY-MATRIX.md)
- [System Architecture](docs/02-architecture/01-SYSTEM-ARCHITECTURE.md) & [ADRs](docs/02-architecture/ADR/README.md)
- [Testing Strategy & Benchmarks (DOC-701)](docs/07-testing/01-TESTING-STRATEGY.md)
- [Operations & Runbook (DOC-801)](docs/08-operations/01-LOGGING-MONITORING-AND-RUNBOOK.md), [Dashboard Server Runbook (DOC-802)](docs/08-operations/02-DASHBOARD-SERVER-RUNBOOK.md) & [Dashboard CI/CD Runbook (DOC-803)](docs/08-operations/03-DASHBOARD-CI-CD-RUNBOOK.md)
- [Release Strategy (DOC-901)](docs/09-release/01-RELEASE-STRATEGY.md), [v1.0.0 Release Report (DOC-902)](docs/09-release/RELEASE-v1.0.0-REPORT.md), [v1.0.0 Project Closure Report (DOC-904)](docs/09-release/PROJECT-CLOSURE-v1.0.0-REPORT.md), [Dashboard Frontend Runbook (DOC-903)](docs/09-release/DASHBOARD-FRONTEND-RUNBOOK.md), [Dashboard API Contract (DOC-207)](docs/02-architecture/07-DASHBOARD-API-CONTRACT.md) & [Dashboard OpenAPI Contract](docs/09-release/dashboard-openapi-contract.yaml)
- [Contributing Guidelines](CONTRIBUTING.md) & [Changelog](CHANGELOG.md)
