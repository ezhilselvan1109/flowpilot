# System Architecture

**Document ID:** DOC-201  
**Version:** 1.1.0  

---

## Purpose

This document defines the high-level architecture of the FLOWPILOT framework, including its Maven multi-module structure, internal architectural boundaries, and external AI coding-agent integration boundaries.

## Scope

Covers the Java 21 LTS and Maven core framework, SQLite persistence layer, CLI interface, AI agent adapters, and the future Dashboard API boundary.

---

## 1. Architectural Principles

1. **Hexagonal / Adapter-Based Core:** The core `WorkflowEngine` never couples directly to a specific AI agent CLI or IDE UI; it communicates exclusively through the `AgentAdapter` SPI.
2. **Process-Boundary Isolation:** Because Java cannot invoke the Python SDK directly in-process, the `Optional Python SDK Bridge` runs across an isolated child-process IPC boundary (NDJSON over stdio or local loopback).
3. **Zero-Trust Completion:** An AI agent's text claim of completion is never treated as proof of success; `VerificationEngine` validates outputs independently.
4. **Crash-Safe Persistence:** Every state transition is persisted atomically in SQLite WAL mode as an ACID transaction.
5. **CLI-First, Dashboard-Ready:** The CLI is the primary interface, while all orchestration services remain UI-agnostic so a future Dashboard API can consume them cleanly.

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

## 3. Planned Maven Multi-Module Layout (Java 21)

FLOWPILOT is organized under the `dev.flowpilot` root package across seven Maven modules:

| Maven Module | Responsibility | Depends On |
| :--- | :--- | :--- |
| `flowpilot-domain` | Domain records, enums, exceptions, SPI interfaces (`AgentAdapter`, `Verifier`) | None (zero third-party runtime dependencies) |
| `flowpilot-persistence` | SQLite schema migrations, JDBC repositories, `ExecutionStateManager` | `flowpilot-domain` |
| `flowpilot-workspace` | `ProjectManager`, `DocumentManager`, `TaskManager` (Markdown/YAML parser + DAG) | `flowpilot-domain` |
| `flowpilot-prompt` | `PromptEngine`, template renderer, context assembler, token budgeter | `flowpilot-domain`, `flowpilot-workspace` |
| `flowpilot-engine` | `WorkflowEngine`, `ApprovalManager`, `VerificationEngine`, `RetryAndRecoveryEngine`, `AgentRouter` | `flowpilot-domain`, `flowpilot-persistence`, `flowpilot-workspace`, `flowpilot-prompt` |
| `flowpilot-adapters` | `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, `AntigravityIdeUiAdapter` (experimental), `MockAgentAdapter` | `flowpilot-domain` |
| `flowpilot-cli` | Picocli CLI commands, interactive approval prompts, `LoggingAndReportingService`, application wiring | All modules above |

---

## 4. Layered Container Architecture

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

## 5. Acceptance Criteria

- Core modules (`flowpilot-domain`, `flowpilot-engine`) must not directly depend on UI libraries or vendor-specific agent binaries/SDKs.
- The module dependency graph must remain strictly acyclic.

---

## Related Documents

- [Component Architecture (16 Modules)](02-COMPONENT-ARCHITECTURE.md)
- [Domain Models](03-DOMAIN-MODELS.md)
- [ADR-001: Java 21 LTS and Maven](ADR/ADR-001-java-21-and-maven.md)
- [ADR-002: Modular Adapter-Based Architecture](ADR/ADR-002-modular-adapter-architecture.md)
