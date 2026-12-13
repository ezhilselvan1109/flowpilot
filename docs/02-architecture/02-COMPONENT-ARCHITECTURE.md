# கூறு கட்டிடக்கலை — 16 Core Modules (Component Architecture)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT 16 கூறுகளின் விரிவான கட்டிடக்கலை  
**ஆவண எண் (Document ID):** DOC-202  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT framework-இன் கட்டாயமாக வரையறுக்கப்பட வேண்டிய **16 Java modules/components** ஒவ்வொன்றின் பொறுப்பு, உள்ளீடு, வெளியீடு, சார்புநிலைகள், Java interfaces, முக்கிய domain entities, தோல்வி நிலைகள், மற்றும் சோதனைத் தேவைகளை implementation-ready தரத்தில் வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

இந்த ஆவணம் Phase 01 முதல் Phase 09 வரை செயல்படுத்தப்படும் அனைத்து 16 கூறுகளுக்கும் பொருந்தும்.

---

## 1. Project Management (`dev.flowpilot.workspace.project`)
- **Responsibility:** `.flowpilot/project.yaml` கோப்பைப் படித்து validate செய்து, workspace root, active rules, default execution mode, மற்றும் project metadata-வை நிர்வகித்தல்.
- **Input:** Workspace directory `Path`, `.flowpilot/project.yaml`.
- **Output:** Validated `ProjectConfig` record.
- **Dependencies:** `flowpilot-domain`, Jackson YAML parser.
- **Interfaces:** `ProjectManager { ProjectConfig loadProject(Path root); ProjectConfig initProject(Path root, ProjectInitOptions opts); }`
- **Main Domain Entities:** `ProjectConfig`, `ProjectMetadata`, `WorkspacePaths`.
- **Failure Conditions:** Missing `.flowpilot/project.yaml`, invalid YAML schema, workspace path traversal outside root.
- **Testing Requirements:** Valid/invalid YAML fixtures, missing config exception tests, path normalization tests (Windows/POSIX).

## 2. Document Management (`dev.flowpilot.workspace.document`)
- **Responsibility:** திட்ட விவரக்குறிப்பு ஆவணங்கள், rules (`.flowpilot/rules/*.md`), மற்றும் templates (`.flowpilot/templates/*.md`) ஆகியவற்றை அட்டவணைப்படுத்தி SHA-256 checksum மூலம் மாற்றங்களைக் கண்காணித்தல்.
- **Input:** Project root, configured doc/rule directories.
- **Output:** `DocumentCatalog`, `RuleSet`, `TemplateContent`.
- **Dependencies:** `flowpilot-domain`, `ProjectManager`.
- **Interfaces:** `DocumentManager { DocumentCatalog indexDocuments(Path root); List<RuleDocument> loadActiveRules(Path root); String loadTemplate(String templateName); }`
- **Main Domain Entities:** `DocumentRecord`, `RuleDocument`, `TemplateDefinition`.
- **Failure Conditions:** Unreadable file encoding, missing referenced rule/template, stale checksum mismatch.
- **Testing Requirements:** Checksum stability tests, missing template fallback/error tests, UTF-8 Tamil+English round-trip tests.

## 3. Task Management (`dev.flowpilot.workspace.task`)
- **Responsibility:** `tasks/phase-XX/*.md` கோப்புகளில் உள்ள YAML frontmatter மற்றும் Markdown பிரிவுகளை parse செய்து, `TaskGraph` (DAG) உருவாக்கி circular dependency மற்றும் missing reference-களைக் கண்டறிதல்.
- **Input:** `tasks/` directory path.
- **Output:** Ordered `TaskGraph` (DAG) மற்றும் `List<TaskDefinition>`.
- **Dependencies:** `flowpilot-domain`, `DocumentManager`.
- **Interfaces:** `TaskManager { TaskGraph loadTaskGraph(Path tasksDir); TaskDefinition parseTaskFile(Path taskFile); ValidationResult validateDag(TaskGraph graph); }`
- **Main Domain Entities:** `TaskDefinition`, `TaskId`, `TaskGraph`, `AcceptanceCriterion`.
- **Failure Conditions:** Duplicate `TaskId`, circular dependency (`A -> B -> A`), missing dependency ID, malformed frontmatter.
- **Testing Requirements:** Kahn's topological sort tests, cycle detection tests, malformed frontmatter parser tests.

