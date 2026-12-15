# ADR-008: Manual, Automatic, and Hybrid Execution Modes

**Document ID:** ADR-008  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed)

---

## Purpose and Scope

Define how FLOWPILOT balances autonomous speed with human oversight through `MANUAL`, `AUTOMATIC`, and `HYBRID` execution modes.

## Context

Routine implementation tasks (scaffolding, unit tests) benefit from hands-free chaining, whereas schema migrations, security policy edits, and release tagging require human review.

## Decision

Support `ExecutionMode` (`MANUAL`, `AUTOMATIC`, `HYBRID`) at both workflow and task levels:
- `MANUAL`: Every `READY` task pauses in `WAITING_FOR_APPROVAL` for explicit human approval.
- `AUTOMATIC`: `ApprovalManager` auto-approves eligible tasks and proceeds directly to `SUBMITTED`.
- `HYBRID`: Only tasks marked `execution_mode: MANUAL`, `priority: CRITICAL`, or belonging to approval-gated phases pause in `WAITING_FOR_APPROVAL`; all others run automatically.

## Alternatives

1. **Automatic Only:** Risks applying destructive or sensitive changes without oversight.
2. **Manual Only:** Violates FLOWPILOT's primary goal of eliminating repetitive manual prompt submission.

## Advantages

- Flexible balance between full automation and risk-based governance.

## Disadvantages

- Hybrid policy rules can confuse operators unless previewed clearly (mitigated via `flowpilot plan`).

## Consequences

- `ApprovalManager` must persist audit approval records for every decision, including `AUTO_APPROVED`.

## Related Documents

- [Workflow Engine Specification](../../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Hybrid Workflow Definition](../../../workflows/hybrid.yaml)
