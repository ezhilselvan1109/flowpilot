---
name: task-verification
description: >-
  Use this skill after an agent reports task completion to independently verify expected files, run verification commands, check workspace boundaries, and produce a pass/fail verification report.
---

# Task Verification Skill

## 1. Skill Name
`task-verification`

## 2. Description
AI agent "பணி முடிந்துவிட்டது" என்று கூறியதை மட்டும் நம்பாமல், எதிர்பார்க்கப்பட்ட கோப்புகள், verification commands (exit code 0), மற்றும் எல்லை விதிகளைச் சுயாதீனமாகச் சரிபார்க்கும் Agent Skill.

## 3. When to Use
- ஒவ்வொரு பணி `RUNNING → VERIFYING` நிலைக்கு வரும்போதும் கட்டாயமாகப் பயன்படுத்தவும்.
- `flowpilot verify` கைமுறையாக இயக்கப்படும்போது.

## 4. When Not to Use
- பணி இன்னும் தொடங்காத `PENDING` நிலையில் பயன்படுத்தத் தேவையில்லை.

## 5. Required Input
- `TaskDefinition` (`Expected Files`, `Acceptance Criteria`, `Verification Commands`, `Constraints`).
- Workspace directory path.

## 6. Execution Procedure
1. `Expected Files` பட்டியலில் உள்ள அனைத்துக் கோப்புகளும் உள்ளனவா மற்றும் non-empty ஆக உள்ளனவா எனச் சரிபார்க்கவும்.
2. Phase/Task constraints மீறப்படவில்லை என்பதை `git status` / `git diff` மூலம் சரிபார்க்கவும்.
3. Security allowlist-க்குள் உள்ள `Verification Commands` அனைத்தையும் இயக்கவும்.
4. ஒவ்வொரு command-ம் exit code `0` தருகிறதா மற்றும் tests skip செய்யப்படவில்லையா எனச் சரிபார்க்கவும்.
5. அனைத்துச் சோதனைகளின் ஆதாரத்துடன் `VerificationReport` (`PASSED` or `FAILED`) உருவாக்கவும்.

## 7. Expected Output
- Structured `VerificationReport` with per-check pass/fail status and captured logs.

## 8. Validation Rules
- Any missing expected file or non-zero command exit code MUST result in `FAILED`.
- Never mark a task `COMPLETED` based solely on agent prose.

## 9. Failure Handling
- சரிபார்ப்பு தோல்வியடைந்தால் தோல்வியடைந்த check, command, exit code மற்றும் stderr-ஐப் பிரித்தெடுத்து `error-recovery` skill-க்கு அனுப்பவும்.

## 10. Example Usage
```text
Use the `task-verification` skill to independently verify TASK-042 before transitioning it from VERIFYING to COMPLETED.
```
