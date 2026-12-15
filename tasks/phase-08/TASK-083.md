---
id: TASK-083
title: SecurityPolicyEnforcer and Execution Hardening
phase: PHASE-08
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-072", "TASK-014"]
execution_mode: MANUAL
max_retries: 2
---

# Objective
Implement `SecurityPolicyEnforcer` enforcing command denylist/allowlist, workspace boundary guards, and mandatory redaction across all engine boundaries.

# Scope
Command validation, path escape prevention, and security audit tests (`DOC-206`, `ADR-010`).

# Instructions
1. Implement `SecurityPolicyEnforcer` checking verification commands against denylist patterns and allowlist prefixes from `ProjectConfig`.
2. Enforce symlink-safe canonical workspace containment (`Path.toRealPath()`).
3. Wire `SecretRedactor` into `PromptEngine`, `VerificationEngine`, and `AuditEventRepository`.
4. Write negative security test suite (path traversal, command chaining injection, secret leakage).

# Technical Requirements
- Fail closed on policy evaluation errors (`SecurityPolicyException`).

# Constraints
- Never allow bypass flags unless explicitly configured by user.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/security/SecurityPolicyEnforcer.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/security/SecurityPolicyEnforcerTest.java`

# Acceptance Criteria
- All negative security tests pass (dangerous commands and escaping paths rejected).

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=SecurityPolicyEnforcerTest`

# Failure Conditions
- Any denylisted command or path escape succeeds in tests.

# Completion Requirements
- Security tests pass with exit code `0`.

# Next Task
- `TASK-094`
