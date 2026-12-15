---
name: prompt-generation
description: >-
  Use this skill to assemble deterministic, context-bounded, actionable execution prompts for AI coding agents from task documents, active project rules, prior task outputs, and failure logs.
---

# Prompt Generation Skill

## 1. Skill Name
`prompt-generation`

## 2. Description
A reusable Agent Skill that assembles deterministic, token-budgeted execution prompts for AI coding agents by combining task specifications, active project rules, dependency summaries, and prior retry failure logs.

## 3. When to Use
- When preparing the prompt for the next eligible `READY` task before agent submission.
- During `RETRYING` to assemble a failure-enriched recovery prompt.

## 4. When Not to Use
- While a task is still `PENDING` with unsatisfied dependencies.

## 5. Required Input
- Target `TASK-XXX.md` definition.
- Active project rules (`.flowpilot/rules/*.md`).
- Prompt template (`.flowpilot/templates/prompt-template.md`) and `TokenBudget`.
- Prior failure logs (for retry attempts).

## 6. Execution Procedure
1. Extract Objective, Scope, Instructions, Technical Requirements, Constraints, Expected Files, and Verification Commands from the task definition.
2. Attach active project rules and concise summaries of completed direct dependencies.
3. On retry (`attempt > 1`), inject the bounded, redacted `stderr`/`stdout` failure excerpt from the prior `VerificationReport`.
4. If the assembled prompt exceeds `TokenBudget`, trim lowest-priority `P3` context first while preserving `P0` (Objective, Constraints, Verification Commands) intact.
5. Redact any secret patterns and compute a deterministic SHA-256 prompt hash.

## 7. Expected Output
- Rendered English Markdown prompt and deterministic SHA-256 hash.

## 8. Validation Rules
- Rendered prompt must contain `Expected Files`, `Constraints`, and `Verification Commands`.
- Sensitive patterns (`API_KEY`, tokens, passwords) must be redacted.

## 9. Failure Handling
- If a mandatory template placeholder is unresolved or `P0` alone exceeds the hard token ceiling, halt prompt rendering with a `ConfigurationException`.

## 10. Example Usage
```text
Use the `prompt-generation` skill to build Attempt 2 prompt for TASK-022 including the SQLite migration test failure stderr.
```
