# Requirements Traceability Matrix

**Document ID:** DOC-105  
**Version:** 1.3.0  
**Last Audited:** 2026-12-15 (`dev` branch after `RW-05` integration `517a1a7`: `FLOWPILOT CI` Run `#6` `49517883221` passed on Ubuntu & Windows, `FLOWPILOT Dashboard CI` Run `#11` `49514738959` passed, core `mvn clean verify`, `-Pdashboard` build, Vitest, Playwright E2E, and `python-bridge` tests; `TASK-104` remains `PENDING`)

---

## Purpose

This matrix provides end-to-end traceability from functional requirements (`FR-001` through `FR-026`) and non-functional requirements (`NFR-001` through `NFR-012`) to owning Maven modules, implemented Java classes, task IDs, verified automated tests, and honest runtime/experimental caveats.

## Scope

Covers Phases 00–10 implementation deliverables across all Java 21 modules, `bin/` wrappers, `.github/workflows/`, `docs/09-release/dashboard-openapi-contract.yaml`, and optional `python-bridge` components. `TASK-094` was approved and completed on `2026-12-14`; only `TASK-104` (`PENDING`, manual v1.0.0 release sign-off) remains open.

---

## 1. Functional Requirements Traceability (`FR-001`–`FR-026`)

| Req ID | Module(s) | Implemented Components | Task IDs | Verified Evidence (`mvn verify`) | Audit Status / Notes |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **FR-001** | `flowpilot-workspace`, `flowpilot-cli` | `ProjectConfig`, `ProjectManager`, `InitCommand` | `TASK-011`, `TASK-012`, `TASK-031`, `TASK-081` | `ProjectManagerTest`, `WorkspaceCliCommandsTest` | `IMPLEMENTED` (1 pre-existing symlink test skipped when OS lacks symlink privilege) |
| **FR-002** | `flowpilot-workspace` | `DocumentManager`, `DocumentRecord` | `TASK-032` | `DocumentManagerTest` | `IMPLEMENTED` (1 symlink test skipped on restricted Windows privilege) |
| **FR-003** | `flowpilot-workspace` | `TaskParser`, `TaskDefinition` | `TASK-033` | `TaskParserTest` | `IMPLEMENTED` (1 symlink test skipped on restricted Windows privilege) |
| **FR-004** | `flowpilot-workspace`, `flowpilot-cli` | `TaskManager`, `TaskGraph`, `ValidateCommand`, `PlanCommand` | `TASK-034`, `TASK-081` | `TaskGraphTest`, `TaskGraphPerformanceTest`, `WorkspaceCliCommandsTest` | `IMPLEMENTED` |
| **FR-005** | `flowpilot-engine` | `WorkflowParser`, `WorkflowValidator`, `DefaultWorkflowEngine` | `TASK-041`, `TASK-042`, `TASK-043` | `WorkflowParserTest`, `WorkflowEngineLoopTest`, `FullEngineSimulationTest` | `IMPLEMENTED` |
| **FR-006** | `flowpilot-engine`, `flowpilot-cli` | `ApprovalManager`, `ApprovalPolicy`, `CliEngineContext` | `TASK-044`, `TASK-092` | `ApprovalManagerTest`, `WorkflowModesE2ETest` | `IMPLEMENTED` (`MANUAL`, `AUTOMATIC`, `HYBRID` E2E verified) |
| **FR-007** | `flowpilot-engine`, `flowpilot-cli` | `ApprovalManager`, `CliApprovalChannel`, `ApproveCommand` | `TASK-044`, `TASK-082` | `ApprovalManagerTest`, `ExecutionCliCommandsTest`, `WorkflowModesE2ETest` | `IMPLEMENTED` (interactive edit/approve and `--non-interactive` pre-approval) |
| **FR-008** | `flowpilot-persistence` | `SqliteConnectionManager`, `MigrationRunner`, `V001__initial_schema.sql`, SQLite repositories | `TASK-021`, `TASK-022`, `TASK-023` | `MigrationRunnerTest`, `SqliteRepositoriesTest`, `ExecutionStateManagerTest` | `IMPLEMENTED` (`PRAGMA journal_mode=wal` and `PRAGMA integrity_check=ok` verified) |
| **FR-009** | `flowpilot-persistence`, `flowpilot-engine`, `flowpilot-cli` | `ExecutionStateManager`, `CheckpointRecoveryService`, `ResumeCommand` | `TASK-023`, `TASK-045`, `TASK-092` | `PauseResumeStopTest`, `CrashRecoveryE2ETest` | `IMPLEMENTED` (child-JVM crash recovery + `--force-claim` tested) |
| **FR-010** | `flowpilot-persistence`, `flowpilot-engine` | `LeaseAndIdempotencyService`, `execution_attempts.idempotency_key` | `TASK-024`, `TASK-042`, `TASK-092` | `LeaseAndIdempotencyServiceTest`, `CrashRecoveryE2ETest` | `IMPLEMENTED` (`DuplicateSubmissionException` enforced atomically) |
| **FR-011** | `flowpilot-engine` | `TransitionEvaluator` | `TASK-043` | `TimeoutAndTransitionTest` | `IMPLEMENTED` |
| **FR-012** | `flowpilot-prompt` | `PromptTemplateEngine`, `PromptContextAssembler`, `DefaultPromptEngine` | `TASK-051`, `TASK-052` | `PromptTemplateEngineTest`, `PromptContextAssemblerTest`, `DefaultPromptEngineTest` | `IMPLEMENTED` |
| **FR-013** | `flowpilot-prompt` | `TokenBudgeter` | `TASK-053`, `TASK-093` | `DefaultPromptEngineTest`, `TokenBudgeterPerformanceTest` | `IMPLEMENTED` (`P0` preservation, `P3->P2->P1` deterministic trim) |
| **FR-014** | `flowpilot-engine` | `DefaultAgentRouter`, `RoutingPolicy`, `CapabilityRequirements` | `TASK-054` | `AgentRouterTest`, `AntigravityIdeUiAdapterTest` | `IMPLEMENTED` |
| **FR-015** | `flowpilot-adapters` | `AntigravityCliAdapter`, `StreamJsonParser` | `TASK-061`, `TASK-062` | `AntigravityCliAdapterTest`, fixture `agy-stream-sample.ndjson` | `IMPLEMENTED_WITH_CREDENTIAL_CAVEAT` (live inference requires authenticated local `agy` binary) |
| **FR-016** | `flowpilot-adapters`, `python-bridge` | `PythonSdkBridgeAdapter`, `flowpilot_sdk_bridge/worker.py` | `TASK-063`, `RW-03` | `PythonSdkBridgeAdapterTest`, `python-bridge/tests/test_worker.py` (`python -m unittest`, `3/3`) | `IMPLEMENTED_WITH_OPTIONAL_RUNTIME` (verified with `--mock` & standalone Python `unittest`; live SDK needs optional `google-antigravity`) |
| **FR-017** | `flowpilot-adapters` | `AntigravityIdeUiAdapter`, `DOC-403` | `TASK-064` | `AntigravityIdeUiAdapterTest` | `EXPERIMENTAL_PROTOTYPE` (`experimental = true`; disabled by default, fail-fast without UI IPC API) |
| **FR-018** | `flowpilot-engine`, `flowpilot-adapters` | `TaskTimeoutExecutor`, `PauseCommand`, `StopCommand`, adapter `cancel(...)` | `TASK-043`, `TASK-045`, `TASK-062`, `TASK-063` | `TimeoutAndTransitionTest`, `PauseResumeStopTest`, `AntigravityCliAdapterTest`, `PythonSdkBridgeAdapterTest` | `IMPLEMENTED` |
| **FR-019** | `flowpilot-engine`, `flowpilot-cli` | `FileExistsVerifier`, `CommandVerifier`, `DefaultVerificationEngine`, `VerifyCommand` | `TASK-071`, `TASK-072`, `TASK-082` | `FileExistsVerifierTest`, `DefaultVerificationEngineTest`, `ExecutionCliCommandsTest` | `IMPLEMENTED` |
| **FR-020** | `flowpilot-engine` | `RetryAndRecoveryEngine` | `TASK-073` | `RetryAndRecoveryEngineTest` | `IMPLEMENTED` |
| **FR-021** | `flowpilot-engine`, `flowpilot-cli` | `InterventionCoordinator`, `CheckpointRecoveryService`, `ResumeCommand` | `TASK-074`, `TASK-082` | `InterventionFlowIntegrationTest` | `IMPLEMENTED` |
| **FR-022** | `flowpilot-prompt`, `flowpilot-engine` | `PromptContextAssembler` + `RetryAndRecoveryEngine` | `TASK-052`, `TASK-073` | `PromptContextAssemblerTest`, `InterventionFlowIntegrationTest` | `IMPLEMENTED` |
| **FR-023** | `flowpilot-workspace`, `flowpilot-engine` | `ProjectConfig` containment, `SecurityPolicyEnforcer`, `FileExistsVerifier` | `TASK-031`, `TASK-071`, `TASK-083` | `ProjectManagerTest`, `SecurityPolicyEnforcerTest`, `FileExistsVerifierTest` | `IMPLEMENTED` |
| **FR-024** | `flowpilot-domain`, `flowpilot-cli` | `SecretRedactor`, `logback.xml`, `CliSupport`, `SqliteAuditEventRepository` | `TASK-014`, `TASK-083` | `SecretRedactorTest`, `LogbackConfigTest`, `SecurityPolicyEnforcerTest` | `IMPLEMENTED` |
| **FR-025** | `flowpilot-cli` | `FlowpilotCli`, `InitCommand`, `ValidateCommand`, `PlanCommand`, `StatusCommand`, `RunCommand`, `ApproveCommand`, `PauseCommand`, `ResumeCommand`, `StopCommand`, `VerifyCommand`, `ReportCommand` | `TASK-015`, `TASK-081`, `TASK-082`, `TASK-084` | `FlowpilotCliTest`, `WorkspaceCliCommandsTest`, `ExecutionCliCommandsTest`, `CrashRecoveryE2ETest`, `WorkflowModesE2ETest` | `IMPLEMENTED` |
| **FR-026** | `flowpilot-cli` | `ReportGenerator`, `ReportCommand` | `TASK-084` | `ReportGeneratorTest`, `WorkflowModesE2ETest` | `IMPLEMENTED` |

