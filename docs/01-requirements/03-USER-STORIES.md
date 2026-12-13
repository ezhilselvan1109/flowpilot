# User Stories

**Document ID:** DOC-103  
**Version:** 1.1.0  

---

## Purpose

This document captures the user stories and expected value for the primary personas interacting with FLOWPILOT.

## Scope

Covers four personas: Developer, Tech Lead / Architect, CI / Automation Engineer, and Extension / Skill Author.

---

## Personas

1. **Developer:** Software engineer using FLOWPILOT to execute sequential development tasks reliably.
2. **Tech Lead / Architect:** Engineer defining project specifications, workflow policies, rules, and quality gates.
3. **CI / Automation Engineer:** Operator running FLOWPILOT in unattended or semi-automated delivery pipelines.
4. **Extension / Skill Author:** Engineer building reusable Agent Skills or custom `AgentAdapter` integrations.

---

## Stories

- **US-001 (Project Initialization):** As a *Tech Lead*, I want to run `flowpilot init` to scaffold `.flowpilot/` configuration, rules, and workflow defaults so the entire team starts with consistent governance.
- **US-002 (DAG Validation):** As a *Tech Lead*, I want to run `flowpilot validate` to detect circular dependencies and missing task references before starting a workflow run.
- **US-003 (Manual Approval Mode):** As a *Developer*, I want `MANUAL` mode to pause at each task and show the rendered prompt for `approve` or `reject` before agent submission so I maintain full control over sensitive changes.
- **US-004 (Fully Automatic Sequential Run):** As a *Developer*, I want `AUTOMATIC` mode to verify each completed task independently and automatically submit the next eligible task so I do not have to type every subsequent prompt manually.
- **US-005 (Hybrid Risk-Based Approval):** As a *Tech Lead*, I want `HYBRID` mode to run routine coding tasks automatically while gating critical, security, database, or release tasks behind human approval.
- **US-006 (Independent Verification Gate):** As a *Tech Lead*, I want a task to fail verification if `mvn test` or expected-file checks fail, even when the AI agent claims success.
- **US-007 (Automatic Retry with Failure Context):** As a *Developer*, I want failed verification runs to automatically retry up to `max_retries` with redacted failure logs injected into the retry prompt.
- **US-008 (Human Intervention & Resume):** As a *Developer*, I want a task whose retries are exhausted to enter `PAUSED_FOR_INTERVENTION` so I can inspect the diagnostics, fix the issue, and run `flowpilot resume`.
- **US-009 (Crash Recovery & Idempotency):** As a *CI Engineer*, I want `flowpilot resume` to skip already `COMPLETED` tasks and prevent duplicate agent submissions after a crash or reboot.
- **US-010 (Adapter Switching):** As an *Extension Author*, I want to switch between `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, or a new custom provider via configuration without modifying the core workflow engine.
- **US-011 (Run Reporting):** As a *Tech Lead*, I want `flowpilot report` to export completed/failed counts, duration, retry counts, and token usage in Markdown and JSON formats.
- **US-012 (Reusable Skills):** As an *Extension Author*, I want the `SKILL.md` guides in `skills/` to be portable and reusable across different software projects and technology stacks.

---

## Related Documents

- [Functional Requirements](01-FUNCTIONAL-REQUIREMENTS.md)
- [Use Cases](04-USE-CASES.md)
- [Requirements Traceability Matrix](05-TRACEABILITY-MATRIX.md)
