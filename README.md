# FLOWPILOT — Sequential AI Task Orchestration Framework

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT — திட்ட முகப்பு மற்றும் வழிகாட்டி  
**ஆவண எண் (Document ID):** DOC-000  
**பதிப்பு (Version):** 0.1.0-phase00  
**நிலை (Status):** PHASE 00 — Governance & Documentation Foundation (JAVA IMPLEMENTATION NOT STARTED)

---

## நோக்கம் (Purpose)

**FLOWPILOT** (*Sequential AI Task Orchestration Framework*) என்பது ஆவணங்களை அடிப்படையாகக் கொண்டு (document-driven) முழுமையான மென்பொருள் மேம்பாட்டுச் செயல்முறையைத் திட்டமிட்டு, தொடர் பணிகளாகப் (sequential tasks) பிரித்து, prompt-களைத் தானாக உருவாக்கி, AI coding agents-களுக்குச் சமர்ப்பித்து, சுயாதீன சரிபார்ப்புக்குப் (independent verification) பிறகு அடுத்த பணியைத் தானாக இயக்கும் ஒரு மறுபயன்பாட்டு Java framework ஆகும்.

## வரம்பு (Scope)

இந்த repository-யின் தற்போதைய **PHASE 00** கட்டத்தில், Java application code எதுவும் எழுதப்படாமல், முழுமையான கட்டிடக்கலை (architecture), தேவைகள் (requirements), ADR-கள், workflow definitions, Agent Skills, மற்றும் PHASE 00 முதல் PHASE 10 வரையிலான பணி ஆவணங்கள் (task documents) மட்டுமே உருவாக்கப்பட்டுள்ளன.

---

## முக்கிய பிரச்சனையும் தீர்வும் (Problem & Solution)

AI coding agents-களைப் பயன்படுத்தி பெரிய மென்பொருள் திட்டங்களை உருவாக்கும்போது:
1. டெவலப்பர் ஒவ்வொரு பணிக்கும் கைமுறையாக context சேகரித்து prompt எழுத வேண்டியுள்ளது.
2. முந்தைய பணி உண்மையிலேயே வெற்றிகரமாக முடிந்ததா (build, test, file artifacts) என்பதைச் சரிபார்க்காமல் அடுத்த prompt சமர்ப்பிக்கப்படுகிறது.
3. தோல்வி அல்லது context loss ஏற்பட்டால் மீண்டும் முதலில் இருந்து தொடங்க வேண்டிய நிலை ஏற்படுகிறது.

**FLOWPILOT** இவற்றை கீழ்க்காணும் வடிவமைப்பு மூலம் தீர்க்கிறது:

```mermaid
flowchart LR
    Docs["Spec & Design Docs"] --> Tasks["Markdown Task DAG"]
    Tasks --> Engine["Workflow Engine"]
    Engine --> Prompt["Prompt Engine"]
    Prompt --> Router["Agent Router & Adapters"]
    Router --> Agent["AI Agent (Antigravity CLI / SDK / IDE)"]
    Agent --> Verify["Independent Verification Engine"]
    Verify -->|PASS| Next["Next Sequential Task"]
    Verify -->|FAIL| Retry["Retry & Error Recovery"]
```

---

## உறுதிப்படுத்தப்பட்ட தொழில்நுட்ப முடிவுகள் (Confirmed Architecture Decisions)

| கூறு (Component) | உறுதிப்படுத்தப்பட்ட முடிவு (Confirmed Decision) |
| :--- | :--- |
| **Product** | Reusable Framework + Agent Skills + Workflow System |
| **Programming Language** | Java (`Java 21 LTS`) |
| **Build Tool** | Maven |
| **Configuration** | YAML / JSON |
| **Documentation** | Markdown (Tamil primary docs + English technical identifiers) |
| **Initial Database** | SQLite (WAL mode) |
| **Architecture** | Modular, Adapter-based (16 core modules) |
| **Antigravity Integration** | CLI/SDK adapter + IDE UI automation adapter (with optional Python SDK bridge) |
| **Execution Modes** | `MANUAL`, `AUTOMATIC`, `HYBRID` |
| **Primary Interface** | CLI |
| **Future Interface** | Dashboard (Read/Control API ready) |

---

## களஞ்சிய அமைப்பு (Repository Structure)

```text
flowpilot/
├── README.md
├── CONTRIBUTING.md
├── CHANGELOG.md
├── docs/
│   ├── 00-overview/          # திட்ட அறிமுகம், மூல ஆவணப் பகுப்பாய்வு, சொற்களஞ்சியம், Phase 00 அறிக்கை
│   ├── 01-requirements/      # FR, NFR, User Stories, Use Cases, Traceability Matrix
│   ├── 02-architecture/      # System/Component Architecture, Domain Models, Data Flow, DB, Security & ADR/
│   ├── 03-workflow/          # Workflow Engine, Task Lifecycle, Verification & Recovery
│   ├── 04-agent-integration/ # AgentAdapter Contracts, Antigravity CLI/SDK, IDE UI Automation
│   ├── 05-prompt-engineering/# Prompt Engine, Skills Architecture
│   ├── 06-development/       # Guidelines, Coding Standards, Phases & Implementation Plan
│   ├── 07-testing/           # Testing Strategy & Quality Gates
│   ├── 08-operations/        # Logging, Monitoring & Runbook
│   └── 09-release/           # Release Strategy & Versioning
├── .flowpilot/               # Project/Workflow config, Rules & Templates
├── tasks/                    # phase-00 முதல் phase-10 வரையிலான செயல்பாட்டுப் பணி ஆவணங்கள்
├── workflows/                # sequential.yaml, manual.yaml, automatic.yaml, hybrid.yaml
├── skills/                   # 8 மறுபயன்பாட்டு Agent Skills (SKILL.md)
└── examples/                 # மாதிரி திட்டக் கட்டமைப்பு மற்றும் உதாரணங்கள்
```

---

## முக்கிய ஆவண இணைப்புகள் (Related Documents)

- [திட்ட அறிமுகம் மற்றும் நோக்கம்](docs/00-overview/00-PROJECT-OVERVIEW.md)
- [மூல ஆவணப் பகுப்பாய்வு மற்றும் இடைவெளி அறிக்கை](docs/00-overview/01-SOURCE-SPEC-ANALYSIS.md)
- [PHASE 00 நிறைவு அறிக்கை](docs/00-overview/PHASE-00-COMPLETION-REPORT.md)
- [கணினி கட்டிடக்கலை (System Architecture)](docs/02-architecture/01-SYSTEM-ARCHITECTURE.md)
- [கூறு கட்டிடக்கலை (16 Modules)](docs/02-architecture/02-COMPONENT-ARCHITECTURE.md)
- [Architecture Decision Records (ADR Index)](docs/02-architecture/ADR/README.md)
- [Workflow Engine விவரக்குறிப்பு](docs/03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [பங்களிப்பு வழிகாட்டி](CONTRIBUTING.md)
