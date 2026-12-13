# Antigravity CLI & Python SDK ஒருங்கிணைப்பு (Antigravity CLI / SDK Integration)

**ஆவணத் தலைப்பு (Document Title):** Antigravity CLI (`agy`) & Python SDK ஒருங்கிணைப்பு ஆய்வு மற்றும் வடிவமைப்பு  
**ஆவண எண் (Document ID):** DOC-402  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

Google Antigravity-யின் CLI (`agy`) மற்றும் `google-antigravity` Python SDK ஆகியவற்றை FLOWPILOT உடன் எவ்வாறு ஒருங்கிணைப்பது என்பதையும், எவை அதிகாரப்பூர்வமாகச் சரிபார்க்கப்பட்டவை (`VERIFIED`) மற்றும் எவை உள்ளூர்ச் சூழலில் இன்னும் சரிபார்க்கப்படாதவை (`UNVERIFIED`) என்பதையும் தெளிவாகப் பிரித்து ஆவணப்படுத்துவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`AntigravityCliAdapter` (Java ProcessBuilder), `PythonSdkBridgeAdapter` (Optional IPC bridge), மற்றும் `ConversationService` Connect HTTP+JSON ஆய்வுகளை உள்ளடக்கியது.

---

## 1. சரிபார்ப்பு நிலைப் பட்டியல் (Verification Matrix: Official Docs vs Local Env)

| திறன் (Capability) | அதிகாரப்பூர்வ ஆவண ஆதாரம் | உள்ளூர்ச் சூழல் நிலை |
| :--- | :--- | :--- |
| **`agy` Headless Mode (`-p`, `--print`)** | Antigravity CLI Docs (`antigravity.google/docs/cli/reference.md`, `features.md`) | **UNVERIFIED LOCALLY** (`agy` binary தற்போது PATH-இல் இல்லை; `TASK-061`-இல் நிறுவப்பட்டுச் சரிபார்க்கப்படும்) |
| **`agy --output-format json / stream-json`** | Antigravity CLI Headless Docs | **UNVERIFIED LOCALLY** (Exact NDJSON event schema fields `TASK-061`-இல் capture செய்யப்பட வேண்டும்) |
| **`agy --conversation <id> / --continue`** | Antigravity CLI Docs | **UNVERIFIED LOCALLY** |
| **`agy --sandbox`, `--mode accept-edits`** | Antigravity CLI Docs | **UNVERIFIED LOCALLY** |
| **Python SDK (`google-antigravity`)** | Installed plugin docs (`google-antigravity-sdk/SKILL.md`, `references/*.md`) | **DOC VERIFIED / RUNTIME UNVERIFIED** (`pip install google-antigravity` தேவையான runtime) |
| **SDK `Agent`, `LocalAgentConfig`, `CapabilitiesConfig`** | `google-antigravity-sdk/references/sdk.md` | **DOC VERIFIED** |
| **SDK `ChatResponse.cancel()` & `save_dir` Resume** | `cancellation.md`, `persistence.md` | **DOC VERIFIED** |
| **SDK `UsageMetadata` & `SafetyPolicies`** | `observability.md`, `safety_policies.md` | **DOC VERIFIED** |
| **`ConversationService` HTTP+JSON (`ANTIGRAVITY_LS_ADDRESS`)** | Built-in `conversations/SKILL.md` | **DOC VERIFIED FOR IN-SESSION SHELL / UNVERIFIED FOR EXTERNAL JAVA** |

---

## 2. அணுகுமுறை A1: `AntigravityCliAdapter` (Java Subprocess)

`agy` CLI நிறுவப்பட்ட சூழலில் Java `ProcessBuilder` கீழ்க்காணும் மாதிரி அமைப்பில் அழைக்கும்:

```text
agy -p "<prompt>" --output-format stream-json --sandbox --add-dir "<workspace>"
```

- **Prompt Submission:** நீண்ட prompt-கள் OS command-line length limit-ஐ (Windows `CreateProcess` ~32KB limit) தாண்டாமல் இருக்க, stdin stream வழியாக அனுப்புவது (`agy -p - ...` ஆதரிக்கப்படுகிறதா என `TASK-061`-இல் சோதிக்கப்பட வேண்டும் — தற்போது **UNVERIFIED**; fallback ஆக temp prompt file reference).
- **Execution Monitoring:** `stdout` NDJSON நிகழ்வுகள் virtual thread வழியாக line-by-line படிக்கப்பட்டு `AgentEventListener` மூலம் வெளியிடப்படும்; `stderr` diagnostics-ஆகப் பதிவு செய்யப்படும்.
- **Cancellation:** `ProcessHandle.destroy()` (graceful) -> `5s` -> `destroyForcibly()` (all descendants via `descendants()`).
- **Authentication:** `agy` CLI-யின் சொந்த auth session அல்லது `GEMINI_API_KEY`.

---

## 3. அணுகுமுறை A2: `Optional Python SDK Bridge` (`PythonSdkBridgeAdapter`)

Java 21-லிருந்து Python `google-antigravity` SDK-ஐ நேரடியாக அழைக்க முடியாது என்பதால், தனி Python helper process (`python -m flowpilot_sdk_bridge`) stdin/stdout NDJSON IPC மூலம் இயங்கும்:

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
  1. `pip install google-antigravity` மற்றும் `GEMINI_API_KEY` (அல்லது Vertex ADC / LiteRT local model) தேவை.
  2. `enable_sandbox` OS ஆதரவு இல்லாத தளத்தில் அமைதியாக ignore ஆகலாம் என SDK ஆவணம் எச்சரிக்கிறது (`safety_policies.md`); எனவே Java `SecurityPolicyEnforcer` கூடுதல் பாதுகாப்பு அடுக்காக இருக்கும்.

---

## 4. அணுகுமுறை A3: `ConversationService` (In-Agent Environment Note)

Antigravity language server இயங்கும் session-க்குள் இருந்து அழைக்கப்படும்போது `ANTIGRAVITY_LS_ADDRESS` மற்றும் `ANTIGRAVITY_CSRF_TOKEN` env vars வழியாக `CreateConversation` / `GetConversation` API உள்ளது. ஆனால் வெளிப்புற standalone Java CLI process-க்கு இந்த env vars இருக்காது என்பதால், இது **standalone primary adapter-க்குப் பதிலாக** Antigravity-hosted plugin சூழலுக்கு மட்டுமே பொருந்தக்கூடிய **UNVERIFIED (external)** விருப்பமாகப் பதிவு செய்யப்படுகிறது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Agent Adapter Contracts](01-AGENT-ADAPTER-CONTRACTS.md)
- [Antigravity IDE UI Automation](03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)
- [ADR-007: Antigravity Integration Strategy](../02-architecture/ADR/ADR-007-antigravity-integration-strategy.md)
- [ADR-011: Python SDK Bridge IPC](../02-architecture/ADR/ADR-011-optional-python-sdk-bridge-ipc.md)
