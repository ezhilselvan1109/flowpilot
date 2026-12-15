# Security Architecture

**Document ID:** DOC-206  
**Version:** 1.1.0  

---

## Purpose

This document defines the threat model, execution permission policies, sandboxing rules, secret redaction controls, and workspace containment boundaries required for safe autonomous AI agent orchestration.

## Scope

Applies to Prompt Engine, Agent Adapters, Verification Engine, Persistence Layer, and CLI components.

---

## 1. Threat Model

| Threat | Impact | Mitigation |
| :--- | :--- | :--- |
| **T-01: Destructive Shell Execution** | Commands such as `rm -rf /`, disk formatting, or `git push --force` execute unintentionally | Denylist + allowlist policy (`SecurityPolicyEnforcer`); `HYBRID` / `MANUAL` approval gates; `--sandbox` forwarding |
| **T-02: Workspace Path Escape** | `../../` traversal or symlinks modify system files outside the project root | Canonical `Path.normalize()` / `toRealPath()` containment check (`startsWith(workspaceRoot)`) |
| **T-03: Secret Leakage in Logs/DB** | `GEMINI_API_KEY`, PATs, or passwords are written into SQLite or log files | `SecretRedactor` regex + env-var masking; secrets excluded from assembled prompts |
| **T-04: Prompt Injection via Repo Files** | Untrusted repository text induces the agent to run unintended commands | Isolate active rules in a dedicated prompt section + enforce verification allowlists |
| **T-05: Unattended Infinite Loop / Cost Spike** | Repeated retries consume unbounded API tokens and time | Hard caps on `max_retries`, `timeout_seconds`, and `max_run_budget_tokens` |

---

## 2. Security Controls

1. **Command Execution Policy (`SecurityPolicyEnforcer`):**
   - Verification commands executed by `VerificationEngine` must comply with the allowlist/denylist defined in `.flowpilot/project.yaml` and `.flowpilot/rules/security-policy.md`.
   - Use argument-array `ProcessBuilder(List<String>)` or strictly validated command runners to prevent shell metacharacter injection.
2. **Agent Sandbox Forwarding:**
   - `AntigravityCliAdapter` uses `--sandbox` and explicit `--add-dir` workspace scoping by default; `--dangerously-skip-permissions` is never enabled unless explicitly configured by the user.
   - `PythonSdkBridgeAdapter` configures `LocalAgentConfig` with `RunCommandConfig(enable_sandbox=True)` and workspace-restricted safety policies.
3. **Secret Redaction:**
   - Patterns such as `AIza...`, `sk-...`, `ghp_...`, `Bearer ...`, and `password=...` are masked as `***REDACTED***` prior to logging or persistence.

---

## Related Documents

- [ADR-010: Security Boundaries and Execution Permissions](ADR/ADR-010-security-and-execution-permissions.md)
- [Workspace Security Policy Rule](../../.flowpilot/rules/security-policy.md)
- [Non-Functional Requirements](../01-requirements/02-NON-FUNCTIONAL-REQUIREMENTS.md)