## 4. Workflow Engine (`dev.flowpilot.engine.workflow`)
- **Responsibility:** Workflow YAML-ஐப் படித்து, task-களை சார்புநிலை வரிசைப்படி இயக்கி, state transitions, timeout, pause/resume/stop, conditional transitions, மற்றும் duplicate submission protection-ஐ நிர்வகித்தல்.
- **Input:** `WorkflowDefinition`, `TaskGraph`, `RunRequest`.
- **Output:** `WorkflowRunResult`, updated task states & checkpoints.
- **Dependencies:** `ExecutionStateManager`, `ApprovalManager`, `PromptEngine`, `AgentRouter`, `VerificationEngine`, `RetryAndRecoveryEngine`.
- **Interfaces:** `WorkflowEngine { WorkflowRun start(RunRequest req); WorkflowRun resume(RunId runId); void pause(RunId runId); void stop(RunId runId); }`
- **Main Domain Entities:** `WorkflowDefinition`, `WorkflowRun`, `ExecutionMode`, `TransitionRule`.
- **Failure Conditions:** Invalid state transition, active lease collision (duplicate run), unrecoverable agent timeout.
- **Testing Requirements:** State-machine transition matrix tests, pause/resume/stop tests, concurrent lease lock tests.

## 5. Prompt Engine (`dev.flowpilot.prompt`)
- **Responsibility:** `TaskDefinition`, project rules, முந்தைய task சுருக்கம், மற்றும் முந்தைய தோல்வி logs ஆகியவற்றை இணைத்து token budget-க்குள் deterministic prompt உருவாக்குதல்.
- **Input:** `TaskDefinition`, `PromptContext` (rules, previous outputs, retry failure logs), `TokenBudget`.
- **Output:** `RenderedPrompt` (text + SHA-256 prompt hash + token estimate).
- **Dependencies:** `flowpilot-domain`, `DocumentManager`.
- **Interfaces:** `PromptEngine { RenderedPrompt render(TaskDefinition task, PromptContext ctx); }`
- **Main Domain Entities:** `RenderedPrompt`, `PromptTemplate`, `PromptContext`, `TokenBudget`.
- **Failure Conditions:** Missing required template variable, context overflow beyond hard token limit.
- **Testing Requirements:** Golden snapshot tests, deterministic hash tests, budget truncation priority tests.

## 6. Agent Router (`dev.flowpilot.engine.router`)
- **Responsibility:** பணியின் தேவைகள் (`execution_mode`, streaming, sandbox, preferred provider) அடிப்படையில் பதிவு செய்யப்பட்ட `AgentAdapter`-களில் தகுந்ததைத் தேர்ந்தெடுத்து request-ஐ அனுப்பி timeout-ஐக் கண்காணித்தல்.
- **Input:** `ExecutionRequest`, `RoutingPolicy`.
- **Output:** `ExecutionHandle`, `AgentResult`.
- **Dependencies:** `flowpilot-domain`, registered `List<AgentAdapter>`.
- **Interfaces:** `AgentRouter { AgentAdapter selectAdapter(RoutingCriteria criteria); AgentResult execute(ExecutionRequest req); void cancel(ExecutionHandle handle); }`
- **Main Domain Entities:** `RoutingCriteria`, `AdapterCapabilities`, `ExecutionRequest`, `AgentResult`.
- **Failure Conditions:** No healthy adapter matching required capabilities, adapter initialization failure, timeout exceeded.
- **Testing Requirements:** Capability matching tests, fallback routing tests, cancellation propagation tests.

