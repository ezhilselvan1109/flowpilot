# ADR-006: `AgentAdapter` SPI & `AgentRouter` Abstraction

**ஆவணத் தலைப்பு (Document Title):** ADR-006 — Agent Adapter Abstraction  
**ஆவண எண் (Document ID):** ADR-006  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED

---

## நோக்கம் & வரம்பு (Purpose & Scope)

வெவ்வேறு AI coding agents-களை FLOWPILOT core engine-இல் இருந்து பிரிக்கும் abstraction ஒப்பந்தத்தை முடிவு செய்தல்.

## Context

FLOWPILOT இன்று Antigravity CLI, Python SDK bridge, மற்றும் IDE UI ஆகியவற்றை இலக்காகக் கொண்டுள்ளது; நாளை பிற coding agents அல்லது local LLM runtimes இணையலாம்.

## Decision

`flowpilot-domain` module-இல் `AgentAdapter` என்ற Service Provider Interface (SPI) வரையறுக்கப்படும். `AgentRouter` capability matching (`supportsStreaming`, `supportsCancellation`, `supportsSandbox`, `supportsSessionResume`) அடிப்படையில் சரியான adapter-ஐத் தேர்ந்தெடுக்கும்.

## Alternatives

1. **Direct CLI `ProcessBuilder` calls inside `WorkflowEngine`:** Tight coupling; சோதனை செய்வது மற்றும் புதிய agent சேர்ப்பது கடினம்.

## Advantages

- Core engine மாற்றமின்றி `MockAgentAdapter`, `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, மற்றும் future providers-களை மாற்றலாம்.

## Disadvantages

- அனைத்து adapters-களின் பொதுவான Lowest-Common-Denominator திறன்களை மட்டுமே core நம்ப முடியும்; கூடுதல் அம்சங்களுக்கு `AdapterCapabilities` inspect செய்ய வேண்டும்.

## Consequences

- ஒவ்வொரு adapter-க்கும் Contract Test Suite (`DOC-701`) கட்டாயமாகும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Agent Adapter Contracts](../../04-agent-integration/01-AGENT-ADAPTER-CONTRACTS.md)
- [ADR-007](ADR-007-antigravity-integration-strategy.md)
