# Antigravity CLI and Python SDK Integration

**Document ID:** DOC-402  
**Version:** 1.1.0  

---

## Purpose

This document specifies how FLOWPILOT integrates with Google Antigravity via (A1) the `agy` CLI (`AntigravityCliAdapter`) and (A2) the `google-antigravity` Python SDK (`PythonSdkBridgeAdapter`), explicitly distinguishing officially documented capabilities from locally `UNVERIFIED` runtime details.

## Scope

Covers `AntigravityCliAdapter` (Java `ProcessBuilder`), `PythonSdkBridgeAdapter` (isolated NDJSON IPC bridge), and local `ConversationService` Connect HTTP+JSON notes.

---

## 1. Verification Matrix (Official Documentation vs. Local Environment)

| Capability | Official Documentation Source | Local Environment Status |
| :--- | :--- | :--- |
| **`agy` Headless Mode (`-p`, `--print`)** | Antigravity CLI Docs (`antigravity.google/docs/cli/reference.md`, `features.md`) | **UNVERIFIED LOCALLY** (`agy` binary is not on `PATH` on this machine; verified in `TASK-061`) |
| **`agy --output-format json / stream-json`** | Antigravity CLI Headless Docs | **UNVERIFIED LOCALLY** (Exact NDJSON event schema fields must be captured in `TASK-061`) |
| **`agy --conversation <id> / --continue`** | Antigravity CLI Docs | **UNVERIFIED LOCALLY** |
| **`agy --sandbox`, `--mode accept-edits`** | Antigravity CLI Docs | **UNVERIFIED LOCALLY** |
| **Python SDK (`google-antigravity`)** | Installed plugin docs (`google-antigravity-sdk/SKILL.md`, `references/*.md`) | **DOC VERIFIED / RUNTIME UNVERIFIED** (`pip install google-antigravity` required at runtime) |
| **SDK `Agent`, `LocalAgentConfig`, `CapabilitiesConfig`** | `google-antigravity-sdk/references/sdk.md` | **DOC VERIFIED** |
| **SDK `ChatResponse.cancel()` & `save_dir` Resume** | `cancellation.md`, `persistence.md` | **DOC VERIFIED** |
| **SDK `UsageMetadata` & `SafetyPolicies`** | `observability.md`, `safety_policies.md` | **DOC VERIFIED** |
| **`ConversationService` HTTP+JSON (`ANTIGRAVITY_LS_ADDRESS`)** | Built-in `conversations/SKILL.md` | **DOC VERIFIED FOR IN-SESSION SHELL / UNVERIFIED FOR EXTERNAL JAVA** |

---

## 2. Approach A1: `AntigravityCliAdapter` (Java Subprocess)

Where `agy` CLI is installed, Java `ProcessBuilder` invokes headless execution using the verified command pattern:

```text
agy -p "<prompt>" --output-format stream-json --sandbox --add-dir "<workspace>"
```

- **Prompt Submission:** To avoid OS command-line length limits (e.g., Windows `CreateProcess` ~32 KB limit) on large prompts, stdin prompt streaming (`agy -p - ...`) will be tested in `TASK-061` (currently **UNVERIFIED**), with a workspace-scoped temp prompt reference as fallback.
- **Execution Monitoring:** `stdout` NDJSON lines are read asynchronously on Java 21 virtual threads and emitted to `AgentEventListener`; `stderr` diagnostics are captured and redacted.
- **Cancellation:** `ProcessHandle.destroy()` (graceful) -> `5s` -> `destroyForcibly()` across all `descendants()`.
- **Authentication:** Managed by `agy` CLI's local login session or `GEMINI_API_KEY`.

---

## 3. Approach A2: Optional Python SDK Bridge (`PythonSdkBridgeAdapter`)

Because Java 21 cannot directly import Python packages in-process, an optional Python helper (`python -m flowpilot_sdk_bridge`) communicates with Java over stdin/stdout NDJSON IPC:

```mermaid
sequenceDiagram
    participant Java as Java PythonSdkBridgeAdapter
    participant Py as Python Bridge Process (stdin/stdout NDJSON)
    participant SDK as google-antigravity Python SDK

    Java->>Py: {"type":"start_turn","requestId":"...","prompt":"...","saveDir":"..."}
    Py->>SDK: Agent(LocalAgentConfig).chat(prompt)
    loop Streaming
        SDK-->>Py: response.thoughts / response.tool_calls / tokens
        Py-->>Java: {"type":"delta","kind":"thought|text|tool","payload":"..."}
    end
    opt Timeout or Stop
        Java->>Py: {"type":"cancel","requestId":"..."}
        Py->>SDK: await response.cancel()
    end
    SDK-->>Py: UsageMetadata + final text
    Py-->>Java: {"type":"completed","usage":{...},"conversationId":"..."}
```

- **SDK Limitations:**
  1. Requires Python 3.10+, `pip install google-antigravity`, and valid credentials (`GEMINI_API_KEY`, Vertex ADC, or LiteRT local model config).
  2. Official SDK docs (`safety_policies.md`) warn that `enable_sandbox` becomes a silent no-op on platforms where OS sandboxing is unavailable; Java's `SecurityPolicyEnforcer` remains mandatory defense-in-depth.

---

## 4. Approach A3: `ConversationService` Note

When executed inside an active Antigravity language server session, `ANTIGRAVITY_LS_ADDRESS` and `ANTIGRAVITY_CSRF_TOKEN` expose `ConversationService` (`CreateConversation`, `GetConversation`) over Connect HTTP+JSON. Standalone external Java CLI processes do not inherit those environment variables; therefore, external usage remains **UNVERIFIED** and out of scope for the primary CLI adapter.

---

## Related Documents

- [Agent Adapter Contracts](01-AGENT-ADAPTER-CONTRACTS.md)
- [Antigravity IDE UI Automation](03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)
- [ADR-007: Antigravity Integration Strategy](../02-architecture/ADR/ADR-007-antigravity-integration-strategy.md)
- [ADR-011: Python SDK Bridge IPC](../02-architecture/ADR/ADR-011-optional-python-sdk-bridge-ipc.md)
