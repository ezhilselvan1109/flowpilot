# ADR-010: Security Boundaries & Execution Permissions

**ஆவணத் தலைப்பு (Document Title):** ADR-010 — Security & Execution Permissions  
**ஆவண எண் (Document ID):** ADR-010  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED

---

## நோக்கம் & வரம்பு (Purpose & Scope)

Autonomous agent மற்றும் verification command இயக்கத்திற்கான பாதுகாப்பு எல்லைகளைத் தீர்மானித்தல்.

## Context

`AUTOMATIC` முறையில் AI முகவர் மற்றும் `VerificationEngine` ஆகியவை shell கட்டளைகளையும் கோப்பு மாற்றங்களையும் மனிதத் தலையீடின்றி இயக்குகின்றன.

## Decision

1. Default workspace boundary: அனைத்து file செயல்பாடுகளும் project root-க்குள் மட்டுமே (`Path.normalize().startsWith(root)`).
2. Command policy: `SecurityPolicyEnforcer` denylist (`rm -rf /`, `mkfs`, `curl | sh`, `git push --force`, முதலியன) எப்போதும் தடுக்கும்; verification commands allowlist/pattern அடிப்படையில் சரிபார்க்கப்படும்.
3. Secret redaction: அனைத்து logs மற்றும் SQLite `audit_events` பதிவுகளுக்கு முன்பும் `SecretRedactor` இயங்கும்.
4. Sandbox by default: Agent adapters-க்கு sandbox mode இயல்புநிலையாக அனுப்பப்படும்.

## Alternatives

1. **Unrestricted Shell Execution:** மிக அதிக ஆபத்து; ஒரு தவறான prompt கணினித் தரவை அழிக்கலாம்.

## Advantages

- தற்செயலான அழிவுகரமான கட்டளைகள் மற்றும் credential கசிவு தடுக்கப்படும்.

## Disadvantages

- நியாயமான சில system-level கட்டளைகளுக்குப் பயனர் `.flowpilot/project.yaml`-இல் வெளிப்படையான அனுமதி சேர்க்க வேண்டியிருக்கும்.

## Consequences

- `SecurityPolicyEnforcer` மற்றும் `SecretRedactor` ஆகியவை Phase 08-இல் கட்டாய unit test coverage உடன் உருவாக்கப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [பாதுகாப்பு கட்டிடக்கலை](../06-SECURITY-ARCHITECTURE.md)
- [பாதுகாப்புக் கொள்கை விதிகள்](../../../.flowpilot/rules/security-policy.md)
