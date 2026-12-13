# பணி வாழ்க்கைச் சுழற்சி விவரக்குறிப்பு (Task Lifecycle Specification)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Task Lifecycle State Machine  
**ஆவண எண் (Document ID):** DOC-302  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

ஒரு பணி தொடக்கத்திலிருந்து முடிவு வரை செல்லக்கூடிய அனைத்து நிலைகளையும் (`TaskStatus`), அனுமதிக்கப்பட்ட நிலை மாற்றங்களையும் (valid transitions), மற்றும் தோல்வி/மீட்புப் பாதைகளையும் முழுமையான State Machine வடிவில் வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`ExecutionStateManager`, `WorkflowEngine`, `ApprovalManager`, `VerificationEngine`, மற்றும் `RetryAndRecoveryEngine` ஆகியவற்றிற்குப் பொருந்தும்.

---

## 1. முழுமையான State Machine Diagram

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> READY : All dependencies COMPLETED
    PENDING --> SKIPPED : skip_if condition met

    READY --> WAITING_FOR_APPROVAL : Approval required (MANUAL/HYBRID)
    READY --> SUBMITTED : Auto-approved (AUTOMATIC/HYBRID)

    WAITING_FOR_APPROVAL --> SUBMITTED : Human APPROVED
    WAITING_FOR_APPROVAL --> PAUSED_FOR_INTERVENTION : Human REJECTED
    WAITING_FOR_APPROVAL --> STOPPED : User stopped run

    SUBMITTED --> RUNNING : Agent accepted prompt
    SUBMITTED --> FAILED : Adapter submission failure

    RUNNING --> VERIFYING : Agent returned completion
    RUNNING --> FAILED : Agent error / Timeout / Cancelled
    RUNNING --> STOPPED : User hard stop

    VERIFYING --> COMPLETED : All verification checks PASSED
    VERIFYING --> FAILED : Any verification check FAILED

    FAILED --> RETRYING : attempt < max_retries & retryable
    FAILED --> PAUSED_FOR_INTERVENTION : retries exhausted OR non-retryable

    RETRYING --> RUNNING : Backoff elapsed & recovery prompt sent

    PAUSED_FOR_INTERVENTION --> READY : Human fixed & resumed
    PAUSED_FOR_INTERVENTION --> STOPPED : User aborted run

    COMPLETED --> [*]
    SKIPPED --> [*]
    STOPPED --> [*]
```

---

## 2. நிலைகளின் விளக்கம் மற்றும் Guard Conditions

| நிலை (State) | விளக்கம் (Meaning) | அனுமதிக்கப்படும் அடுத்த நிலைகள் (Allowed Next States) |
| :--- | :--- | :--- |
| `PENDING` | பணி பதிவு செய்யப்பட்டது; dependencies இன்னும் முடியவில்லை | `READY`, `SKIPPED` |
| `READY` | அனைத்து dependencies முடிந்தன; இயக்கத்திற்குத் தயார் | `WAITING_FOR_APPROVAL`, `SUBMITTED`, `PAUSED` |
| `WAITING_FOR_APPROVAL` | மனித ஒப்புதலுக்காகக் காத்திருக்கிறது | `SUBMITTED`, `PAUSED_FOR_INTERVENTION`, `STOPPED` |
| `SUBMITTED` | `idempotency_key` பதிவு செய்யப்பட்டு adapter-க்கு அனுப்பப்பட்டது | `RUNNING`, `FAILED` |
| `RUNNING` | AI coding agent பணியைச் செயல்படுத்துகிறது | `VERIFYING`, `FAILED`, `STOPPED` |
| `VERIFYING` | `VerificationEngine` சுயாதீன சோதனைகளை இயக்குகிறது | `COMPLETED`, `FAILED` |
| `COMPLETED` | **Verification PASS ஆன பின் மட்டுமே** அடையும் இறுதி வெற்றி நிலை | *(Terminal)* |
| `FAILED` | Agent தோல்வி, timeout, அல்லது verification தோல்வி | `RETRYING`, `PAUSED_FOR_INTERVENTION` |
| `RETRYING` | Backoff காத்திருப்பு மற்றும் error-context prompt தயாரிப்பு | `RUNNING` |
| `PAUSED_FOR_INTERVENTION` | மனிதத் தலையீட்டிற்காக நிறுத்தப்பட்டது | `READY`, `STOPPED` |
| `PAUSED` | பயனர் `pause` கட்டளையால் இடைநிறுத்தப்பட்டது | `READY`, `STOPPED` |
| `STOPPED` | பயனரால் நிரந்தரமாக நிறுத்தப்பட்டது | *(Terminal)* |
| `SKIPPED` | நிபந்தனைப்படி தவிர்க்கப்பட்டது | *(Terminal)* |

---

## 3. கடுமையான நிலை மாற்றத் தடைகள் (Forbidden Transitions)

- `RUNNING → COMPLETED` நேரடியாக **தடை செய்யப்பட்டுள்ளது** (`VERIFYING` கட்டாயம்).
- `PENDING → SUBMITTED` நேரடியாக **தடை செய்யப்பட்டுள்ளது** (`READY` + `ApprovalManager` கட்டாயம்).
- எந்தவொரு terminal நிலையிலிருந்தும் (`COMPLETED`, `STOPPED`, `SKIPPED`) பிற நிலைகளுக்குத் தானியங்கி மாற்றம் அனுமதிக்கப்படாது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Workflow Engine விவரக்குறிப்பு](01-WORKFLOW-ENGINE-SPEC.md)
- [Verification & Recovery விவரக்குறிப்பு](03-VERIFICATION-AND-RECOVERY-SPEC.md)
- [Domain Models](../02-architecture/03-DOMAIN-MODELS.md)
