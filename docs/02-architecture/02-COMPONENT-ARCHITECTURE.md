# Component Architecture — 16 Core Modules

**Document ID:** DOC-202  
**Version:** 1.1.0  

---

## Purpose

This document specifies the responsibility, inputs, outputs, dependencies, Java interfaces, primary domain entities, failure conditions, and testing requirements for each of the **16 required FLOWPILOT modules/components**.

## Scope

Applies to all 16 components implemented across Phase 01 through Phase 09.

---

## 1. Project Management (`dev.flowpilot.workspace.project`)
- **Responsibility:** Parse and validate `.flowpilot/project.yaml`, manage workspace root boundaries, active rules, default execution mode, and project initialization.
- **Input:** Workspace directory `Path`, `.flowpilot/project.yaml`.
- **Output:** Validated `ProjectConfig` record.
- **Dependencies:** `flowpilot-domain`, Jackson YAML parser.
- **Interfaces:** `ProjectManager { ProjectConfig loadProject(Path root); ProjectConfig initProject(Path root, ProjectInitOptions opts); }`
- **Main Domain Entities:** `ProjectConfig`, `ProjectMetadata`, `WorkspacePaths`.
- **Failure Conditions:** Missing `.flowpilot/project.yaml`, invalid YAML schema, workspace path traversal outside root.
- **Testing Requirements:** Valid/invalid YAML fixtures, missing config exception tests, cross-platform path normalization tests (Windows/POSIX).

## 2. Document Management (`dev.flowpilot.workspace.document`)
- **Responsibility:** Index project specifications, active rules (`.flowpilot/rules/*.md`), and templates (`.flowpilot/templates/*.md`), tracking changes via SHA-256 checksums.
- **Input:** Project root, configured document and rule directories.
- **Output:** `DocumentCatalog`, `RuleSet`, `TemplateContent`.
- **Dependencies:** `flowpilot-domain`, `ProjectManager`.
- **Interfaces:** `DocumentManager { DocumentCatalog indexDocuments(Path root); List<RuleDocument> loadActiveRules(Path root); String loadTemplate(String templateName); }`
- **Main Domain Entities:** `DocumentRecord`, `RuleDocument`, `TemplateDefinition`.
- **Failure Conditions:** Unreadable file encoding, missing referenced rule or template, checksum mismatch.
- **Testing Requirements:** Checksum stability tests, missing template error tests, UTF-8 text round-trip tests.

## 3. Task Management (`dev.flowpilot.workspace.task`)
- **Responsibility:** Parse YAML frontmatter and Markdown sections in `tasks/phase-XX/*.md`, construct the `TaskGraph` (DAG), and detect circular dependencies and missing task references.
- **Input:** `tasks/` directory path.
- **Output:** Ordered `TaskGraph` (DAG) and `List<TaskDefinition>`.
- **Dependencies:** `flowpilot-domain`, `DocumentManager`.
- **Interfaces:** `TaskManager { TaskGraph loadTaskGraph(Path tasksDir); TaskDefinition parseTaskFile(Path taskFile); ValidationResult validateDag(TaskGraph graph); }`
- **Main Domain Entities:** `TaskDefinition`, `TaskId`, `TaskGraph`, `AcceptanceCriterion`.
- **Failure Conditions:** Duplicate `TaskId`, circular dependency (`A -> B -> A`), missing dependency ID, malformed frontmatter.
- **Testing Requirements:** Kahn's topological sort tests, cycle detection tests, malformed frontmatter parser tests.

## 4. Workflow Engine (`dev.flowpilot.engine.workflow`)
- **Responsibility:** Parse workflow YAML definitions, orchestrate task execution in dependency order, enforce state transitions, timeouts, pause/resume/stop, conditional transitions, and duplicate submission protection.
- **Input:** `WorkflowDefinition`, `TaskGraph`, `RunRequest`.
- **Output:** `WorkflowRunResult`, updated task states, and checkpoints.
- **Dependencies:** `ExecutionStateManager`, `ApprovalManager`, `PromptEngine`, `AgentRouter`, `VerificationEngine`, `RetryAndRecoveryEngine`.
- **Interfaces:** `WorkflowEngine { WorkflowRun start(RunRequest req); WorkflowRun resume(RunId runId); void pause(RunId runId); void stop(RunId runId); }`
- **Main Domain Entities:** `WorkflowDefinition`, `WorkflowRun`, `ExecutionMode`, `TransitionRule`.
- **Failure Conditions:** Illegal state transition, active lease collision (duplicate run), unrecoverable agent timeout.
- **Testing Requirements:** State-machine transition matrix tests, pause/resume/stop tests, concurrent lease lock tests.

