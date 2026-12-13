# ADR-005: Markdown + YAML Frontmatter Task Documents

**ஆவணத் தலைப்பு (Document Title):** ADR-005 — Markdown Task Documents  
**ஆவண எண் (Document ID):** ADR-005  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

FLOWPILOT பணிகளை (tasks) எவ்வாறு கோப்புகளாகச் சேமித்து parse செய்வது என்பதைத் தீர்மானித்தல்.

## Context

ஒவ்வொரு பணியும் மனிதர்களும் AI coding agents-களும் படிக்கக்கூடிய விரிவான instructions-ஐக் கொண்டிருக்க வேண்டும்; அதே சமயம் machine-readable metadata (ID, dependencies, retries, mode) தேவை.

## Decision

ஒவ்வொரு பணியும் `tasks/phase-XX/TASK-XXX.md` என்ற தனி Markdown கோப்பாக இருக்கும். கோப்பின் மேல் பகுதியில் **YAML frontmatter** (`id`, `title`, `phase`, `priority`, `status`, `dependencies`, `execution_mode`, `max_retries`) மற்றும் கீழ் பகுதியில் தரப்படுத்தப்பட்ட Markdown பிரிவுகள் (`# Objective`, `# Acceptance Criteria`, `# Verification Commands`, முதலியன) இருக்கும்.

## Alternatives

1. **Single monolithic `tasks.yaml`:** பெரிய திட்டங்களில் Git merge conflicts அதிகமாகும்; நீண்ட instructions எழுத வசதியாக இருக்காது.
2. **Database-only tasks:** Git history, PR review மற்றும் developer editing சாத்தியமில்லை.

## Advantages

- 1 task = 1 file என்பதால் merge conflicts குறைவு.
- Git-இல் முழுத் திட்டப் பணிகளும் version-controlled ஆக இருக்கும்.
- Prompt Engine நேரடியாக task sections-ஐ prompt-ஆக மாற்றலாம்.

## Disadvantages

- கோப்பு முறைமையிலும் SQLite-இலும் task metadata-வை sync செய்ய வேண்டும் (`TaskManager` + checksum மூலம் தீர்க்கப்படும்).

## Consequences

- Frontmatter schema validator கட்டாயமாக்கப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Task Template](../../../.flowpilot/templates/task-template.md)
- [Task Lifecycle விவரக்குறிப்பு](../../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
