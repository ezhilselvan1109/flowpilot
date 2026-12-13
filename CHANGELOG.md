# மாற்றப் பதிவு (Changelog)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT மாற்றப் பதிவு  
**ஆவண எண் (Document ID):** DOC-006  
**பதிப்பு (Version):** 0.1.0  

---

## நோக்கம் (Purpose)

FLOWPILOT திட்டத்தின் ஒவ்வொரு கட்டம் மற்றும் வெளியீட்டில் சேர்க்கப்பட்ட, மாற்றப்பட்ட, அல்லது நீக்கப்பட்ட முக்கிய அம்சங்கள் மற்றும் ஆவணங்களைக் காலவரிசைப்படி பதிவு செய்வதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Semantic Versioning (`MAJOR.MINOR.PATCH`) அடிப்படையில் அனைத்து Phase மற்றும் Release மாற்றங்களையும் உள்ளடக்கியது.

---

## [0.1.0-phase00] - 2026-12-13

### சேர்க்கப்பட்டவை (Added) — PHASE 00 (Documentation & Governance Foundation)
- திட்ட முகப்பு மற்றும் ஆளுமை ஆவணங்கள்: [README.md](README.md), [CONTRIBUTING.md](CONTRIBUTING.md), [CHANGELOG.md](CHANGELOG.md).
- மூல ஆவணப் பகுப்பாய்வு மற்றும் இடைவெளி அறிக்கை (`Complete-Project-Specification.txt` மற்றும் `Sequential AI Workflow Framework.txt` களஞ்சியத்தில் இல்லை என்ற வெளிப்படையான பதிவுடன்).
- முழுமையான தேவைகள் ஆவணங்கள் (`FR`, `NFR`, `User Stories`, `Use Cases`, `Traceability Matrix`).
- System Architecture, 16-Module Component Architecture, Domain Models, Data Flow, SQLite Database Design, Security Architecture, மற்றும் 12 ADR ஆவணங்கள்.
- Workflow Engine, Task Lifecycle State Machine, மற்றும் Independent Verification & Recovery விவரக்குறிப்புகள்.
- Agent Adapter Contracts, Antigravity CLI/SDK Integration (`VERIFIED` vs `UNVERIFIED` பிரிவுகளுடன்), மற்றும் IDE UI Automation ஆய்வு ஆவணங்கள்.
- Prompt Engineering மற்றும் Skills Architecture ஆவணங்கள்.
- Development Guidelines, Coding Standards, Phase 00–10 Implementation Plan, Testing Strategy, Operations Runbook, மற்றும் Release Strategy.
- `.flowpilot/` கட்டமைப்பு, விதிகள், மற்றும் templates.
- `workflows/` வரையறைகள் (`sequential.yaml`, `manual.yaml`, `automatic.yaml`, `hybrid.yaml`).
- `skills/` கீழ் 8 Agent Skills (`SKILL.md`).
- `tasks/phase-00/` முதல் `tasks/phase-10/` வரை செயல்பாட்டுப் பணி ஆவணங்கள்.
- `examples/` மாதிரி திட்ட அமைப்பு.

### குறிப்பு (Notes)
- PHASE 00 ஆவணக் கட்டம் மட்டுமே; Java application source code இன்னும் உருவாக்கப்படவில்லை.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [PHASE 00 நிறைவு அறிக்கை](docs/00-overview/PHASE-00-COMPLETION-REPORT.md)
- [வெளியீட்டு உத்தி](docs/09-release/01-RELEASE-STRATEGY.md)
