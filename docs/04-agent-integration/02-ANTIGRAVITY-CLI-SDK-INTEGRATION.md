# Antigravity CLI and Python SDK Integration

**Document ID:** DOC-402  
**Version:** 1.2.0  
**Last Runtime Verification:** 2026-12-14 (`agy.exe 1.5.30` on Windows)

---

## Purpose

This document specifies how FLOWPILOT integrates with Google Antigravity via (A1) the `agy` CLI (`AntigravityCliAdapter`) and (A2) the optional `google-antigravity` Python SDK (`PythonSdkBridgeAdapter`), explicitly distinguishing empirically verified runtime behavior from documentation-only or unverified capabilities.

## Scope

Covers `AntigravityCliAdapter` (Java `ProcessBuilder`), `PythonSdkBridgeAdapter` (isolated NDJSON IPC bridge), and local `ConversationService` Connect HTTP+JSON notes.

---

## 1. Empirical Verification Matrix (`agy.exe 1.5.30` & Python `3.12.5`)

| Capability | Verification Source | Runtime Verification Status |
| :--- | :--- | :--- |
| **`agy --version`** | Executed `%USERPROFILE%\.gemini\bin\agy.exe --version` (`agy.version.json`) | **VERIFIED** (`1.5.30`; not added to system `PATH` by default on this host) |
| **`agy --help` CLI Flags** | Executed `agy.exe --help` | **VERIFIED** (`-p`/`--print`, `--prompt`, `--output-format`, `--input-format`, `--conversation`/`-r`/`--resume`, `-c`/`--continue`, `--sandbox`, `--add-dir`, `--mode`, `--print-timeout`, `--disable-slash-commands`) |
| **`agy -p=<prompt> --output-format json --sandbox`** | Executed live headless probe (exit `0`) | **VERIFIED** (`conversation_id`, `status`, `response`, `duration_seconds`, `num_turns`, `usage` keys) |
| **`agy -p=<prompt> --output-format stream-json --sandbox`** | Executed live headless probe (exit `0`; fixture captured in `agy-stream-sample.ndjson`) | **VERIFIED** (`init`, `step_update`, and `result` NDJSON events) |
| **`agy --conversation <id>` Resume** | Resumed live session `6a890a96-7184-4257-b307-f4469d47adb3` (exit `0`) | **VERIFIED** (Turn 2 started at `step_index: 2`, `num_turns: 2`, cumulative `usage`) |
| **`agy` Error Result Schema** | Probed missing conversation ID with `--output-format stream-json` (exit `1`) | **VERIFIED** (`result` event with `status: "ERROR"`, `error`, `finished_reason: "error"`, plus `stderr` line) |
| **Plain `stdin` (`-p` / `-p=-`) Prompt Streaming** | Tested `"prompt" \| agy -p`, `-p=""`, and `-p=-` | **VERIFIED NOT SUPPORTED IN `1.5.30`** (`-p` requires string value; `-p=-` is treated as literal `"-"`; `-p=""` fails empty prompt) |
| **`--input-format stream-json` Inbound Events** | Tested `{"event":"user_input"}`, `user_message`, `message` on `stdin` | **UNVERIFIED** (missing `"event"` returns exit `1` `ERROR`; tested event names logged `warning: ignoring unsupported stream input message event`) |
| **Python SDK (`google-antigravity`)** | Installed plugin docs (`google-antigravity-sdk/SKILL.md`, `references/*.md`); probed Python `3.12.5` | **DOC VERIFIED / RUNTIME UNVERIFIED** (`ModuleNotFoundError: No module named 'google'` — optional `pip install google-antigravity` not installed locally) |
| **SDK `Agent`, `LocalAgentConfig`, `ChatResponse.cancel()`, `save_dir`, `UsageMetadata`** | `google-antigravity-sdk` docs (`sdk.md`, `persistence.md`, `cancellation.md`, `observability.md`) | **DOC VERIFIED / RUNTIME UNVERIFIED** |
| **`ConversationService` HTTP+JSON (`ANTIGRAVITY_LS_ADDRESS`)** | Built-in `conversations/SKILL.md` | **DOC VERIFIED FOR IN-SESSION SHELL / UNVERIFIED FOR EXTERNAL JAVA** |

---

## 2. Approach A1: `AntigravityCliAdapter` (Java Subprocess)

### Verified Invocation Syntax (`agy.exe 1.5.30`)

Java `ProcessBuilder` invokes headless execution using verified argument structure (without shell interpolation):

```text
agy --print=<prompt> --output-format stream-json --sandbox --disable-slash-commands --add-dir <workspace> [--conversation <id>] [--print-timeout <N>s]
```

