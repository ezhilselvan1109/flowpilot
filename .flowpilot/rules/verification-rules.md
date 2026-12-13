# FLOWPILOT Workspace Rule — Verification Rules

**Document ID:** RULE-002  
**Version:** 1.1.0  

---

## Purpose and Scope

Mandatory independent verification rules enforced by `VerificationEngine` and expected from AI coding agents.

## Rules

1. Never mark a task `COMPLETED` based solely on an AI agent's claim; all `Expected Files` and `Verification Commands` must pass independently.
2. During documentation-only phases (such as `PHASE-00`), no `.java` or `pom.xml` implementation files may be created.
3. Every command in `# Verification Commands` must exit with code `0`; skipped or relaxed assertions are forbidden.
4. When verification fails, inject bounded redacted error logs into the retry prompt up to `max_retries`; transition to `PAUSED_FOR_INTERVENTION` once retries are exhausted.

## Related Documents

- [Verification and Recovery Specification](../../docs/03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