---

## 2. Non-Functional & Release Traceability (`NFR-001`–`NFR-012`)

| NFR ID | Metric / Constraint | Owning Module(s) | Verification Evidence | Audit Status |
| :--- | :--- | :--- | :--- | :--- |
| **NFR-001** | CLI help / status / validate responsiveness | `flowpilot-cli`, `flowpilot-workspace` | `FlowpilotCliTest`, `WorkspaceCliCommandsTest` | `IMPLEMENTED` |
| **NFR-002** | SQLite WAL durability & checkpoint recovery | `flowpilot-persistence`, `flowpilot-engine`, `flowpilot-cli` | `MigrationRunnerTest`, `CrashRecoveryE2ETest` (`PRAGMA integrity_check=ok`) | `IMPLEMENTED` |
| **NFR-003** | Zero duplicate agent submissions for same idempotency key | `flowpilot-persistence`, `flowpilot-engine` | `LeaseAndIdempotencyServiceTest`, `CrashRecoveryE2ETest` | `IMPLEMENTED` |
| **NFR-004** | Pluggable `AgentAdapter` SPI (`ServiceLoader` + DI) | `flowpilot-domain`, `flowpilot-adapters` | `AgentAdapterContractTest`, `AntigravityCliAdapterTest`, `PythonSdkBridgeAdapterTest`, `AntigravityIdeUiAdapterTest` | `IMPLEMENTED` (`TASK-091` reusable contract suite verified) |
| **NFR-005** | Cross-platform `java.nio.file.Path` & UTF-8 handling | All Java modules | Full Windows `mvn verify` build + tests | `IMPLEMENTED` |
| **NFR-006** | Path containment, command allowlist/denylist, `SecretRedactor` | `flowpilot-domain`, `flowpilot-workspace`, `flowpilot-engine` | `SecretRedactorTest`, `SecurityPolicyEnforcerTest`, `ProjectManagerTest` | `IMPLEMENTED` |
| **NFR-007** | Immutable SQLite `audit_events` trail | `flowpilot-persistence`, `flowpilot-engine` | `SqliteRepositoriesTest`, `WorkflowModesE2ETest` | `IMPLEMENTED` |
| **NFR-008** | Offline CI testing via `MockAgentAdapter` | `flowpilot-adapters`, `flowpilot-engine`, `flowpilot-cli`, `.github/workflows/ci.yml`, `.github/workflows/dashboard-ci.yml` | `MockAgentAdapterTest`, `FullEngineSimulationTest`, `mvn -B -ntp clean verify`, `FLOWPILOT CI` Run `#6` (`49517883221` on `dev`: `ubuntu-latest` PASS & `windows-latest` PASS), `FLOWPILOT Dashboard CI` Run `#11` (`49514738959`: Linux PASS with `0` symlink skips) | `VERIFIED` (`ci.yml` dual-OS and `dashboard-ci.yml` verified cleanly; `RW-04` waived Checkstyle & accepted Windows `Assumptions` skips) |
| **NFR-009** | Structured Logback JSONL with `runId`/`taskId` MDC | `flowpilot-cli`, `flowpilot-engine` | `LogbackConfigTest`, `DefaultWorkflowEngine` | `IMPLEMENTED` |
| **NFR-010** | Strict Maven reactor module boundaries | Root `pom.xml` + 7 default sub-modules (+ optional `flowpilot-server` via `-Pdashboard`) | `mvn verify` & `mvn -Pdashboard clean verify` (`BanDuplicatePomDependencyVersions` + compiler) | `IMPLEMENTED` |
| **NFR-011** | `>= 500` tasks DAG validation `< 200 ms` | `flowpilot-workspace` | `TaskGraphPerformanceTest` (`500` in-memory `median=9.75 ms`; `500` raw parse+DAG `median=66.43 ms`) | `VERIFIED` (`TASK-093`) |
| **NFR-012** | Process fault isolation for Python bridge & IDE prototype | `flowpilot-adapters`, `python-bridge` | `PythonSdkBridgeAdapterTest`, `AntigravityIdeUiAdapterTest` | `IMPLEMENTED` |

