---
id: TASK-051
title: PromptTemplateEngine and Variable Interpolation
phase: PHASE-05
priority: HIGH
status: PENDING
dependencies: ["TASK-032"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `PromptTemplateEngine` in `flowpilot-prompt` to render `.flowpilot/templates/prompt-template.md` with strict variable validation.

# Scope
Template placeholder parsing (`{{var}}`) and missing-variable detection.

# Instructions
1. Load template content via `DocumentManager`.
2. Replace placeholders cleanly without regex escaping bugs (`Matcher.quoteReplacement`).
3. Throw `ConfigurationException` if any required placeholder remains unresolved.
4. Add unit tests including Tamil + English multiline task content.

# Technical Requirements
- Support all placeholders in `.flowpilot/templates/prompt-template.md`.

# Constraints
- Pure string/template rendering without executing embedded code.

# Expected Files
- `flowpilot-prompt/src/main/java/dev/flowpilot/prompt/template/PromptTemplateEngine.java`
- `flowpilot-prompt/src/test/java/dev/flowpilot/prompt/template/PromptTemplateEngineTest.java`

# Acceptance Criteria
- Unresolved placeholders fail fast; valid inputs produce clean rendered Markdown.

# Verification Commands
- `mvn -pl flowpilot-prompt test -Dtest=PromptTemplateEngineTest`

# Failure Conditions
- Silent `{{missing}}` leakage or broken `$` / `\` characters in code blocks.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-052`
