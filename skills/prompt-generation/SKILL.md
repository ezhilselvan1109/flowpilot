---
name: prompt-generation
description: >-
  Use this skill to assemble deterministic, context-bounded, actionable execution prompts for AI coding agents from task documents, active project rules, prior task outputs, and failure logs.
---

# Prompt Generation Skill

## 1. Skill Name
`prompt-generation`

## 2. Description
Task ஆவணம், திட்ட விதிகள், முந்தைய பணிகளின் முடிவுகள் மற்றும் மறுமுயற்சித் தோல்விப் பதிவுகளை இணைத்து AI coding agent-க்கான துல்லியமான, token-budgeted execution prompt-ஐ உருவாக்கும் Agent Skill.

## 3. When to Use
- அடுத்த `READY` பணியை AI agent-க்குச் சமர்ப்பிக்கும் முன் prompt தயார் செய்யும்போது.
- `RETRYING` நிலையில் முந்தைய verification error context-உடன் recovery prompt உருவாக்கும்போது.

## 4. When Not to Use
- Task இன்னும் `PENDING` நிலையில் (dependencies முடியாமல்) இருக்கும்போது.

## 5. Required Input
- Target `TASK-XXX.md` ஆவணம்.
- Active project rules (`.flowpilot/rules/*.md`).
- Prompt template (`.flowpilot/templates/prompt-template.md`) மற்றும் `TokenBudget`.
- Prior failure logs (retry attempt எனில்).

## 6. Execution Procedure
1. Task-இன் Objective, Scope, Technical Requirements, Constraints, Expected Files, Verification Commands-ஐப் பிரித்தெடுக்கவும்.
2. பொருந்தக்கூடிய rules மற்றும் முந்தைய task-களின் சுருக்கத்தைச் சேர்க்கவும்.
3. Retry எனில், முந்தைய attempt-இன் redacted failure output (bounded lines) சேர்க்கவும்.
4. Token budget மீறப்பட்டால் P3 context-ஐ முதலில் சுருக்கவும்; P0 (Objective, Constraints, Verification Commands) ஒருபோதும் வெட்டப்படாது.
5. Secrets எதுவும் இல்லை எனச் சரிபார்த்து SHA-256 prompt hash உருவாக்கவும்.

## 7. Expected Output
- Rendered Markdown prompt மற்றும் SHA-256 hash.

## 8. Validation Rules
- Rendered prompt must contain `Expected Files`, `Constraints`, and `Verification Commands`.
- Secret patterns (`API_KEY`, tokens) must be redacted.

## 9. Failure Handling
- Mandatory template variable விடுபட்டிருந்தால் prompt generation-ஐ நிறுத்தி configuration error எழுப்பவும்.

## 10. Example Usage
```text
Use the `prompt-generation` skill to build Attempt 2 prompt for TASK-022 including the SQLite migration test failure stderr.
```
