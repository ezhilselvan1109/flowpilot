# Prompt Engineering கட்டிடக்கலை (Prompt Engineering Architecture)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Prompt Engine வடிவமைப்பு  
**ஆவண எண் (Document ID):** DOC-501  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

Markdown task ஆவணங்கள், திட்ட விதிகள், முந்தைய பணிகளின் முடிவுகள், மற்றும் தோல்விப் பதிவுகளை இணைத்து AI coding agent-க்குத் துல்லியமான, deterministic மற்றும் token-budgeted prompt-களை உருவாக்கும் `PromptEngine` கட்டிடக்கலையை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`flowpilot-prompt` module மற்றும் `.flowpilot/templates/prompt-template.md` ஆகியவற்றிற்குப் பொருந்தும்.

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

## 2. Prompt Sections & Priority Order (Token Budget Trimming)

Token வரம்பு (எ.கா: `max_prompt_tokens: 16000`) தாண்டினால் கீழ்க்காணும் முன்னுரிமைப்படி குறைந்த முன்னுரிமைத் தகவல்கள் முதலில் சுருக்கப்படும்:

1. **P0 (Never Truncated):** Task ID, Objective, Constraints, Acceptance Criteria, Verification Commands, Security Rules.
2. **P1 (High Priority):** Expected Files, Technical Requirements, Previous Attempt Failure Summary (retry எனில்).
3. **P2 (Medium Priority):** Active Coding Standards & Rules, Related Architecture doc excerpts.
4. **P3 (Trim First):** Older completed tasks summary, verbose directory trees.

## 3. Output Contract & Determinism

- ஒரே `TaskDefinition`, ஒரே rule checksums, மற்றும் ஒரே attempt context-க்கு `PromptEngine` எப்போதும் ஒரே SHA-256 `prompt_hash`-ஐ உருவாக்கும்.
- Prompt-இன் இறுதியில் AI agent பின்பற்ற வேண்டிய Output Contract (மாற்றப்பட்ட கோப்புகள், run செய்த checks, அறியப்பட்ட வரம்புகள்) தெளிவாகச் சேர்க்கப்படும்; ஆனால் இறுதி `COMPLETED` நிலை எப்போதும் `VerificationEngine`-ஆல் மட்டுமே தீர்மானிக்கப்படும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Skills Architecture](02-SKILLS-ARCHITECTURE.md)
- [Prompt Template](../../.flowpilot/templates/prompt-template.md)
- [Prompt Generation Skill](../../skills/prompt-generation/SKILL.md)
