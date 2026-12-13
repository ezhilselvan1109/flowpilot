# ADR-007: Antigravity Integration Strategy (CLI/SDK + Experimental IDE UI)

**ஆவணத் தலைப்பு (Document Title):** ADR-007 — Antigravity Integration Strategy  
**ஆவண எண் (Document ID):** ADR-007  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (With Unverified Runtime Tasks)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

Google Antigravity தளத்துடன் FLOWPILOT எவ்வாறு ஒருங்கிணைக்கப்பட வேண்டும் (CLI vs Python SDK vs IDE UI) என்பதை முடிவு செய்தல்.

## Context

Antigravity மூன்று முக்கிய இடைமுகங்களைக் கொண்டுள்ளது: `agy` CLI (headless `-p` / `--output-format stream-json`), `google-antigravity` Python SDK (`Agent`, `LocalAgentConfig`), மற்றும் `Antigravity IDE` (VS Code-அடிப்படையிலான Electron பயன்பாடு). தற்போதைய உள்ளூர் இயந்திர ஆய்வில் `Antigravity IDE` நிறுவப்பட்டுள்ளது ஆனால் `agy` CLI PATH-இல் இல்லை (`UNVERIFIED locally`), மேலும் IDE UI-க்கு அதிகாரப்பூர்வ external UI automation API இல்லை.

## Decision

1. **Primary Production Adapter:** `AntigravityCliAdapter` (`agy` headless CLI) முதன்மை adapter ஆக இருக்கும்.
2. **Secondary Programmatic Adapter:** `PythonSdkBridgeAdapter` (Optional Python SDK Bridge over IPC) fine-grained hooks மற்றும் token telemetry-க்கு விருப்பத் தேர்வாக இருக்கும்.
3. **Experimental Adapter:** `AntigravityIdeUiAdapter` feature-flagged experimental adapter ஆக மட்டுமே வைக்கப்பட்டு, Phase 06 spike (`TASK-064`) முடியும் வரை production default ஆகப் பயன்படுத்தப்படாது.

## Alternatives

1. **IDE UI Automation Only:** Electron/VS Code UI updates-இல் எளிதில் உடையும் (fragile); headless CI-இல் இயங்காது.
2. **CLI Only (No SDK/IDE):** SDK-யின் programmatic `ChatResponse.cancel()` மற்றும் custom Python hooks வசதிகள் இழக்கப்படும்.

## Advantages

- Headless CLI மற்றும் Python SDK ஆகிய இரண்டும் நிலையான programmatic கட்டுப்பாட்டைத் தருகின்றன.
- Experimental IDE adapter தனி எல்லையில் இருப்பதால் மைய உறுதித்தன்மை பாதிக்கப்படாது.

## Disadvantages

- `agy` CLI உள்ளூர்ச் சூழலில் நிறுவப்பட்டு runtime flags சரிபார்க்கப்படும் வரை CLI integration live test செய்ய முடியாது (`TASK-061`).

## Consequences

- சரிபார்க்கப்படாத எந்த CLI flag அல்லது IDE selector-ம் `UNVERIFIED` எனக் குறிக்கப்பட்டு dedicated investigation tasks உருவாக்கப்பட்டுள்ளன.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Antigravity CLI & SDK Integration](../../04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [Antigravity IDE UI Automation](../../04-agent-integration/03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)
- [ADR-011](ADR-011-optional-python-sdk-bridge-ipc.md)
