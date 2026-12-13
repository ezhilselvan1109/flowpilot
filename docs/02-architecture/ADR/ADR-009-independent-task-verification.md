# ADR-009: Independent Task Verification Gate

**ஆவணத் தலைப்பு (Document Title):** ADR-009 — Independent Task Verification  
**ஆவண எண் (Document ID):** ADR-009  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

AI agent ஒரு பணியை முடித்ததாக அறிவித்த பிறகு அதை எப்போது `COMPLETED` என ஏற்க வேண்டும் என்பதைத் தீர்மானித்தல்.

## Context

AI coding agents சில நேரங்களில் சோதனைகளை இயக்காமலோ, compile பிழைகளைக் கவனிக்காமலோ, அல்லது எதிர்பார்க்கப்பட்ட கோப்பை உருவாக்காமலோ “Done” எனப் பதிலளிக்கக் கூடும்.

## Decision

FLOWPILOT-இல் `AgentOutcome.Success` கிடைத்தவுடன் பணி `COMPLETED` ஆகாது; அது கட்டாயமாக `VERIFYING` நிலைக்குச் செல்லும். `VerificationEngine` சுயாதீனமாக:
1. `expected_files` இருப்பதையும் empty இல்லாததையும் சரிபார்க்கும்.
2. `verification_commands` அனைத்தையும் (எ.கா: `mvn test`) இயக்கி exit code `0` என்பதை உறுதிப்படுத்தும்.
3. தேவையானால் git working tree / forbidden file rules சரிபார்க்கும்.
அனைத்தும் pass ஆனால் மட்டுமே `COMPLETED` நிலைக்கு மாறும்.

## Alternatives

1. **Trust Agent Self-Report:** வேகமானது ஆனால் பிழையான குறியீடு அடுத்தடுத்த பணிகளுக்குப் பரவி (cascading failure) முழுத் திட்டத்தையும் சிதைக்கும்.

## Advantages

- அடுத்த பணி எப்போதும் compile ஆகும், சோதனை தேர்ச்சி பெற்ற அடித்தளத்தின் மீதே தொடங்கும்.

## Disadvantages

- ஒவ்வொரு பணிக்கும் verification command ஓடும் நேரம் (build/test time) கூடுதலாக எடுக்கும்.

## Consequences

- ஒவ்வொரு task ஆவணத்திலும் machine-executable `# Verification Commands` பிரிவு கட்டாயமாக்கப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Verification & Recovery விவரக்குறிப்பு](../../03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
- [Task Template](../../../.flowpilot/templates/task-template.md)
