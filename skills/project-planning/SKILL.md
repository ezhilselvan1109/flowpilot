---
name: project-planning
description: >-
  Use this skill when starting a new software project or major milestone to transform high-level goals and specifications into a structured project overview, architecture plan, phase roadmap, and governance setup.
---

# Project Planning Skill

## 1. Skill Name
`project-planning`

## 2. Description
ஒரு மென்பொருள் திட்டத்தின் இலக்குகள், தொழில்நுட்பத் தேர்வுகள், கட்டிடக்கலை எல்லைகள் மற்றும் கட்டம்-வாரியான வளர்ச்சிப் பாதையை (Phase Roadmap) தெளிவான ஆவண அடிப்படையிலான திட்டமாக வடிவமைக்கும் மறுபயன்பாட்டு Agent Skill.

## 3. When to Use
- புதிய மென்பொருள் திட்டம் தொடங்கும்போது (`Phase 00` / discovery).
- சிக்கலான feature அல்லது rewrite-க்கு முன் modules, constraints மற்றும் milestones வரையறுக்க வேண்டியிருக்கும்போது.

## 4. When Not to Use
- ஏற்கனவே தெளிவான task breakdown உள்ள நிலையில் உடனடி bug fix செய்யும்போது (`task-execution` அல்லது `error-recovery` பயன்படுத்தவும்).
- Single-line configuration மாற்றம் செய்யும்போது.

## 5. Required Input
- Project vision / problem statement.
- Confirmed technology stack constraints (language, runtime, DB, interface).
- Existing workspace files அல்லது specification documents (உள்ளதெனில்).

## 6. Execution Procedure
1. Workspace-ஐ ஆராய்ந்து ஏற்கனவே உள்ள ஆவணங்கள் மற்றும் குறியீடுகளைக் கண்டறியவும்.
2. கிடைக்காத அல்லது தெளிவற்ற தகவல்களைக் கற்பனை செய்யாமல் `UNVERIFIED` / `OPEN QUESTION` எனப் பதிவு செய்யவும்.
3. Project Overview, Scope (In-Scope / Out-of-Scope), மற்றும் Confirmed Architecture Decisions அட்டவணைப்படுத்தவும்.
4. System modules மற்றும் அவற்றுக்கிடையேயான boundaries-களை Mermaid flowchart மூலம் வரையறுக்கவும்.
5. Phase-00 முதல் இறுதி release வரையிலான dependency-ordered roadmap உருவாக்கவும்.

## 7. Expected Output
- `00-PROJECT-OVERVIEW.md`
- `01-SOURCE-SPEC-ANALYSIS.md` (இடைவெளிகள் மற்றும் திறந்த கேள்விகளுடன்)
- Phase roadmap மற்றும் ADR பட்டியல்.

## 8. Validation Rules
- Out-of-scope அம்சங்கள் தெளிவாகப் பிரிக்கப்பட்டிருக்க வேண்டும்.
- Confirmed user decisions எதுவும் மாற்றப்பட்டிருக்கக் கூடாது.
- Phase dependencies-இல் சுழற்சி (cycle) இருக்கக் கூடாது.

## 9. Failure Handling
- மூல விவரக்குறிப்பு கோப்பு காணவில்லை எனில், அதை வெளிப்படையாகப் பதிவு செய்து கிடைக்கும் தரவைக் கொண்டு தொடரவும்.
- தொழில்நுட்பத் தேர்வுகளில் முரண்பாடு இருந்தால் ADR proposal உருவாக்கி மனித மதிப்பாய்வுக்குக் குறிக்கவும்.

## 10. Example Usage
```text
Apply the `project-planning` skill to analyze the workspace specs for an e-commerce inventory service in Java 21 and produce the phase roadmap and ADR index.
```