**Verified CLI Argument Rules:**
1. Attach prompts directly using `--print=<prompt>` (Go `flag` parsing treats a standalone `-p` before `--output-format` as consuming `"--output-format"` as the prompt string and exits with code `2`).
2. **Large Prompt Handling (Windows 32 KB limit safeguard):** Because `agy 1.5.30` treats `-p=-` literally rather than reading plain stdin prompts and the stdin `stream-json` input event name is unverified, prompts exceeding a conservative command-line length budget are written to a workspace-scoped temporary file (`.flowpilot/tmp-prompts/<safe-id>.md`, deleted in `finally`) while passing `--print=Read and follow the complete instructions in .flowpilot/tmp-prompts/<safe-id>.md.` together with `--add-dir <workspace>`.

### Verified `--output-format json` Schema

```json
{
  "conversation_id": "6a890a96-7184-4257-b307-f4469d47adb3",
  "status": "SUCCESS",
  "response": "PONG\n",
  "duration_seconds": 27.8143535,
  "num_turns": 1,
  "usage": {
    "input_tokens": 11511,
    "output_tokens": 33,
    "thinking_tokens": 30,
    "cache_read_tokens": 0,
    "total_tokens": 11544
  }
}
```

### Verified `--output-format stream-json` NDJSON Event Schema

Genuine runtime capture saved at `flowpilot-adapters/src/test/resources/fixtures/agy-stream-sample.ndjson`:

1. **`init` event**:
   ```json
   {"event":"init","conversation_id":"<uuid>","init":{"cwd":"...","tools":[...],"permission_mode":"request-review"}}
   ```
2. **`step_update` events**:
   ```json
   {"event":"step_update","step_update":{"conversation_id":"<uuid>","step_index":0,"state":"DONE","step_type":"user_input"}}
   {"event":"step_update","step_update":{"conversation_id":"<uuid>","step_index":1,"state":"ACTIVE","step_type":"agent_response","text_delta":"PONG"}}
   {"event":"step_update","step_update":{"conversation_id":"<uuid>","step_index":1,"state":"DONE","step_type":"agent_response","text_delta":"\n","duration_seconds":2.65,"usage":{"input_tokens":11512,"output_tokens":29,"thinking_tokens":26,"cache_read_tokens":0,"total_tokens":11541}}}
   ```
   Supported fields handled by `StreamJsonParser`: top-level `event` (`init`, `step_update`, `result`, plus optional `error`), `step_update.step_type`, `step_update.state`, `step_update.text_delta`, `step_update.thought_delta`, `step_update.tool_name` / `tool_call`, `result.status` (`SUCCESS` / `ERROR` / `CANCELLED`), `result.response`, `result.error`, `result.usage` (`input_tokens`, `output_tokens`, `thinking_tokens`, `total_tokens`).
3. **Terminal error event (exit `1`)**:
   ```json
   {"event":"result","result":{"conversation_id":"00000000-0000-0000-0000-000000000000","status":"ERROR","response":"","error":"conversation \"00000000-0000-0000-0000-000000000000\" not found","duration_seconds":0.0029429,"num_turns":0,"usage":{"input_tokens":0,"output_tokens":0,"thinking_tokens":0,"cache_read_tokens":0,"total_tokens":0},"finished_reason":"error"}}
   ```

- **Execution Monitoring & Cancellation:** `stdout` NDJSON lines and `stderr` diagnostics are drained concurrently on Java 21 virtual threads to prevent OS pipe deadlocks; `cancel()` terminates `ProcessHandle` descendants cleanly (`destroy()` then `destroyForcibly()`); `SecretRedactor` masks diagnostics before logging or domain outcomes.

---

## 3. Approach A2: Optional Python SDK Bridge (`PythonSdkBridgeAdapter`)

Because Java 21 cannot directly import Python packages in-process, an optional Python helper (`python -m flowpilot_sdk_bridge.worker`) communicates with Java over stdin/stdout NDJSON IPC (`ADR-011`, no network ports):

```mermaid
sequenceDiagram
    participant Java as Java PythonSdkBridgeAdapter
    participant Py as Python Bridge Process (stdin/stdout NDJSON)
    participant SDK as google-antigravity Python SDK

    Java->>Py: {"type":"start_turn","requestId":"...","prompt":"...","saveDir":"...","conversationId":"..."}
    Py->>SDK: Agent(LocalAgentConfig).chat(prompt)
    loop Streaming
        SDK-->>Py: response.thoughts / response.tool_calls / tokens
        Py-->>Java: {"type":"delta","requestId":"...","kind":"thought|text|tool","payload":"..."}
    end
    opt Timeout or Stop
        Java->>Py: {"type":"cancel","requestId":"..."}
        Py->>SDK: await response.cancel()
    end
    SDK-->>Py: UsageMetadata + final text
    Py-->>Java: {"type":"completed","requestId":"...","usage":{...},"conversationId":"..."}
```

- **SDK Limitations:**
  1. Requires Python 3.10+, `pip install google-antigravity`, and valid credentials (`GEMINI_API_KEY`, Vertex ADC, or LiteRT local model config). Not installed on this workstation (`Python 3.12.5` verified; `google.antigravity` absent).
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
