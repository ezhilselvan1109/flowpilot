# ADR-011: Optional Python SDK Bridge IPC Boundary

**ஆவணத் தலைப்பு (Document Title):** ADR-011 — Optional Python SDK Bridge IPC  
**ஆவண எண் (Document ID):** ADR-011  
**பதிப்பு (Version):** 1.0.0  
**Status:** PROPOSED (Open Decision — To be finalized in Phase 06)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

Java 21 core framework-லிருந்து `google-antigravity` Python SDK-ஐ எவ்வாறு தனி எல்லையாக இணைப்பது என்பதற்கான IPC protocol-ஐத் தீர்மானித்தல்.

## Context

`google-antigravity` SDK அதிகாரப்பூர்வமாக Python-இல் மட்டுமே வழங்கப்படுகிறது (`pip install google-antigravity`). Java JVM-லிருந்து Python async SDK-ஐ நேரடியாக in-process அழைக்க முடியாது (JNI/GraalPy ஆகியவை compiled binary wheels உடன் சிக்கலானவை).

## Decision (Proposed)

Java `PythonSdkBridgeAdapter` ஒரு தனி Python child process (`python -m flowpilot_sdk_bridge`) ஐத் தொடங்கி, **stdin/stdout Newline-Delimited JSON (NDJSON)** வழியாகப் பேசும் (Request/Cancel/Stream Events). இது எவ்வித network port-ம் திறக்காமல் OS pipe வழியாகப் பாதுகாப்பாக இயங்கும்.

## Alternatives

1. **Local Loopback HTTP/gRPC Server:** Long-lived daemon நிர்வாகம் மற்றும் port conflict / CSRF token சிக்கல்கள்.
2. **GraalPy / Jython:** `google-antigravity` SDK platform-specific compiled runtime binary wheels-ஐச் சார்ந்திருப்பதால் பொருந்தாது.

## Advantages

- Zero open network ports; OS process lifecycle Java `ProcessHandle` மூலம் எளிதில் கண்காணிக்கப்படுகிறது.
- Python SDK-இன் `response.thoughts`, `response.tool_calls`, `response.cancel()`, `UsageMetadata` அனைத்தையும் JSON events ஆக Java-வுக்கு stream செய்யலாம்.

## Disadvantages

- Python 3.10+ மற்றும் `google-antigravity` package நிறுவப்பட்டிருக்க வேண்டும் (இது optional adapter என்பதால், இல்லாவிட்டாலும் core `AntigravityCliAdapter` இயங்கும்).

## Consequences

- Phase 06-இல் (`TASK-063`) NDJSON IPC schema v1 வரையறுக்கப்பட்டு echo-worker contract test மூலம் உறுதிப்படுத்தப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Antigravity CLI & SDK Integration](../../04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [ADR-007](ADR-007-antigravity-integration-strategy.md)
