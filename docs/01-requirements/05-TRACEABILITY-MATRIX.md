# Requirements Traceability Matrix

**Document ID:** DOC-105  
**Version:** 1.1.0  

---

## Purpose

This matrix provides end-to-end traceability from every functional requirement (`FR-001` through `FR-026`) and user story to its owning architecture module(s), Phase 01–10 task IDs, and verification methods.

## Scope

Covers all requirements across the entire FLOWPILOT lifecycle from Phase 00 governance through Phase 10 release.

---

## Traceability Matrix

| Req ID | User Story | Architecture Module(s) | Phase & Task IDs | Verification Method |
| :--- | :--- | :--- | :--- | :--- |
| **FR-001** | US-001 | Project Management, CLI Interface | PHASE-01 (`TASK-011`, `TASK-012`), PHASE-03 (`TASK-031`), PHASE-08 (`TASK-081`) | CLI `init` integration test |
| **FR-002** | US-001 | Document Management | PHASE-03 (`TASK-032`) | Checksum and registry unit tests |
| **FR-003** | US-002 | Task Management | PHASE-03 (`TASK-033`) | Markdown + YAML parser unit tests |
| **FR-004** | US-002 | Task Management | PHASE-03 (`TASK-034`) | DAG cycle and missing-ref tests |
| **FR-005** | US-004 | Workflow Engine | PHASE-04 (`TASK-041`, `TASK-042`, `TASK-043`) | State machine and E2E sequential test |
| **FR-006** | US-003, US-004, US-005 | Workflow Engine, Approval Manager | PHASE-04 (`TASK-044`) | Mode matrix tests (`MANUAL` / `AUTOMATIC` / `HYBRID`) |
| **FR-007** | US-003 | Approval Manager, CLI Interface | PHASE-04 (`TASK-044`), PHASE-08 (`TASK-082`) | Interactive/CLI approval integration test |
| **FR-008** | US-009 | Execution State Manager, Persistence Layer | PHASE-02 (`TASK-021`, `TASK-022`, `TASK-023`) | SQLite ACID and WAL concurrency tests |
| **FR-009** | US-008, US-009 | Workflow Engine, Execution State Manager | PHASE-02 (`TASK-023`), PHASE-04 (`TASK-045`), PHASE-09 (`TASK-092`) | Crash-restart resume test |
| **FR-010** | US-009 | Workflow Engine, Persistence Layer | PHASE-02 (`TASK-024`), PHASE-04 (`TASK-042`) | Duplicate submission idempotency test |
| **FR-011** | US-004 | Workflow Engine | PHASE-04 (`TASK-043`) | Conditional transition unit tests |
| **FR-012** | US-004 | Prompt Engine | PHASE-05 (`TASK-051`, `TASK-052`) | Golden prompt snapshot tests |
| **FR-013** | US-004 | Prompt Engine | PHASE-05 (`TASK-053`) | Token budget truncation tests |
| **FR-014** | US-010 | Agent Router | PHASE-05 (`TASK-054`) | Capability routing unit tests |
| **FR-015** | US-004, US-010 | Antigravity CLI Adapter | PHASE-06 (`TASK-061`, `TASK-062`) | CLI adapter contract and mock process tests |
| **FR-016** | US-010 | Optional Python SDK Bridge | PHASE-06 (`TASK-063`) | IPC NDJSON bridge integration test |
| **FR-017** | US-010 | Antigravity IDE UI Adapter | PHASE-06 (`TASK-064`) | Feasibility spike and experimental contract test |
| **FR-018** | US-007 | Workflow Engine, Agent Router | PHASE-04 (`TASK-045`), PHASE-06 (`TASK-062`) | Timeout and cancellation propagation test |
| **FR-019** | US-006 | Verification Engine | PHASE-07 (`TASK-071`, `TASK-072`) | Independent verifier pass/fail tests |
| **FR-020** | US-007 | Retry & Recovery Engine | PHASE-07 (`TASK-073`) | Backoff and retry limit unit tests |
| **FR-021** | US-008 | Retry & Recovery Engine | PHASE-07 (`TASK-074`) | Intervention pause and resume E2E test |
| **FR-022** | US-007 | Prompt Engine, Retry & Recovery Engine | PHASE-05 (`TASK-052`), PHASE-07 (`TASK-073`) | Error-context injection snapshot test |
| **FR-023** | US-005 | Security Policy (Cross-cutting) | PHASE-08 (`TASK-083`) | Denylist and path-traversal security tests |
| **FR-024** | US-011 | Logging & Reporting | PHASE-01 (`TASK-014`), PHASE-08 (`TASK-083`) | Log secret redaction regex tests |
| **FR-025** | US-001..US-011 | CLI Interface | PHASE-01 (`TASK-015`), PHASE-08 (`TASK-081`, `TASK-082`) | Picocli command parser and E2E CLI tests |
| **FR-026** | US-011 | Logging & Reporting | PHASE-08 (`TASK-084`) | Report generation format tests |

---

## Related Documents

- [Functional Requirements](01-FUNCTIONAL-REQUIREMENTS.md)
- [Development Phases and Implementation Plan](../06-development/03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [Component Architecture](../02-architecture/02-COMPONENT-ARCHITECTURE.md)
