# FLOWPILOT சரிபார்ப்பு விதிகள் (Verification Rules)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Workspace Rule — Verification Rules  
**ஆவண எண் (Document ID):** RULE-002  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் & வரம்பு (Purpose & Scope)

`VerificationEngine` மற்றும் AI agents பின்பற்ற வேண்டிய கட்டாயச் சரிபார்ப்பு விதிகள்.

## விதிகள் (Rules)

1. AI agent "Task Completed" எனப் பதிலளித்தாலும், `Expected Files` மற்றும் `Verification Commands` pass ஆகும் வரை பணி `COMPLETED` ஆகாது.
2. Phase 00 (Documentation-Only) பணிகளில் எந்த `.java` source code-ம் உருவாக்கக் கூடாது.
3. `Verification Commands` அனைத்தும் exit code `0` திரும்பத் தர வேண்டும்; skipped/disabled tests அனுமதிக்கப்படாது.
4. சரிபார்ப்பு தோல்வியடைந்தால் கடைசி error output-ஐ இணைத்து `max_retries` வரை மீண்டும் முயற்சிக்கவும்; தீர்ந்தால் `PAUSED_FOR_INTERVENTION`.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Verification & Recovery விவரக்குறிப்பு](../../docs/03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
