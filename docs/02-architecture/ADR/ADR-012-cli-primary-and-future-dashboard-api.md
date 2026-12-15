# ADR-012: Primary CLI and Future Dashboard API Boundary

**Document ID:** ADR-012  
**Version:** 1.1.0  
**Status:** ACCEPTED

---

## Purpose and Scope

Define the clean separation between the primary CLI interface and the planned future Web/Desktop Dashboard interface.

## Context

The initial release uses the CLI as its primary interface, while a future Dashboard will need to display run status, task DAGs, prompt previews, approval controls, and execution logs.

## Decision

1. Keep all orchestration and query logic inside UI-agnostic services (`WorkflowEngine`, `WorkflowDashboardFacade`, `RunRepository`) within `flowpilot-engine` and `flowpilot-persistence`.
2. Keep `flowpilot-cli` (Picocli) strictly as a thin presentation/command layer with zero business logic.
3. Define a read/control facade and OpenAPI contract stub in Phase 10 (`TASK-103`) without implementing the frontend UI yet.

## Alternatives

1. **CLI-Coupled Engine (`System.out` / `System.in` inside engine):** Forces a full rewrite when building the Dashboard.
2. **Build Dashboard Immediately in v1.0:** Delays core CLI reliability and expands initial scope unnecessarily.

## Advantages

- Enables adding a REST/WebSocket server (`flowpilot-server`) later without refactoring core workflow logic.

## Disadvantages

- Requires dedicated presenter/DTO mapping in `flowpilot-cli`.

## Consequences

- Direct `System.in` / `System.out` usage inside `flowpilot-engine` is prohibited; `ApprovalChannel` and `ExecutionEventListener` interfaces must be used instead.

## Related Documents

- [System Architecture](../01-SYSTEM-ARCHITECTURE.md)
- [Coding Standards](../../06-development/02-CODING-STANDARDS.md)