### Phase 10 Packaging, CI/CD & Future Dashboard Traceability

| Deliverable | Task ID | Artifacts / Modules | Verification Evidence | Audit Status |
| :--- | :--- | :--- | :--- | :--- |
| Shaded CLI JAR & OS Launchers | `TASK-101` | `flowpilot-cli/pom.xml`, `bin/flowpilot`, `bin/flowpilot.cmd` | `mvn -B -ntp clean verify`, `FLOWPILOT CI` Run `#6` (`49517883221` Step 6 POSIX `bin/flowpilot` PASS & Step 7 Windows `bin\flowpilot.cmd` PASS), local `bin\flowpilot.cmd` smoke tests | `VERIFIED` (both Linux native `bin/flowpilot` and Windows `bin\flowpilot.cmd` passed in CI and locally) |
| GitHub Actions CI & Release Workflows | `TASK-102` | `.github/workflows/ci.yml`, `.github/workflows/release.yml`, `.github/workflows/dashboard-ci.yml` | YAML validation + `FLOWPILOT CI` Run `#6` (`49517883221`: `ubuntu-latest` PASS, `windows-latest` PASS) + `FLOWPILOT Dashboard CI` Run `#11` (`49514738959` PASS) | `CI_VERIFIED` (`ci.yml` and `dashboard-ci.yml` passing; `release.yml` awaits `RW-06` `v1.0.0` tag) |
| Future Dashboard Read & Control API | `TASK-103`, Phase 3 & Phase 4 (`ui` -> `dev`), `RW-03`–`RW-05` | `WorkflowDashboardFacade`, `flowpilot-server` (`FlowpilotServer`, `ServerConfig`, `ProjectRegistry`, `SecurityFilter`, `RunExecutionSupervisor`, `ExecutionEventHub`, `DashboardService`, `ApiRequestRouter`), `ProjectManager.updateSettings`, `flowpilot-dashboard/`, `.github/workflows/dashboard-ci.yml`, `DOC-207`, `DOC-208`, `DOC-802`, `DOC-803`, `DOC-903`, `dashboard-openapi-contract.yaml` | `WorkflowDashboardFacadeTest`, `ServerConfigAndRegistryTest`, `SecurityFilterTest`, `FlowpilotServerSecurityAndRestTest`, `FlowpilotServerExecutionApprovalSseTest`, `OpenApiContractComplianceTest`, Vitest (`24` tests), `npm audit` (`0` vulnerabilities), Playwright real-backend E2E (`1/1`), `FLOWPILOT Dashboard CI` Run `#11` (`49514738959`) | `IMPLEMENTED_FULL_STACK` (`flowpilot-server` REST+SSE backend under `-Pdashboard` and Phase 4 React/Vite frontend in `flowpilot-dashboard/` verified on `dev`; `1` OS-symlink test skipped on unprivileged Windows, executed with `0` skips on Linux CI) |

