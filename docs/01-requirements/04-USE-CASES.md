# பயன்பாட்டு நிலைகள் (Use Cases)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT விரிவான பயன்பாட்டு நிலைகள்  
**ஆவண எண் (Document ID):** DOC-104  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

பயனர்கள் மற்றும் வெளிப்புற அமைப்புகள் FLOWPILOT உடன் எவ்வாறு தொடர்பு கொள்கின்றன என்பதற்கான படிப்படியான இயக்க ஓட்டங்களையும் (Main Flow, Alternate Flow, Exception Flow) நிலை மாற்றங்களையும் விவரிப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

திட்டத் தொடக்கம், தானியங்கி தொடர் இயக்கம், மனித ஒப்புதல் (Manual/Hybrid), பிழை மீட்பு மற்றும் Crash Recovery ஆகிய முக்கிய பயன்பாட்டு நிலைகளை உள்ளடக்கியது.

---

## UC-001: தானியங்கி தொடர் பணி இயக்கம் (Sequential Automatic Execution)

- **Actor:** Developer, AI Coding Agent (`AntigravityCliAdapter`)
- **Preconditions:** `.flowpilot/project.yaml` மற்றும் `workflows/automatic.yaml` செல்லுபடியானவை; பணிகள் `tasks/`-இல் உள்ளன; `flowpilot validate` pass ஆகியுள்ளது.
- **Main Flow:**
  1. Developer `flowpilot run --workflow workflows/automatic.yaml` இயக்குகிறார்.
  2. `WorkflowEngine` SQLite-இல் புதிய `WorkflowRun` உருவாக்குகிறது.
  3. Dependency இல்லாத முதல் பணி `PENDING → READY → SUBMITTED → RUNNING` என மாறுகிறது.
  4. `PromptEngine` பணி விவரம் + விதிகள் + context கொண்டு prompt உருவாக்குகிறது.
  5. `AgentRouter` தேர்ந்தெடுத்த `AgentAdapter` வழியாக prompt-ஐச் சமர்ப்பிக்கிறது.
  6. Agent பணி முடிந்தவுடன் `RUNNING → VERIFYING` நிலைக்கு மாறுகிறது.
  7. `VerificationEngine` expected files மற்றும் `Verification Commands`-களை இயக்குகிறது.
  8. அனைத்துச் சோதனைகளும் pass ஆனால் பணி `COMPLETED` எனக் குறிக்கப்பட்டு, அடுத்த சார்புப் பணி தானாக `READY` ஆகிறது.
- **Exception Flow:** Verification தோல்வியடைந்தால் `UC-003` (Retry & Recovery) தூண்டப்படுகிறது.

```mermaid
sequenceDiagram
    actor Dev as Developer
    participant CLI as CLI Interface
    participant WE as WorkflowEngine
    participant PE as PromptEngine
    participant AA as AgentAdapter
    participant VE as VerificationEngine
    participant DB as SQLite Store

    Dev->>CLI: flowpilot run --workflow automatic.yaml
    CLI->>WE: startRun(workflowId)
    WE->>DB: saveRun(RUNNING)
    loop Next READY Task
        WE->>PE: buildPrompt(task, context)
        PE-->>WE: RenderedPrompt
        WE->>DB: updateState(SUBMITTED, idempotencyKey)
        WE->>AA: submit(request)
        AA-->>WE: AgentResult(FINISHED)
        WE->>VE: verify(task)
        alt Verification Passed
            VE-->>WE: VerificationReport(PASS)
            WE->>DB: updateState(COMPLETED)
        else Verification Failed
            VE-->>WE: VerificationReport(FAIL, logs)
            WE->>DB: updateState(FAILED -> RETRYING)
        end
    end
    WE-->>CLI: RunCompletedSummary
```

---

## UC-002: மனித ஒப்புதல் மற்றும் கலப்பின இயக்கம் (Manual & Hybrid Approval Flow)

- **Actor:** Developer / Tech Lead
- **Preconditions:** Workflow `MANUAL` அல்லது `HYBRID` முறையில் இயங்குகிறது; பணி `READY` நிலையில் உள்ளது.
- **Main Flow:**
  1. `ApprovalManager` பணிக்கு ஒப்புதல் தேவையா எனப் பார்க்கிறது (`MANUAL` எனில் எப்போதும்; `HYBRID` எனில் `HIGH` risk அல்லது `execution_mode: MANUAL` பணிகளுக்கு).
  2. பணி `READY → WAITING_FOR_APPROVAL` நிலைக்குச் சென்று rendered prompt preview-ஐக் காட்டுகிறது.
  3. Developer `flowpilot approve --task TASK-XXX` (அல்லது interactive prompt-இல் `y`) கொடுக்கிறார்.
  4. `ApprovalManager` ஒப்புதலை `audit_events`-இல் பதிவு செய்கிறது; பணி `SUBMITTED → RUNNING` எனத் தொடர்கிறது.
- **Alternate Flow:** Developer `reject` செய்தால் பணி `PAUSED_FOR_INTERVENTION` நிலைக்குச் செல்கிறது.

---

## UC-003: சரிபார்ப்புத் தோல்வி, மறுமுயற்சி மற்றும் மனிதத் தலையீடு (Verification Failure & Intervention)

- **Actor:** System (`RetryAndRecoveryEngine`), Developer
- **Preconditions:** `VerificationEngine` exit code != 0 அல்லது எதிர்பார்க்கப்பட்ட கோப்பு காணவில்லை எனக் கண்டறிந்துள்ளது.
- **Main Flow:**
  1. பணி `VERIFYING → FAILED` என மாறுகிறது.
  2. `retryCount < maxRetries` எனில், `FAILED → RETRYING → RUNNING` என மாறி, தோல்விப் பதிவுகளுடன் புதிய recovery prompt அனுப்பப்படுகிறது.
  3. `retryCount == maxRetries` எனில், `FAILED → PAUSED_FOR_INTERVENTION` நிலைக்குச் சென்று run இடைநிறுத்தப்படுகிறது.
  4. Developer சிக்கலைத் தீர்த்து `flowpilot resume --run <runId>` இயக்கியதும் பணி மீண்டும் `READY` நிலையை அடைகிறது.

---

## UC-004: செயலிழப்பு மீட்பு (Crash Recovery & Resume)

- **Actor:** Developer / CI Engineer
- **Preconditions:** முந்தைய `WorkflowRun` திடீரென நின்றது (`RUNNING` அல்லது `SUBMITTED` நிலையில் lock எஞ்சியுள்ளது).
- **Main Flow:**
  1. பயனர் `flowpilot resume` இயக்குகிறார்.
  2. `ExecutionStateManager` SQLite checkpoint-இல் கடைசி நிலையைப் படிக்கிறது.
  3. Stale lease lock உள்ள `RUNNING` பணியை agent handle status சரிபார்த்து, முடிந்திருந்தால் `VERIFYING` நிலைக்கும், இல்லையெனில் duplicate submission இன்றி மீட்பு நிலைக்கும் நகர்த்துகிறது.
  4. `COMPLETED` பணிகள் தவிர்க்கப்பட்டு, அடுத்த `PENDING/READY` பணியிலிருந்து தொடர்கிறது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [செயல்பாட்டுத் தேவைகள்](01-FUNCTIONAL-REQUIREMENTS.md)
- [Workflow Engine விவரக்குறிப்பு](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Task Lifecycle விவரக்குறிப்பு](../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