## 5. Prompt Engine (`dev.flowpilot.prompt`)
- **Responsibility:** Assemble deterministic, token-budgeted prompts from `TaskDefinition`, active rules, completed dependency summaries, and prior failure logs.
- **Input:** `TaskDefinition`, `PromptContext` (rules, previous outputs, retry failure logs), `TokenBudget`.
- **Output:** `RenderedPrompt` (content + SHA-256 prompt hash + estimated token count).
- **Dependencies:** `flowpilot-domain`, `DocumentManager`.
- **Interfaces:** `PromptEngine { RenderedPrompt render(TaskDefinition task, PromptContext ctx); }`
- **Main Domain Entities:** `RenderedPrompt`, `PromptTemplate`, `PromptContext`, `TokenBudget`.
- **Failure Conditions:** Missing required template variable, `P0` context overflow beyond hard token budget.
- **Testing Requirements:** Golden snapshot tests, deterministic hash tests, priority-based budget truncation tests.

## 6. Agent Router (`dev.flowpilot.engine.router`)
- **Responsibility:** Select a healthy `AgentAdapter` matching task requirements (`execution_mode`, streaming, sandbox, preferred provider), dispatch execution requests, and propagate cancellations/timeouts.
- **Input:** `ExecutionRequest`, `RoutingPolicy`.
- **Output:** `ExecutionHandle`, `AgentResult`.
- **Dependencies:** `flowpilot-domain`, registered `List<AgentAdapter>`.
- **Interfaces:** `AgentRouter { AgentAdapter selectAdapter(RoutingCriteria criteria); AgentResult execute(ExecutionRequest req); void cancel(ExecutionHandle handle); }`
- **Main Domain Entities:** `RoutingCriteria`, `AdapterCapabilities`, `ExecutionRequest`, `AgentResult`.
- **Failure Conditions:** No healthy adapter matching required capabilities, adapter initialization failure, timeout exceeded.
- **Testing Requirements:** Capability matching tests, fallback routing tests, cancellation propagation tests.

## 7. Antigravity CLI Adapter (`dev.flowpilot.adapters.antigravity.cli`)
- **Responsibility:** Invoke `agy` CLI headless mode (`-p`, `--output-format stream-json/json`, `--conversation`) via child process, stream NDJSON stdout events, and map exit status into `AgentResult`. *(Note: local `agy` binary flags and exact NDJSON schema are `UNVERIFIED` until Phase 06 spike `TASK-061`).*
- **Input:** `ExecutionRequest` (prompt, workspace, timeout, model, sandbox flags).
- **Output:** `AgentResult` (response text, stream events, token usage, exit status).
- **Dependencies:** `flowpilot-domain`, `ProcessBuilder` / OS subprocess management.
- **Interfaces:** Implements `AgentAdapter`.
- **Main Domain Entities:** `CliInvocationConfig`, `StreamJsonEvent`, `CliExecutionHandle`.
- **Failure Conditions:** `agy` binary not found (`ENOENT`), authentication failure, non-zero exit code, malformed JSON output, hang/timeout.
- **Testing Requirements:** Contract tests using simulated CLI stub scripts, NDJSON parser unit tests, timeout process-tree termination tests.

## 8. Antigravity IDE UI Adapter (`dev.flowpilot.adapters.antigravity.ide`)
- **Responsibility:** **Experimental / optional** adapter targeting Antigravity IDE UI interaction. Because no official external UI automation API is documented (`UNVERIFIED`), it remains disabled by default behind an explicit experimental opt-in flag.
- **Input:** `ExecutionRequest`, IDE window/session configuration.
- **Output:** `AgentResult` or explicit `UnsupportedOperationException` / fallback signal.
- **Dependencies:** `flowpilot-domain`, experimental OS/CDP driver (pending Phase 06 spike `TASK-064`).
- **Interfaces:** Implements `AgentAdapter`.
- **Main Domain Entities:** `IdeSessionTarget`, `UiAutomationResult`.
- **Failure Conditions:** IDE window not found, UI selector drift, focus loss, blocked prompt injection.
- **Testing Requirements:** Capability advertisement test (`experimental() == true`), graceful failure and fallback-to-CLI tests.

