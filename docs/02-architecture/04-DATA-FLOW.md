# தரவு ஓட்டம் (Data Flow Architecture)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT தரவு ஓட்ட விவரக்குறிப்பு  
**ஆவண எண் (Document ID):** DOC-204  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT அமைப்புக்குள் ஆவணங்கள், task definitions, prompts, agent responses, verification outputs மற்றும் checkpoints ஆகியவை எந்த வரிசையில் எவ்வாறு பாய்கின்றன என்பதைத் தெளிவுபடுத்துவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Configuration load stage, orchestration loop, verification feedback loop, மற்றும் SQLite audit pipeline ஆகியவற்றை உள்ளடக்கியது.

---

## 1. End-to-End Orchestration Data Flow

```mermaid
flowchart TD
    A[".flowpilot/project.yaml + workflows/*.yaml"] --> B["ProjectManager & WorkflowParser"]
    C["tasks/phase-XX/*.md"] --> D["TaskManager (Markdown + Frontmatter -> DAG)"]
    B --> E["WorkflowEngine"]
    D --> E
    E --> F{"ApprovalManager (Mode Check)"}
    F -->|Approved / Auto| G["PromptEngine"]
    D --> G
    H[".flowpilot/rules/ & templates/"] --> G
    I[("SQLite Checkpoint & Prior Results")] --> G
    G --> J["RenderedPrompt + IdempotencyKey"]
    J --> K["AgentRouter -> Selected AgentAdapter"]
    K --> L["AI Coding Agent Execution"]
    L --> M["Workspace Changes"]
    M --> N["VerificationEngine"]
    N -->|PASS| O["Mark COMPLETED + Save Checkpoint"]
    N -->|FAIL| P["RetryAndRecoveryEngine"]
    P -->|Retry Allowed| G
    P -->|Retries Exhausted| Q["PAUSED_FOR_INTERVENTION"]
```

---

## 2. Error Context Feedback Flow (மறுமுயற்சித் தரவு ஓட்டம்)

ஒரு பணி `VERIFYING` கட்டத்தில் தோல்வியடைந்தால்:
1. `VerificationEngine` தோல்வியடைந்த command, exit code, மற்றும் stderr-இன் சுருக்கத்தை (redacted & bounded to max lines) `FailureDetails` ஆக உருவாக்குகிறது.
2. `ExecutionStateManager` இதை SQLite-இல் `task_attempts` அட்டவணையில் சேமிக்கிறது.
3. அடுத்த `RETRYING → RUNNING` சுழற்சியில், `PromptEngine` அந்த `FailureDetails`-ஐப் புதிய prompt-இன் `## Previous Verification Failure` பிரிவில் இணைத்து AI agent-க்கு அனுப்புகிறது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கணினி கட்டிடக்கலை](01-SYSTEM-ARCHITECTURE.md)
- [Workflow Engine விவரக்குறிப்பு](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Prompt Engineering கட்டிடக்கலை](../05-prompt-engineering/01-PROMPT-ENGINEERING-ARCHITECTURE.md)
