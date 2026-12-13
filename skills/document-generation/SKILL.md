---
name: document-generation
description: >-
  Use this skill to generate standardized, implementation-ready technical documentation, Architecture Decision Records (ADRs), and workflow/design specs with consistent metadata, diagrams, and cross-references.
---

# Documentation Generation Skill

## 1. Skill Name
`document-generation`

## 2. Description
தரப்படுத்தப்பட்ட metadata (Document ID, Version, Purpose, Scope), Mermaid வரைபடங்கள், குறியீட்டு ஒப்பந்தங்கள், மற்றும் தொடர்புடைய ஆவண இணைப்புகளுடன் implementation-ready தொழில்நுட்ப ஆவணங்களை உருவாக்கும் Agent Skill.

## 3. When to Use
- Architecture, Requirements, Database Design, Security, API Contracts, அல்லது ADR ஆவணங்களை உருவாக்கும்போது.
- புதிய module சேர்த்த பிறகு ஆவணங்களைத் தரப்படுத்திப் புதுப்பிக்கும்போது.

## 4. When Not to Use
- குறியீடு எழுத வேண்டிய implementation பணிகளுக்குப் பதிலாக ஆவணம் மட்டும் எழுதி நிறுத்தக் கூடாது (`task-execution` பயன்படுத்தவும்).

## 5. Required Input
- Target document type (`Requirement`, `Architecture`, `ADR`, `Runbook`).
- Primary language policy மற்றும் technical identifiers list.
- Verified facts, schemas, மற்றும் reference links.

## 6. Execution Procedure
1. ஆவண வகைக்குப் பொருத்தமான template-ஐப் (எ.கா: `adr-template.md`) படிக்கவும்.
2. Document Title, Document ID, Version, Purpose, Scope ஆகியவற்றை மேல் பகுதியில் அமைக்கவும்.
3. Implementation-ready விவரங்கள் (interfaces, schemas, state transitions) மற்றும் Mermaid diagram சேர்க்கவும்.
4. சரிபார்க்கப்படாத வெளிப்புற API/CLI தகவல்களை `UNVERIFIED` எனத் தெளிவாகக் குறிக்கவும்.
5. Related Documents பிரிவில் உள்ள அனைத்து relative paths-களும் உண்மையிலேயே உள்ளதா எனச் சரிபார்க்கவும்.

## 7. Expected Output
- முழுமையான, placeholder இல்லாத Markdown ஆவணம் மற்றும் valid Mermaid syntax.

## 8. Validation Rules
- Empty placeholder sections (`TBD`, `TODO`) விடக் கூடாது.
- Every relative link must resolve to an existing or planned file in the same commit.
- ADR-களில் Context, Decision, Alternatives, Advantages, Disadvantages, Consequences, Status அனைத்தும் இருக்க வேண்டும்.

## 9. Failure Handling
- தேவையான தொழில்நுட்பத் தகவல் இல்லாவிட்டால் கற்பனையாக நிரப்பாமல், அதை `UNVERIFIED` / `Open Question` எனப் பதிவு செய்யவும்.

## 10. Example Usage
```text
Use the `document-generation` skill to author ADR-003 for SQLite WAL persistence in docs/02-architecture/ADR/ADR-003-sqlite-persistence.md.
```
