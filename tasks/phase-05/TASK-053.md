---
id: TASK-053
title: TokenBudgeter and Deterministic Prompt Hashing
phase: PHASE-05
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-052"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `TokenBudgeter` and `PromptEngine` facade producing deterministic `RenderedPrompt` records with SHA-256 hashes and P3-to-P0 priority trimming.

# Scope
Token estimation, priority-ordered context trimming, and SHA-256 hashing.

# Instructions
1. Implement priority trimming (`P3` older summaries -> `P2` rules excerpts -> `P1` details; never truncate `P0` Objective/Constraints/Verification).
2. Compute deterministic SHA-256 hash over normalized UTF-8 prompt text.
3. Throw clear exception if `P0` alone exceeds hard `max_prompt_tokens`.
4. Test identical inputs produce identical hashes and oversized `P3` context trims cleanly.

# Technical Requirements
- Deterministic hash across runs and OS line endings (`\n` normalized).

# Constraints
- Must never drop `# Verification Commands` or `# Constraints` during trimming.

# Expected Files
- `flowpilot-prompt/src/main/java/dev/flowpilot/prompt/budget/TokenBudgeter.java`
- `flowpilot-prompt/src/main/java/dev/flowpilot/prompt/DefaultPromptEngine.java`
- `flowpilot-prompt/src/test/java/dev/flowpilot/prompt/DefaultPromptEngineTest.java`

# Acceptance Criteria
- `P0` preserved 100% under budget pressure; hash determinism verified.

# Verification Commands
- `mvn -pl flowpilot-prompt test`

# Failure Conditions
- `P0` truncated or hash varies across identical inputs.

# Completion Requirements
- All `flowpilot-prompt` tests pass with exit code `0`.

# Next Task
- `TASK-055`, `TASK-093`