## 9. Optional Python SDK Bridge (`dev.flowpilot.adapters.pythonbridge`)
- **Responsibility:** Launch and communicate with an isolated Python child process (`python -m flowpilot_sdk_bridge`) over stdin/stdout NDJSON (or local loopback) wrapping the `google-antigravity` Python SDK (`Agent.chat()`, `ChatResponse.cancel()`, `UsageMetadata`).
- **Input:** `ExecutionRequest` serialized as JSON IPC commands.
- **Output:** Streaming `AgentEvent` messages and final `AgentResult` from the Python worker.
- **Dependencies:** `flowpilot-domain`, external Python 3.10+ and `google-antigravity` package.
- **Interfaces:** Implements `AgentAdapter` (`PythonSdkBridgeAdapter`) + IPC protocol `BridgeTransport`.
- **Main Domain Entities:** `IpcCommand`, `IpcEvent`, `BridgeProcessHealth`.
- **Failure Conditions:** Python interpreter missing, `google-antigravity` package not installed, broken pipe/EOF, missing `GEMINI_API_KEY`.
- **Testing Requirements:** Mock Python echo-worker IPC integration test, malformed IPC frame recovery test, worker crash handling test.

## 10. Verification Engine (`dev.flowpilot.engine.verification`)
- **Responsibility:** Independently verify expected files, `# Verification Commands` (exit code `0`), workspace boundary rules, and output checks after an agent finishes, producing a `VerificationReport`.
- **Input:** `TaskDefinition` (acceptance criteria, expected files, verification commands), workspace `Path`.
- **Output:** `VerificationReport` (`PASSED` / `FAILED`, check-by-check evidence, redacted stdout/stderr).
- **Dependencies:** `flowpilot-domain`, `SecurityPolicyEnforcer`.
- **Interfaces:** `VerificationEngine { VerificationReport verify(TaskDefinition task, Path workspace); }`
- **Main Domain Entities:** `VerificationCheck`, `VerificationResult`, `VerificationReport`, `Verifier`.
- **Failure Conditions:** Non-zero command exit code, verification timeout, expected file missing or empty, disallowed command blocked.
- **Testing Requirements:** Composite verifier tests (`FileExistsVerifier`, `CommandVerifier`, `GitDiffVerifier`), command timeout tests.

## 11. Approval Manager (`dev.flowpilot.engine.workflow`)
- **Responsibility:** Evaluate whether human approval is required under `MANUAL`, `AUTOMATIC`, or `HYBRID` policies and manage approve/reject/edit-prompt decisions.
- **Input:** `TaskDefinition`, `WorkflowPolicy`, `RenderedPrompt`.
- **Output:** `ApprovalDecision` (`APPROVED`, `REJECTED`, `MODIFIED`, `AUTO_APPROVED`).
- **Dependencies:** `flowpilot-domain`, `ExecutionStateManager`, `ApprovalChannel` (CLI / future API).
- **Interfaces:** `ApprovalManager { boolean requiresApproval(TaskDefinition task, WorkflowDefinition wf); ApprovalDecision requestApproval(ApprovalRequest req); }`
- **Main Domain Entities:** `ApprovalPolicy`, `ApprovalRequest`, `ApprovalDecision`.
- **Failure Conditions:** Approval timeout, invalid task state for approval, disconnected channel.
- **Testing Requirements:** Policy decision matrix tests (`MANUAL` vs `AUTOMATIC` vs `HYBRID`), approve/reject state tests.

## 12. Retry and Recovery Engine (`dev.flowpilot.engine.recovery`)
- **Responsibility:** Evaluate verification or adapter failures against `max_retries` and backoff policy, scheduling `RETRYING -> RUNNING` or transitioning to `PAUSED_FOR_INTERVENTION` when retries are exhausted.
- **Input:** `TaskExecutionAttempt`, `VerificationReport` / `AdapterException`, `RetryPolicy`.
- **Output:** `RecoveryAction` (`RETRY_WITH_CONTEXT`, `PAUSE_FOR_INTERVENTION`, `ABORT`).
- **Dependencies:** `flowpilot-domain`, `ExecutionStateManager`.
- **Interfaces:** `RetryAndRecoveryEngine { RecoveryAction evaluateFailure(TaskRunState state, FailureDetails failure); }`
- **Main Domain Entities:** `RetryPolicy`, `BackoffStrategy`, `FailureDetails`, `RecoveryAction`.
- **Failure Conditions:** Non-retryable security violation, retry budget exhausted.
- **Testing Requirements:** Exponential backoff calculation tests, retry exhaustion transition tests, non-retryable error classification tests.