## 7. Antigravity CLI Adapter (`dev.flowpilot.adapters.antigravity.cli`)
- **Responsibility:** `agy` CLI-யின் headless mode (`-p`, `--output-format stream-json/json`, `--conversation`) வழியாக prompt-ஐ child process மூலம் இயக்கி, stdout NDJSON நிகழ்வுகளையும் exit code-களையும் `AgentResult` ஆக மாற்றுதல். *(குறிப்பு: உள்ளூர் `agy` binary சரிபார்ப்பு Phase 06-இல் உறுதிப்படுத்தப்படும்).*
- **Input:** `ExecutionRequest` (prompt, workspace, timeout, model, sandbox flags).
- **Output:** `AgentResult` (response text, stream events, token usage, exit status).
- **Dependencies:** `flowpilot-domain`, `ProcessBuilder` / OS subprocess management.
- **Interfaces:** Implements `AgentAdapter`.
- **Main Domain Entities:** `CliInvocationConfig`, `StreamJsonEvent`, `CliExecutionHandle`.
- **Failure Conditions:** `agy` binary not found (`ENOENT`), authentication error, non-zero exit code, malformed JSON output, hang/timeout.
- **Testing Requirements:** Contract tests using simulated CLI script/stub process, NDJSON parser unit tests, timeout kill-tree tests.

## 8. Antigravity IDE UI Adapter (`dev.flowpilot.adapters.antigravity.ide`)
- **Responsibility:** Antigravity IDE UI-க்குப் prompt அனுப்பும் **experimental / optional** adapter. அதிகாரப்பூர்வ external UI automation API இல்லாததால் (`UNVERIFIED`), feature flag மூலம் மட்டுமே இயக்கப்படும்.
- **Input:** `ExecutionRequest`, IDE window/endpoint config.
- **Output:** `AgentResult` அல்லது `UnsupportedOperationException` / fallback signal.
- **Dependencies:** `flowpilot-domain`, experimental OS/CDP driver (Phase 06 spike-க்குப் பிறகு).
- **Interfaces:** Implements `AgentAdapter`.
- **Main Domain Entities:** `IdeSessionTarget`, `UiAutomationResult`.
- **Failure Conditions:** IDE window not found, UI selector drift, focus loss, blocked prompt injection.
- **Testing Requirements:** Capability advertisement test (`isExperimental() == true`), graceful failure & fallback to CLI tests.

## 9. Optional Python SDK Bridge (`dev.flowpilot.adapters.pythonbridge`)
- **Responsibility:** `google-antigravity` Python SDK-ஐ தனி child process (`python -m flowpilot_sdk_bridge`) வழியாக stdin/stdout NDJSON (அல்லது local loopback HTTP) மூலம் அழைத்து, `Agent.chat()` streaming மற்றும் `ChatResponse.cancel()` ஆகியவற்றை Java-க்கு வழங்குதல்.
- **Input:** `ExecutionRequest` serialized as JSON IPC message.
- **Output:** Streaming `AgentEvent` & final `AgentResult` from Python worker.
- **Dependencies:** `flowpilot-domain`, external Python 3.10+ & `google-antigravity` package.
- **Interfaces:** Implements `AgentAdapter` (`PythonSdkBridgeAdapter`) + IPC protocol `BridgeTransport`.
- **Main Domain Entities:** `IpcCommand`, `IpcEvent`, `BridgeProcessHealth`.
- **Failure Conditions:** Python interpreter missing, `google-antigravity` package not installed, broken pipe/EOF, missing `GEMINI_API_KEY`.
- **Testing Requirements:** Mock Python echo-worker IPC integration test, malformed IPC frame recovery test, worker crash handling test.

## 10. Verification Engine (`dev.flowpilot.engine.verification`)
- **Responsibility:** AI agent பணி முடிந்ததாகக் கூறிய பிறகு, expected files, `Verification Commands` (exit code 0), git diff constraints, மற்றும் output markers ஆகியவற்றைச் சுயாதீனமாக இயக்கி `VerificationReport` உருவாக்குதல்.
- **Input:** `TaskDefinition` (acceptance criteria, expected files, verification commands), workspace `Path`.
- **Output:** `VerificationReport` (`PASSED` / `FAILED`, check-by-check evidence, captured stdout/stderr).
- **Dependencies:** `flowpilot-domain`, `SecurityPolicyEnforcer`.
- **Interfaces:** `VerificationEngine { VerificationReport verify(TaskDefinition task, Path workspace); }`
- **Main Domain Entities:** `VerificationCheck`, `VerificationResult`, `VerificationReport`, `Verifier`.
- **Failure Conditions:** Command returns non-zero exit code, verification command times out, expected file missing or empty, disallowed command blocked.
- **Testing Requirements:** Composite verifier tests (FileExistsVerifier, CommandVerifier, GitDiffVerifier), command timeout tests.

