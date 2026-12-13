# கணினி கட்டிடக்கலை (System Architecture)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT கணினி கட்டிடக்கலை  
**ஆவண எண் (Document ID):** DOC-201  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT framework-இன் உயர்நிலை (high-level) கட்டிடக்கலை, Maven multi-module கட்டமைப்பு, அடுக்குகளின் எல்லைகள் (architectural boundaries), மற்றும் வெளிப்புற AI முகவர் ஒருங்கிணைப்பு எல்லைகளை வரையறுப்பதே இந்த ஆவணத்தின் நோக்கமாகும்.

## வரம்பு (Scope)

Java 21 LTS + Maven அடிப்படையிலான core framework, SQLite நிலைத்தன்மை, CLI இடைமுகம், AI agent adapters, மற்றும் எதிர்கால Dashboard API எல்லை ஆகியவற்றை உள்ளடக்கியது.

---

## 1. கட்டிடக்கலை கொள்கைகள் (Architectural Principles)

1. **Hexagonal / Adapter-Based Core:** மைய `WorkflowEngine` எந்தவொரு குறிப்பிட்ட AI agent CLI-யையும் அல்லது UI-யையும் நேரடியாகச் சார்ந்திருக்காது; `AgentAdapter` SPI வழியாக மட்டுமே தொடர்பு கொள்ளும்.
2. **Process-Boundary Isolation:** Java-லிருந்து Python SDK-ஐ நேரடியாக in-process அழைக்க முடியாது என்பதால், `Optional Python SDK Bridge` தனி child process (IPC over NDJSON/HTTP) எல்லையாகவே இயங்கும்.
3. **Zero-Trust Completion:** AI முகவரின் உரைப் பதிலை ஒருபோதும் வெற்றியாகக் கருதாமல், `VerificationEngine` தனித்துச் சரிபார்க்கும்.
4. **Crash-Safe Persistence:** ஒவ்வொரு நிலை மாற்றமும் SQLite WAL mode-இல் ACID transaction ஆகப் பதிவு செய்யப்படும்.
5. **CLI-First, Dashboard-Ready:** முதன்மை இடைமுகம் CLI ஆகும்; ஆனால் core services அனைத்தும் இடைமுக-சுயாதீனமாக (UI-agnostic) வடிவமைக்கப்பட்டு எதிர்கால Dashboard API-க்குத் தயாராக இருக்கும்.

---

## 2. C4 System Context Diagram

```mermaid
flowchart TB
    Dev["Developer / Tech Lead"] -->|CLI Commands| FP["FLOWPILOT Orchestrator (Java 21)"]
    FP -->|Read/Watch Specs & Tasks| Repo["Project Repository (.flowpilot/, tasks/, workflows/)"]
    FP -->|Persist State & Audit| DB[("SQLite DB (.flowpilot/state.db)")]
    FP -->|Headless Subprocess| AgyCLI["Antigravity CLI (agy)"]
    FP -->|IPC Bridge (NDJSON)| PyBridge["Optional Python SDK Bridge"]
    PyBridge -->|google-antigravity SDK| AgySDK["Antigravity Agent Runtime"]
    FP -.->|Experimental UIA/CDP| AgyIDE["Antigravity IDE"]
    FP -->|Run Verification Commands| Shell["OS Build & Test Tools (mvn, git, scripts)"]
```

---

## 3. Maven Multi-Module கட்டமைப்பு (Planned Java 21 Layout)

FLOWPILOT `dev.flowpilot` என்ற root package கீழ் கீழ்க்காணும் Maven modules ஆகப் பிரிக்கப்படும்:

| Maven Module | பொறுப்பு (Responsibility) | சார்ந்துள்ளவை (Depends On) |
| :--- | :--- | :--- |
| `flowpilot-domain` | Domain records, enums, exceptions, SPI interfaces (`AgentAdapter`, `Verifier`) | எதுவுமில்லை (Zero external framework deps) |
| `flowpilot-persistence` | SQLite schema migrations, JDBC repositories, `ExecutionStateManager` | `flowpilot-domain` |
| `flowpilot-workspace` | `ProjectManager`, `DocumentManager`, `TaskManager` (Markdown/YAML parser + DAG) | `flowpilot-domain` |
| `flowpilot-prompt` | `PromptEngine`, template renderer, context assembler, token budgeter | `flowpilot-domain`, `flowpilot-workspace` |
| `flowpilot-engine` | `WorkflowEngine`, `ApprovalManager`, `VerificationEngine`, `RetryAndRecoveryEngine`, `AgentRouter` | `flowpilot-domain`, `flowpilot-persistence`, `flowpilot-workspace`, `flowpilot-prompt` |
| `flowpilot-adapters` | `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, `AntigravityIdeUiAdapter` (experimental), `MockAgentAdapter` | `flowpilot-domain` |
| `flowpilot-cli` | Picocli CLI commands, interactive approval prompts, `LoggingAndReportingService`, application wiring | All above modules |

---

## 4. அடுக்கு வடிவமைப்பு (Layered Container Architecture)

```mermaid
flowchart LR
    subgraph Presentation["Interface Layer"]
        CLI["flowpilot-cli (Picocli)"]
        DashAPI["Future Dashboard Read/Control API"]
    end
    subgraph Core["Orchestration Core (flowpilot-engine)"]
        WE["WorkflowEngine"]
        AM["ApprovalManager"]
        VE["VerificationEngine"]
        RE["RetryAndRecoveryEngine"]
        AR["AgentRouter"]
        PE["PromptEngine"]
    end
    subgraph Domain["Workspace & Domain"]
        PM["ProjectManager"]
        DM["DocumentManager"]
        TM["TaskManager (DAG)"]
        SM["ExecutionStateManager"]
    end
    subgraph Infra["Infrastructure & Adapters"]
        DB["PersistenceLayer (SQLite)"]
        ACLI["AntigravityCliAdapter"]
        PYB["PythonSdkBridgeAdapter"]
        AIDE["AntigravityIdeUiAdapter"]
    end

    CLI --> WE
    DashAPI -.-> WE
    WE --> AM
    WE --> PE
    WE --> AR
    WE --> VE
    WE --> RE
    WE --> SM
    SM --> DB
    PE --> DM
    PE --> TM
    WE --> PM
    AR --> ACLI
    AR --> PYB
    AR --> AIDE
```

---

## 5. ஏற்பு அளவுகோல்கள் (Acceptance Criteria)

- Core modules (`flowpilot-domain`, `flowpilot-engine`) எவற்றிலும் UI அல்லது specific agent vendor library-கள் நேரடியாக இருக்கக் கூடாது.
- Module dependency graph முழுமையாக acyclic (சுழற்சியற்றதாக) இருக்க வேண்டும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கூறு கட்டிடக்கலை (16 Modules)](02-COMPONENT-ARCHITECTURE.md)
- [Domain Models](03-DOMAIN-MODELS.md)
- [ADR-001: Java 21 மற்றும் Maven](ADR/ADR-001-java-21-and-maven.md)
- [ADR-002: Modular Architecture](ADR/ADR-002-modular-adapter-architecture.md)
