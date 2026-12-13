# Architecture Decision Records (ADR) அட்டவணை

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT ADR அட்டவணை  
**ஆவண எண் (Document ID):** DOC-210  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT திட்டத்தின் அனைத்து முக்கியக் கட்டிடக்கலை மற்றும் தொழில்நுட்ப முடிவுகளையும் (Confirmed & Open Decisions) ஒரே இடத்தில் பட்டியலிடுவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Phase 00 முதல் Phase 10 வரையிலான அனைத்து முக்கியத் தொழில்நுட்பத் தேர்வுகளை உள்ளடக்கியது.

---

## ADR பட்டியல் (ADR Index)

| ADR ID | தலைப்பு (Title) | நிலை (Status) |
| :--- | :--- | :--- |
| [ADR-001](ADR-001-java-21-and-maven.md) | Java 21 LTS மற்றும் Maven Build System | ACCEPTED (Confirmed) |
| [ADR-002](ADR-002-modular-adapter-architecture.md) | Modular Adapter-Based Architecture | ACCEPTED (Confirmed) |
| [ADR-003](ADR-003-sqlite-persistence.md) | SQLite Initial Persistence Layer | ACCEPTED (Confirmed) |
| [ADR-004](ADR-004-yaml-workflow-definitions.md) | YAML Workflow Definitions | ACCEPTED (Confirmed) |
| [ADR-005](ADR-005-markdown-task-documents.md) | Markdown + YAML Frontmatter Task Documents | ACCEPTED (Confirmed) |
| [ADR-006](ADR-006-agent-adapter-abstraction.md) | `AgentAdapter` SPI & `AgentRouter` Abstraction | ACCEPTED |
| [ADR-007](ADR-007-antigravity-integration-strategy.md) | Dual Antigravity Integration Strategy (CLI/SDK + Experimental IDE UI) | ACCEPTED (With Unverified Flags) |
| [ADR-008](ADR-008-execution-modes-manual-auto-hybrid.md) | Manual, Automatic & Hybrid Execution Modes | ACCEPTED (Confirmed) |
| [ADR-009](ADR-009-independent-task-verification.md) | Independent Task Verification Gate | ACCEPTED (Confirmed) |
| [ADR-010](ADR-010-security-and-execution-permissions.md) | Security Boundaries & Execution Permissions | ACCEPTED |
| [ADR-011](ADR-011-optional-python-sdk-bridge-ipc.md) | Optional Python SDK Bridge IPC Boundary | PROPOSED (Open Decision) |
| [ADR-012](ADR-012-cli-primary-and-future-dashboard-api.md) | Primary CLI & Future Dashboard API Boundary | ACCEPTED |

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கணினி கட்டிடக்கலை](../01-SYSTEM-ARCHITECTURE.md)
- [மூல ஆவணப் பகுப்பாய்வு](../../00-overview/01-SOURCE-SPEC-ANALYSIS.md)