### Pending / Remaining Downstream Tasks

- `TASK-094` (`COMPLETED`, `MANUAL`): Approved by Project Owner / Maintainer on `2026-12-14` (`README.md`, `CHANGELOG.md`, `DOC-105` synchronized; `187` relative links verified with `0` broken).
- `TASK-104` (`PENDING`, `MANUAL`): Final v1.0.0 release verification and maintainer sign-off (ready for release preparation/execution review).

---

## Related Documents

- [Functional Requirements](01-FUNCTIONAL-REQUIREMENTS.md)
- [Non-Functional Requirements](02-NON-FUNCTIONAL-REQUIREMENTS.md)
- [Development Phases and Implementation Plan](../06-development/03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [Component Architecture](../02-architecture/02-COMPONENT-ARCHITECTURE.md)
- [Testing Strategy (DOC-701)](../07-testing/01-TESTING-STRATEGY.md)
- [Dashboard Server Runbook (DOC-802)](../08-operations/02-DASHBOARD-SERVER-RUNBOOK.md)
- [Dashboard CI/CD Runbook (DOC-803)](../08-operations/03-DASHBOARD-CI-CD-RUNBOOK.md)
- [Dashboard API Contract (DOC-207)](../02-architecture/07-DASHBOARD-API-CONTRACT.md)
- [Dashboard Frontend Architecture (DOC-208)](../02-architecture/08-DASHBOARD-FRONTEND-ARCHITECTURE.md)
- [Release Strategy (DOC-901)](../09-release/01-RELEASE-STRATEGY.md)
- [Dashboard Frontend Runbook (DOC-903)](../09-release/DASHBOARD-FRONTEND-RUNBOOK.md)
- [Dashboard OpenAPI Contract](../09-release/dashboard-openapi-contract.yaml)
