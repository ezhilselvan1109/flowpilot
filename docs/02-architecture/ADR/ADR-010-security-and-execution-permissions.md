# ADR-010: Security Boundaries and Execution Permissions

**Document ID:** ADR-010  
**Version:** 1.1.0  
**Status:** ACCEPTED

---

## Purpose and Scope

Define mandatory security boundaries for autonomous agent invocations and independent verification commands.

## Context

In `AUTOMATIC` and `HYBRID` modes, AI agents and `VerificationEngine` invoke filesystem edits and shell commands without interactive prompts.

## Decision

1. **Workspace Containment:** All file reads/writes must normalize and resolve within `workspaceRoot` (`Path.normalize().startsWith(root)`).
2. **Command Policy (`SecurityPolicyEnforcer`):** Always block denylisted patterns (`rm -rf /`, `mkfs`, `curl | sh`, `git push --force`) and enforce allowlist prefixes for verification commands.
3. **Secret Redaction:** Run `SecretRedactor` before writing logs, prompts, or SQLite `audit_events`.
4. **Sandbox by Default:** Enable sandbox mode on agent adapters by default.

## Alternatives

1. **Unrestricted Shell Execution:** Unacceptable risk of destructive filesystem operations or credential exfiltration.

## Advantages

- Protects developer machines and CI environments against destructive commands and secret leaks.

## Disadvantages

- Legitimate custom verification tools must be explicitly allowlisted in `.flowpilot/project.yaml`.

## Consequences

- `SecurityPolicyEnforcer` and `SecretRedactor` must be backed by comprehensive negative security unit tests in Phase 08.

## Related Documents

- [Security Architecture](../06-SECURITY-ARCHITECTURE.md)
- [Workspace Security Policy Rule](../../../.flowpilot/rules/security-policy.md)
