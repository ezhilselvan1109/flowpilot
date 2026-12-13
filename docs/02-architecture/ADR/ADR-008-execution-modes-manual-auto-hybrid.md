# ADR-008: Manual, Automatic & Hybrid Execution Modes

**ஆவணத் தலைப்பு (Document Title):** ADR-008 — Execution Modes Strategy  
**ஆவண எண் (Document ID):** ADR-008  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

பயனரின் கட்டுப்பாட்டு விருப்பத்திற்கு ஏற்ப FLOWPILOT-இன் இயக்க முறைகளை (`MANUAL`, `AUTOMATIC`, `HYBRID`) வடிவமைத்தல்.

## Context

சில பணிகள் (எ.கா: boilerplate setup, unit tests) முழுமையாகத் தானாக இயங்கலாம்; ஆனால் database migration, security policy மாற்றம் அல்லது production release போன்றவை மனித ஒப்புதல் இன்றி இயங்குவது ஆபத்தானது.

## Decision

Workflow அளவிலும் Task அளவிலும் `ExecutionMode` (`MANUAL`, `AUTOMATIC`, `HYBRID`) ஆதரிக்கப்படும்:
- `MANUAL`: ஒவ்வொரு பணியும் `READY` ஆனதும் `WAITING_FOR_APPROVAL` நிலையில் காத்திருக்கும்.
- `AUTOMATIC`: ஒப்புதல் இன்றி நேராக `SUBMITTED` ஆகும் (`ApprovalManager` auto-approves).
- `HYBRID`: `execution_mode: MANUAL` அல்லது `priority: CRITICAL/HIGH` அல்லது sensitive tag உள்ள பணிகள் மட்டுமே ஒப்புதலுக்குக் காத்திருக்கும்; மற்றவை தானாக இயங்கும்.

## Alternatives

1. **Automatic Only:** பாதுகாப்பு மற்றும் மனித மதிப்பாய்வு இல்லாமல் ஆபத்தான மாற்றங்களைச் செய்யும்.
2. **Manual Only:** “கைமுறையாக அடுத்த prompt-ஐ உள்ளிடத் தேவையில்லை” என்ற FLOWPILOT-இன் முதன்மை நோக்கத்தை நிறைவேற்றாது.

## Advantages

- பாதுகாப்புக்கும் தன்னியக்க வேகத்திற்கும் இடையில் சரியான சமநிலை.

## Disadvantages

- `HYBRID` விதிகள் தெளிவாக இல்லாவிட்டால் எந்தப் பணி காத்திருக்கும் என்பதில் குழப்பம் வரலாம் (இதை `flowpilot plan` preview மூலம் தீர்க்கலாம்).

## Consequences

- `ApprovalManager` policy evaluator உருவாக்கப்பட்டு unit tests மூலம் சரிபார்க்கப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Workflow Engine விவரக்குறிப்பு](../../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Workflows YAML](../../../workflows/hybrid.yaml)
