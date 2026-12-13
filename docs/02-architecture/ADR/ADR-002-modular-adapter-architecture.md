# ADR-002: Modular Adapter-Based Architecture

**ஆவணத் தலைப்பு (Document Title):** ADR-002 — Modular Adapter-Based Architecture  
**ஆவண எண் (Document ID):** ADR-002  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

FLOWPILOT-இன் 16 கூறுகளையும் எவ்வாறு தனித்தனி module எல்லைகளாகப் பிரிப்பது என்பதைத் தீர்மானித்தல்.

## Context

Workflow orchestration, Prompt engineering, Persistence, Verification, மற்றும் AI agent adapters அனைத்தும் ஒரே monolithic package-இல் இருந்தால் testing கடினமாகி, ஒரு AI vendor-ஐ மாற்றும்போது core engine பாதிக்கப்படும்.

## Decision

Ports-and-Adapters (Hexagonal) வடிவமைப்பில், 7 Maven modules (`flowpilot-domain`, `flowpilot-persistence`, `flowpilot-workspace`, `flowpilot-prompt`, `flowpilot-engine`, `flowpilot-adapters`, `flowpilot-cli`) வழியாக 16 logical components-ம் தெளிவான interfaces மூலம் பிரிக்கப்படும்.

## Alternatives

1. **Single-Module Monolith:** ஆரம்பத்தில் வேகமாக இருக்கும், ஆனால் dependency leaks மற்றும் circular coupling எளிதில் உருவாகும்.
2. **Microservices:** ஒரு local developer CLI tool-க்கு தேவையற்ற network/deployment சிக்கலை ஏற்படுத்தும்.

## Advantages

- `flowpilot-engine`-ஐ எந்த AI provider இல்லாமலும் `MockAgentAdapter` கொண்டு 100% test செய்யலாம்.
- புதிய agent adapters அல்லது future Dashboard API-ஐ core logic மாற்றாமல் இணைக்கலாம்.

## Disadvantages

- பல `pom.xml` கோப்புகள் மற்றும் module boundary mapping (DTO/Domain) சற்று கூடுதல் boilerplate சேர்க்கும்.

## Consequences

- `flowpilot-domain` எந்த external framework dependency-யும் இல்லாமல் தூய Java-வாகப் பராமரிக்கப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கணினி கட்டிடக்கலை](../01-SYSTEM-ARCHITECTURE.md)
- [கூறு கட்டிடக்கலை](../02-COMPONENT-ARCHITECTURE.md)
