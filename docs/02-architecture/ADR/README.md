# Architecture Decision Records (ADR) Index

**Document ID:** DOC-210  
**Version:** 1.1.0  

---

## Purpose

This index lists all key architectural and technical decisions (both confirmed and proposed/open) for FLOWPILOT.

## Scope

Covers all core technology, modularity, persistence, workflow, integration, verification, and security decisions from Phase 00 through Phase 10.

---

## ADR Index

| ADR ID | Title | Status |
| :--- | :--- | :--- |
| [ADR-001](ADR-001-java-21-and-maven.md) | Java 21 LTS and Maven Build System | ACCEPTED (Confirmed) |
| [ADR-002](ADR-002-modular-adapter-architecture.md) | Modular Adapter-Based Architecture | ACCEPTED (Confirmed) |
| [ADR-003](ADR-003-sqlite-persistence.md) | SQLite Initial Persistence Layer | ACCEPTED (Confirmed) |
| [ADR-004](ADR-004-yaml-workflow-definitions.md) | YAML Workflow Definitions | ACCEPTED (Confirmed) |
| [ADR-005](ADR-005-markdown-task-documents.md) | Markdown + YAML Frontmatter Task Documents | ACCEPTED (Confirmed) |
| [ADR-006](ADR-006-agent-adapter-abstraction.md) | `AgentAdapter` SPI and `AgentRouter` Abstraction | ACCEPTED |
| [ADR-007](ADR-007-antigravity-integration-strategy.md) | Dual Antigravity Integration Strategy (CLI/SDK + Experimental IDE UI) | ACCEPTED (With Unverified Flags) |
| [ADR-008](ADR-008-execution-modes-manual-auto-hybrid.md) | Manual, Automatic, and Hybrid Execution Modes | ACCEPTED (Confirmed) |
| [ADR-009](ADR-009-independent-task-verification.md) | Independent Task Verification Gate | ACCEPTED (Confirmed) |
| [ADR-010](ADR-010-security-and-execution-permissions.md) | Security Boundaries and Execution Permissions | ACCEPTED |
| [ADR-011](ADR-011-optional-python-sdk-bridge-ipc.md) | Optional Python SDK Bridge IPC Boundary | PROPOSED (Open Decision) |
| [ADR-012](ADR-012-cli-primary-and-future-dashboard-api.md) | Primary CLI and Future Dashboard API Boundary | ACCEPTED |

---

## Related Documents

- [System Architecture](../01-SYSTEM-ARCHITECTURE.md)
- [Source Specification Analysis](../../00-overview/01-SOURCE-SPEC-ANALYSIS.md)
