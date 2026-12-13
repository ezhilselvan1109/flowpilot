---
name: error-recovery
description: >-
  Use this skill when task execution or verification fails, to diagnose root causes from logs, decide retryability, prepare failure-enriched recovery prompts, or escalate to human intervention.
---

# Error Recovery Skill

## 1. Skill Name
`error-recovery`

## 2. Description
Verification அல்லது Agent execution தோல்வியடையும்போது, பிழைப் பதிவுகளைப் பகுப்பாய்வு செய்து root cause கண்டறிந்து, பாதுகாப்பான மறுமுயற்சித் திட்டம் உருவாக்கவோ அல்லது மனிதத் தலையீட்டிற்கு (`PAUSED_FOR_INTERVENTION`) நிறுத்தவோ உதவும் Agent Skill.

## 3. When to Use
- ஒரு பணி `VERIFYING → FAILED` நிலைக்கு வரும்போது.
- Workflow `PAUSED_FOR_INTERVENTION` நிலையில் நிற்கும்போது.

## 4. When Not to Use
- முதல் முறையாகச் சாதாரண பணி தொடங்கும்போது (`task-execution` பயன்படுத்தவும்).

## 5. Required Input
- Failed `VerificationReport` அல்லது `AgentOutcome.Failure`.
- Current `attempt_count`, `max_retries`, மற்றும் redacted stderr/stdout.

## 6. Execution Procedure
1. தோல்வியின் வகையை வகைப்படுத்தவும்: Compile/Test error, Missing artifact, Transient timeout, அல்லது Non-retryable (Security/Config/Missing binary).
2. Non-retryable எனில் உடனடியாக `PAUSED_FOR_INTERVENTION` பரிந்துரைக்கவும்.
3. Retryable மற்றும் `attempt_count < max_retries` எனில், stack trace-இல் இருந்து root cause வரிகளை மட்டும் சுருக்கமாகப் பிரித்தெடுக்கவும்.
4. முந்தைய தோல்வியை மீண்டும் செய்யாமல் திருத்துவதற்கான recovery hints-ஐ `prompt-generation` context-இல் சேர்க்கவும்.
5. Retries தீர்ந்திருந்தால், மனிதர் செய்ய வேண்டிய துல்லியமான சரிபார்ப்புப் பட்டியலுடன் (remediation checklist) `PAUSED_FOR_INTERVENTION` அறிக்கை தரவும்.

## 7. Expected Output
- Diagnosis summary + Recovery decision (`RETRY_WITH_CONTEXT` or `PAUSE_FOR_INTERVENTION` with remediation steps).

## 8. Validation Rules
- Retries must never exceed `max_retries`.
- Security policy violations must never be auto-retried.

## 9. Failure Handling
- தொடர்ச்சியாக ஒரே பிழை 2 முறை வந்தால், அதே அணுகுமுறையை மீண்டும் முயற்சிக்காமல் மாற்றுத் தீர்வு அல்லது மனிதத் தலையீட்டைக் கோரவும்.

## 10. Example Usage
```text
Use the `error-recovery` skill to analyze the Maven compilation error from Attempt 1 of TASK-022 and prepare the retry context.
```
