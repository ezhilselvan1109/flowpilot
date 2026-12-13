# Prompt Engineering Architecture

**Document ID:** DOC-501  
**Version:** 1.1.0  

---

## Purpose

This document specifies how `PromptEngine` transforms Markdown task specifications, active project rules, prior task summaries, and verification failure logs into deterministic, token-budgeted execution prompts.

## Scope

Applies to `flowpilot-prompt` and `.flowpilot/templates/prompt-template.md`.

---

## 1. Prompt Assembly Pipeline

```mermaid
flowchart LR
    T["TaskDefinition (MD + YAML)"] --> A["PromptContextAssembler"]
    R[".flowpilot/rules/*.md"] --> A
    P["Prior Completed Task Summaries"] --> A
    F["Previous Attempt Failure Logs (if retry)"] --> A
    A --> B["TokenBudgeter (Priority Trimming)"]
    B --> C["TemplateRenderer (.flowpilot/templates/prompt-template.md)"]
    C --> D["SecretRedactor"]
    D --> E["RenderedPrompt + SHA-256 Hash"]
```

## 2. Priority Tiers and Token Budget Trimming

When assembled context exceeds `max_prompt_tokens` (e.g., `16000`), `TokenBudgeter` trims lower-priority sections first:

1. **P0 (Never Truncated):** Task ID, Objective, Constraints, Acceptance Criteria, Verification Commands, Security Rules.
2. **P1 (High Priority):** Expected Files, Technical Requirements, Previous Attempt Failure Summary (on retries).
3. **P2 (Medium Priority):** Active Coding Standards & Rules, relevant Architecture excerpts.
4. **P3 (Trim First):** Older completed task summaries and verbose workspace listings.

## 3. Output Contract and Determinism

- Given the same `TaskDefinition`, active rule checksums, and attempt context, `PromptEngine` produces an identical normalized UTF-8 payload and SHA-256 `prompt_hash`.
- Every prompt concludes with a mandatory Output Contract instructing the agent to list modified files, executed commands, and unverified areas—while reiterating that final `COMPLETED` status is granted only by `VerificationEngine`.

---

## Related Documents

- [Skills Architecture](02-SKILLS-ARCHITECTURE.md)
- [Prompt Template](../../.flowpilot/templates/prompt-template.md)
- [Prompt Generation Skill](../../skills/prompt-generation/SKILL.md)