## 11. Approval Manager (`dev.flowpilot.engine.approval`)
- **Responsibility:** `MANUAL`, `AUTOMATIC`, `HYBRID` கொள்கைகளின் அடிப்படையில் பணிக்கு மனித ஒப்புதல் தேவையா எனத் தீர்மானித்து, ஒப்புதல்/நிராகரிப்பு/prompt திருத்தங்களை நிர்வகித்தல்.
- **Input:** `TaskDefinition`, `WorkflowPolicy`, `RenderedPrompt`.
- **Output:** `ApprovalDecision` (`APPROVED`, `REJECTED`, `MODIFIED`, `AUTO_APPROVED`).
- **Dependencies:** `flowpilot-domain`, `ExecutionStateManager`, `ApprovalChannel` (CLI / future API).
- **Interfaces:** `ApprovalManager { boolean requiresApproval(TaskDefinition task, WorkflowDefinition wf); ApprovalDecision requestApproval(ApprovalRequest req); }`
- **Main Domain Entities:** `ApprovalPolicy`, `ApprovalRequest`, `ApprovalDecision`.
- **Failure Conditions:** Approval timeout, invalid state for approval, channel disconnected.
- **Testing Requirements:** Policy decision matrix tests (`MANUAL` vs `AUTOMATIC` vs `HYBRID`), approve/reject state tests.

## 12. Retry and Recovery Engine (`dev.flowpilot.engine.recovery`)
- **Responsibility:** Verification அல்லது Adapter தோல்விகளுக்குப் பிறகு `max_retries` மற்றும் backoff கொள்கையைப் பயன்படுத்தி மறுமுயற்சி திட்டமிடுதல்; retries தீர்ந்தால் `PAUSED_FOR_INTERVENTION` நிலைக்கு மாற்றுதல்.
- **Input:** `TaskExecutionAttempt`, `VerificationReport` / `AdapterException`, `RetryPolicy`.
- **Output:** `RecoveryAction` (`RETRY_WITH_CONTEXT`, `PAUSE_FOR_INTERVENTION`, `ABORT`).
- **Dependencies:** `flowpilot-domain`, `ExecutionStateManager`.
- **Interfaces:** `RetryAndRecoveryEngine { RecoveryAction evaluateFailure(TaskRunState state, FailureDetails failure); }`
- **Main Domain Entities:** `RetryPolicy`, `BackoffStrategy`, `FailureDetails`, `RecoveryAction`.
- **Failure Conditions:** Non-retryable security violation, retry budget exhausted.
- **Testing Requirements:** Exponential backoff calculation tests, retry exhaustion transition tests, non-retryable error classification tests.

## 13. Execution State Manager (`dev.flowpilot.persistence.state`)
- **Responsibility:** Workflow மற்றும் Task நிலை மாற்றங்களை (`TaskStatus`) validate செய்து, SQLite checkpoint, active lease lock, மற்றும் idempotency key ஆகியவற்றை atomic ஆகப் புதுப்பித்தல்.
- **Input:** `RunId`, `TaskId`, `TaskStatus` transition, checkpoint payload.
- **Output:** Persisted `TaskRunState` & `WorkflowCheckpoint`.
- **Dependencies:** `flowpilot-domain`, `PersistenceLayer`.
- **Interfaces:** `ExecutionStateManager { void transitionTask(RunId runId, TaskId taskId, TaskStatus to, String reason); Optional<WorkflowCheckpoint> loadLatestCheckpoint(RunId runId); boolean acquireIdempotencyLock(String key); }`
- **Main Domain Entities:** `TaskStatus`, `TaskRunState`, `WorkflowCheckpoint`, `IdempotencyRecord`.
- **Failure Conditions:** Illegal state transition (`PENDING -> COMPLETED` directly), duplicate idempotency key conflict, SQLite lock timeout.
- **Testing Requirements:** Illegal transition rejection tests, concurrent lock acquisition tests, crash-recovery state reconstruction tests.

