# சுயாதீன சரிபார்ப்பு மற்றும் மீட்பு விவரக்குறிப்பு (Verification & Recovery Specification)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Verification & Error Recovery Specification  
**ஆவண எண் (Document ID):** DOC-303  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

AI முகவர் ஒரு பணியை முடித்ததாகக் கூறிய பிறகு `VerificationEngine` எவ்வாறு சுயாதீனமாகச் சரிபார்க்கிறது என்பதையும், தோல்வி ஏற்பட்டால் `RetryAndRecoveryEngine` எவ்வாறு மறுமுயற்சி மற்றும் மனிதத் தலையீட்டை நிர்வகிக்கிறது என்பதையும் வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`flowpilot-engine` verification & recovery கூறுகள் மற்றும் அனைத்து task-களின் `# Verification Commands` / `# Expected Files` பிரிவுகளுக்குப் பொருந்தும்.

---

## 1. சுயாதீன சரிபார்ப்புப் படிநிலைகள் (Verification Pipeline)

ஒரு பணி `COMPLETED` ஆக வேண்டுமெனில் கீழ்க்காணும் அனைத்துச் சோதனைகளும் (applicable checks) தேர்ச்சி பெற வேண்டும்:

1. **File Existence & Non-Empty Verifier:** Task-இன் `# Expected Files` பட்டியலில் உள்ள ஒவ்வொரு கோப்பும் workspace-இல் உள்ளதா மற்றும் empty-ஆக இல்லையா எனச் சரிபார்க்கும்.
2. **Command Verifier:** `# Verification Commands` பட்டியலில் உள்ள ஒவ்வொரு கட்டளையும் (எ.கா: `mvn test`, `python validate.py`) `SecurityPolicyEnforcer` அனுமதியுடன் OS process-ஆக இயக்கப்பட்டு `exitCode == 0` என்பதை உறுதிப்படுத்தும்.
3. **Boundary & Git Diff Verifier:** Task-க்குப் பொருந்தாத protected files (எ.கா: `.flowpilot/state.db` manual corruption) மாற்றப்படவில்லை என்பதையும், Phase 00 போன்ற docs-only கட்டத்தில் `.java` கோப்புகள் உருவாக்கப்படவில்லை என்பதையும் சரிபார்க்கும்.
4. **Structured Output / Marker Verifier (Optional):** குறிப்பிட்ட கோப்பில் தேவையான schema/JSON/YAML validity உள்ளதா எனச் சரிபார்க்கும்.

```mermaid
flowchart LR
    AgentDone["Agent Outcome"] --> V1["1. Expected Files Check"]
    V1 -->|Pass| V2["2. Verification Commands (Exit Code 0)"]
    V1 -->|Fail| Fail["VerificationReport(FAILED)"]
    V2 -->|Pass| V3["3. Boundary & Format Check"]
    V2 -->|Fail| Fail
    V3 -->|Pass| Pass["VerificationReport(PASSED) -> COMPLETED"]
    V3 -->|Fail| Fail
```

---

## 2. மறுமுயற்சி மற்றும் பிழை மீட்பு (Retry & Recovery Policy)

| தோல்வி வகை (Failure Type) | மறுமுயற்சி செய்யலாமா? | Backoff உத்தி |
| :--- | :--- | :--- |
| Verification command exit != 0 | ஆம் (`max_retries` வரை) | Linear / Exponential (`5s`, `15s`, `30s`) |
| Expected file missing | ஆம் (`max_retries` வரை) | Immediate / `5s` + missing file list injected |
| Agent transient timeout / rate limit | ஆம் (`max_retries` வரை) | Exponential backoff (`10s`, `30s`, `60s`) |
| Security policy violation / Denylist command | **இல்லை** (Non-retryable) | நேராக `PAUSED_FOR_INTERVENTION` |
| Invalid configuration / Missing `agy` binary | **இல்லை** (Non-retryable) | நேராக `PAUSED_FOR_INTERVENTION` |

## 3. Recovery Prompt Enrichment

மறுமுயற்சியின்போது `PromptEngine` கீழ்க்காணும் தகவல்களை அடுத்த prompt-இல் சேர்க்கும்:
- தோல்வியடைந்த முயற்சி எண் (`Attempt 2 of 3`).
- தோல்வியடைந்த verification check பெயர் மற்றும் command.
- Redacted `stderr` / `stdout` (கடைசி 80 வரிகள் மட்டும், token budget-க்குள்).
- "முந்தைய பிழையைச் சரிசெய்து மீண்டும் அனைத்து verification commands-களையும் உறுதிசெய்யவும்" என்ற தெளிவான அறிவுறுத்தல்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Task Lifecycle விவரக்குறிப்பு](02-TASK-LIFECYCLE-SPEC.md)
- [ADR-009: Independent Task Verification](../02-architecture/ADR/ADR-009-independent-task-verification.md)
- [Error Recovery Skill](../../skills/error-recovery/SKILL.md)
