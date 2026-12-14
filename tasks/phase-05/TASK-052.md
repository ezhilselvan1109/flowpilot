---
id: TASK-052
title: PromptContextAssembler and Retry Failure Injection
phase: PHASE-05
priority: HIGH
status: COMPLETED
dependencies: ["TASK-051"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `PromptContextAssembler` to gather active rules, summaries of completed dependency tasks, and bounded redacted failure logs on retries.

# Scope
Context assembly and retry error enrichment inside `flowpilot-prompt`.

# Instructions
1. Extract `TaskDefinition` fields into structured prompt context.
2. Include concise summaries of direct completed dependencies.
3. On retry (`attempt > 1`), inject redacted stderr/stdout (capped at last 80 lines) from `VerificationReport`.
4. Write golden snapshot tests for initial and retry prompts.

# Technical Requirements
- Apply `SecretRedactor` to all assembled context before rendering.

# Constraints
- Never inject raw secret environment variables into prompts.

# Expected Files
- `flowpilot-prompt/src/main/java/dev/flowpilot/prompt/context/PromptContextAssembler.java`
- `flowpilot-prompt/src/test/java/dev/flowpilot/prompt/context/PromptContextAssemblerTest.java`

# Acceptance Criteria
- Golden prompt tests pass for both Attempt 1 and Attempt 2 retry scenarios.

# Verification Commands
- `mvn -pl flowpilot-prompt test -Dtest=PromptContextAssemblerTest`

# Failure Conditions
- Missing failure context on retry or unredacted secret in prompt.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-053`