## 14. Persistence Layer (`dev.flowpilot.persistence.sqlite`)
- **Responsibility:** SQLite database இணைப்பு மேலாண்மை (WAL mode), schema migrations, மற்றும் `runs`, `task_executions`, `prompts`, `verifications`, `approvals`, `audit_events` அட்டவணைகளுக்கான repository CRUD செயல்பாடுகள்.
- **Input:** Domain state objects, SQL migration scripts.
- **Output:** Persisted rows & query projections.
- **Dependencies:** `flowpilot-domain`, SQLite JDBC driver (`xerial/sqlite-jdbc`).
- **Interfaces:** `RunRepository`, `TaskExecutionRepository`, `AuditEventRepository`, `MigrationRunner`.
- **Main Domain Entities:** Database DTOs / Entities mapped cleanly to `flowpilot-domain` records.
- **Failure Conditions:** Corrupt SQLite file, disk full, schema version mismatch, SQL constraint violation.
- **Testing Requirements:** In-memory & temp-file SQLite migration tests, transaction rollback tests, WAL concurrent read/write tests.

## 15. Logging and Reporting (`dev.flowpilot.reporting`)
- **Responsibility:** `runId` / `taskId` correlation உடன் கட்டமைக்கப்பட்ட logs (SLF4J + Logback), secret redaction filter, immutable audit trail, மற்றும் Markdown/JSON run அறிக்கைகளை உருவாக்குதல்.
- **Input:** `WorkflowRun`, `AuditEvent` stream, log messages.
- **Output:** Redacted log files, `RunReport` (Markdown/JSON).
- **Dependencies:** `flowpilot-domain`, `PersistenceLayer`.
- **Interfaces:** `AuditLogger`, `SecretRedactor`, `ReportGenerator { String generateMarkdownReport(RunId runId); String generateJsonReport(RunId runId); }`.
- **Main Domain Entities:** `AuditEvent`, `RunSummaryReport`, `RedactionRule`.
- **Failure Conditions:** Report template error, log directory unwritable.
- **Testing Requirements:** Secret redaction regex tests (API keys, Bearer tokens), Markdown/JSON report snapshot tests.

## 16. CLI Interface (`dev.flowpilot.cli`)
- **Responsibility:** பயனருக்கு `flowpilot` கட்டளை வரி இடைமுகத்தை (`init`, `validate`, `plan`, `run`, `status`, `approve`, `pause`, `resume`, `stop`, `verify`, `report`) வழங்குதல் மற்றும் exit code-களைத் தரப்படுத்துதல்.
- **Input:** CLI arguments, flags, environment variables, interactive stdin.
- **Output:** Formatted terminal output, standardized exit codes (`0` success, `1` verification/task fail, `2` config error, `3` paused for approval/intervention).
- **Dependencies:** Picocli, `WorkflowEngine`, `ProjectManager`, `TaskManager`, `ReportGenerator`.
- **Interfaces:** `FlowpilotCliCommand` subcommands implementing `Callable<Integer>`.
- **Main Domain Entities:** CLI command options, `ExitCode` enum.
- **Failure Conditions:** Unknown command/flag, missing required argument, running workflow conflict.
- **Testing Requirements:** Picocli command parsing tests, mocked engine CLI output & exit code verification tests.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கணினி கட்டிடக்கலை](01-SYSTEM-ARCHITECTURE.md)
- [Domain Models](03-DOMAIN-MODELS.md)
- [தரவு ஓட்டம் (Data Flow)](04-DATA-FLOW.md)
- [தரவுத்தள வடிவமைப்பு (SQLite)](05-DATABASE-DESIGN.md)