## 13. Execution State Manager (`dev.flowpilot.persistence.state`)
- **Responsibility:** Validate legal `TaskStatus` state transitions, persist atomic SQLite checkpoints, and enforce active run lease locks and attempt idempotency keys.
- **Input:** `RunId`, `TaskId`, `TaskStatus` transition, checkpoint payload.
- **Output:** Persisted `TaskRunState` and `WorkflowCheckpoint`.
- **Dependencies:** `flowpilot-domain`, `PersistenceLayer`.
- **Interfaces:** `ExecutionStateManager { void transitionTask(RunId runId, TaskId taskId, TaskStatus to, String reason); Optional<WorkflowCheckpoint> loadLatestCheckpoint(RunId runId); boolean acquireIdempotencyLock(String key); }`
- **Main Domain Entities:** `TaskStatus`, `TaskRunState`, `WorkflowCheckpoint`, `IdempotencyRecord`.
- **Failure Conditions:** Illegal state transition (`PENDING -> COMPLETED` directly), duplicate idempotency key conflict, SQLite lock timeout.
- **Testing Requirements:** Illegal transition rejection tests, concurrent lock acquisition tests, crash-recovery state reconstruction tests.

## 14. Persistence Layer (`dev.flowpilot.persistence.sqlite`)
- **Responsibility:** Manage SQLite connections (WAL mode), run versioned schema migrations, and implement CRUD/query repositories for `workflow_runs`, `task_executions`, `execution_attempts`, `verification_reports`, `approval_records`, and `audit_events`.
- **Input:** Domain state objects, SQL migration scripts.
- **Output:** Persisted rows and query projections.
- **Dependencies:** `flowpilot-domain`, SQLite JDBC driver (`xerial/sqlite-jdbc`).
- **Interfaces:** `RunRepository`, `TaskExecutionRepository`, `AuditEventRepository`, `MigrationRunner`.
- **Main Domain Entities:** Relational SQLite mappings cleanly converted to/from `flowpilot-domain` records.
- **Failure Conditions:** Corrupt SQLite database, disk full, schema version mismatch, SQL constraint violation.
- **Testing Requirements:** In-memory and temp-file SQLite migration tests, transaction rollback tests, WAL concurrent read/write tests.

## 15. Logging and Reporting (`dev.flowpilot.reporting`)
- **Responsibility:** Emit structured SLF4J/Logback logs correlated with `runId`/`taskId`, enforce `SecretRedactor` filtering, record immutable audit trails, and generate Markdown/JSON run reports.
- **Input:** `WorkflowRun`, `AuditEvent` stream, log messages.
- **Output:** Redacted log files, `RunReport` (Markdown/JSON).
- **Dependencies:** `flowpilot-domain`, `PersistenceLayer`.
- **Interfaces:** `AuditLogger`, `SecretRedactor`, `ReportGenerator { String generateMarkdownReport(RunId runId); String generateJsonReport(RunId runId); }`.
- **Main Domain Entities:** `AuditEvent`, `RunSummaryReport`, `RedactionRule`.
- **Failure Conditions:** Report template error, unwritable log directory.
- **Testing Requirements:** Secret redaction regex tests (API keys, bearer tokens), Markdown/JSON report snapshot tests.

## 16. CLI Interface (`dev.flowpilot.cli`)
- **Responsibility:** Provide the `flowpilot` command-line interface (`init`, `validate`, `plan`, `run`, `status`, `approve`, `pause`, `resume`, `stop`, `verify`, `report`) and standardized exit codes.
- **Input:** CLI arguments, flags, environment variables, interactive `stdin`.
- **Output:** Formatted terminal output and exit codes (`0` success, `1` task/verification failure, `2` configuration error, `3` paused for approval or intervention).
- **Dependencies:** Picocli, `WorkflowEngine`, `ProjectManager`, `TaskManager`, `ReportGenerator`.
- **Interfaces:** `FlowpilotCliCommand` subcommands implementing `Callable<Integer>`.
- **Main Domain Entities:** CLI command options, `ExitCode` enum.
- **Failure Conditions:** Unknown command or flag, missing required argument, conflicting active workflow lease.
- **Testing Requirements:** Picocli command parsing tests, mocked engine CLI output and exit code verification tests.

---

## Related Documents

- [System Architecture](01-SYSTEM-ARCHITECTURE.md)
- [Domain Models](03-DOMAIN-MODELS.md)
- [Data Flow Architecture](04-DATA-FLOW.md)
- [Database Design (SQLite)](05-DATABASE-DESIGN.md)
