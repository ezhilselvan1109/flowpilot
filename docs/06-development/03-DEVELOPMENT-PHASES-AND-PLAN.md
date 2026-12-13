# வளர்ச்சிக் கட்டங்கள் மற்றும் செயலாக்கத் திட்டம் (Development Phases & Implementation Plan)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Phase 00–10 செயலாக்கத் திட்டம்  
**ஆவண எண் (Document ID):** DOC-603  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

PHASE 00 முதல் PHASE 10 வரையிலான முழு வளர்ச்சிப் பாதை, கட்டங்களின் சார்புநிலை வரிசை, முக்கிய வெளியீடுகள் (milestones), மற்றும் ஒவ்வொரு கட்டத்திலும் உள்ள பணிகளின் எண்களை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

FLOWPILOT-இன் 11 கட்டங்களையும் (`phase-00` முதல் `phase-10` வரை) உள்ளடக்கியது.

---

## 1. Phase Dependency Roadmap

```mermaid
flowchart LR
    P0["PHASE-00: Governance & Docs"] --> P1["PHASE-01: Java 21 & Maven Core"]
    P1 --> P2["PHASE-02: SQLite & State Manager"]
    P1 --> P3["PHASE-03: Project, Doc & Task DAG"]
    P2 --> P4["PHASE-04: Workflow Engine & Approval"]
    P3 --> P4
    P3 --> P5["PHASE-05: Prompt Engine & Agent Router"]
    P4 --> P5
    P5 --> P6["PHASE-06: Antigravity Adapters & Bridge"]
    P4 --> P7["PHASE-07: Verification & Recovery Engine"]
    P6 --> P7
    P7 --> P8["PHASE-08: Full CLI, Security & Reporting"]
    P8 --> P9["PHASE-09: E2E Testing & Docs Sync"]
    P9 --> P10["PHASE-10: Packaging, Release & Dashboard API"]
```

---

## 2. Phase-by-Phase Breakdown

| Phase | பெயர் (Phase Name) | முக்கிய வெளியீடு (Key Deliverable) | Task IDs |
| :--- | :--- | :--- | :--- |
| **PHASE-00** | Project Governance & Documentation Foundation | முழுமையான தமிழ்/ஆங்கில ஆவணங்கள், ADR-கள், Workflows, Skills, Tasks | `TASK-001`..`TASK-004` |
| **PHASE-01** | Core Project & Maven Foundation | Multi-module `pom.xml`, `flowpilot-domain`, config loader, logging, CLI skeleton | `TASK-011`..`TASK-015` |
| **PHASE-02** | Persistence Layer & Execution State Management | SQLite WAL, `V001` schema migration, Repositories, `ExecutionStateManager`, Idempotency locks | `TASK-021`..`TASK-024` |
| **PHASE-03** | Project, Document & Task Management | `ProjectManager`, `DocumentManager`, Markdown+YAML `TaskParser`, DAG cycle validator | `TASK-031`..`TASK-034` |
| **PHASE-04** | Workflow Engine, Lifecycle & Approval Manager | `TaskStateMachine`, `WorkflowEngine`, YAML workflow parser, `ApprovalManager`, Pause/Resume/Stop | `TASK-041`..`TASK-045` |
| **PHASE-05** | Prompt Engine & Agent Router | Template renderer, Context assembler, `TokenBudgeter`, `AgentRouter`, `MockAgentAdapter` | `TASK-051`..`TASK-055` |
| **PHASE-06** | Antigravity Adapters & Python SDK Bridge | `agy` CLI spike & `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, IDE UI spike (`TASK-064`) | `TASK-061`..`TASK-064` |
| **PHASE-07** | Verification, Retry & Recovery Engine | `VerificationEngine` (Files/Commands/Diff), `RetryAndRecoveryEngine`, Intervention pause/resume | `TASK-071`..`TASK-074` |
| **PHASE-08** | Full CLI Interface, Security & Reporting | Full CLI commands, `SecurityPolicyEnforcer`, `SecretRedactor`, Markdown/JSON `ReportGenerator` | `TASK-081`..`TASK-084` |
| **PHASE-09** | E2E Integration, Chaos Testing & Docs Sync | Crash recovery E2E tests, Adapter contract suite, Performance benchmarks, Docs sync | `TASK-091`..`TASK-094` |
| **PHASE-10** | Release Packaging & Future Dashboard Readiness | Fat JAR / `jpackage` build, CI release pipeline, Future Dashboard API contract stub, `v1.0.0` | `TASK-101`..`TASK-104` |

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [தேவைகள் தடமறிதல் அட்டவணை](../01-requirements/05-TRACEABILITY-MATRIX.md)
- [PHASE 00 நிறைவு அறிக்கை](../00-overview/PHASE-00-COMPLETION-REPORT.md)
- [வெளியீட்டு உத்தி](../09-release/01-RELEASE-STRATEGY.md)
