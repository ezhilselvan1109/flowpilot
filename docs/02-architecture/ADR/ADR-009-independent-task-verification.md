# ADR-009: Independent Task Verification Gate

**Document ID:** ADR-009  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed)

---

## Purpose and Scope

Establish the rule governing when a task is allowed to transition to `COMPLETED`.

## Context

AI coding agents can occasionally claim completion despite failing tests, compilation errors, or missing output files.

## Decision

An `AgentOutcome.Success` never transitions a task directly to `COMPLETED`. Every task must pass through `VERIFYING`, where `VerificationEngine` independently validates:
1. All `# Expected Files` exist and are non-empty.
2. All `# Verification Commands` (e.g., `mvn test`) execute within policy limits and return exit code `0`.
3. Workspace boundary and diff constraints hold.
Only when `VerificationReport.passed() == true` may the task transition to `COMPLETED`.

## Alternatives

1. **Trust Agent Self-Report:** Faster, but allows broken code to propagate across sequential tasks and corrupt later phases.

## Advantages

- Guarantees every subsequent task builds on a verified, compiling, test-passing baseline.

## Disadvantages

- Adds verification build/test execution time after each task.

## Consequences

- Every actionable task document must specify concrete `# Expected Files` and executable `# Verification Commands`.

## Related Documents

- [Verification and Recovery Specification](../../03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
- [Task Template](../../../.flowpilot/templates/task-template.md)
