# Functional Requirements

**Document ID:** DOC-101  
**Version:** 1.1.0  

---

## Purpose

This document defines all core functional requirements (`FR-001` through `FR-026`) that the FLOWPILOT framework must provide, along with their priorities, owning architecture modules, and verification scope.

## Scope

Covers all 16 Java modules, 3 execution modes (`MANUAL`, `AUTOMATIC`, `HYBRID`), Workflow Engine, Prompt Engine, Agent Adapters, Independent Verification, Error Recovery, Persistence, Security, and the CLI interface.

---

## 1. Project and Document Management

| ID | Requirement | Priority | Related Module(s) |
| :--- | :--- | :--- | :--- |
| **FR-001** | Initialize a project workspace via `.flowpilot/project.yaml` and `.flowpilot/workflow.yaml` (`flowpilot init`). | MUST | Project Management, CLI Interface |
| **FR-002** | Register project specifications, architecture documents, rules, and templates and track changes using SHA-256 checksums. | MUST | Document Management |
| **FR-003** | Parse `tasks/phase-XX/*.md` files containing Markdown and YAML frontmatter into `TaskDefinition` domain models. | MUST | Task Management |
| **FR-004** | Construct a Directed Acyclic Graph (DAG) from task `dependencies` fields and detect circular dependencies and missing task IDs. | MUST | Task Management |

## 2. Workflow Engine and Lifecycle Management

| ID | Requirement | Priority | Related Module(s) |
| :--- | :--- | :--- | :--- |
| **FR-005** | Execute tasks sequentially in dependency order (`PENDING -> READY -> WAITING_FOR_APPROVAL -> SUBMITTED -> RUNNING -> VERIFYING -> COMPLETED`). | MUST | Workflow Engine |
| **FR-006** | Support `MANUAL`, `AUTOMATIC`, and `HYBRID` execution modes at both the workflow and task levels. | MUST | Workflow Engine, Approval Manager |
| **FR-007** | Obtain human approval via the CLI (`approve` / `reject` / `edit-prompt`) for tasks in the `WAITING_FOR_APPROVAL` state. | MUST | Approval Manager |
| **FR-008** | Persist every task state transition atomically in SQLite using transactions (`ExecutionStateManager`). | MUST | Execution State Manager, Persistence Layer |
| **FR-009** | Support `pause`, `resume`, and `stop` commands and recover cleanly from the latest valid checkpoint after an interruption. | MUST | Workflow Engine, Execution State Manager |
| **FR-010** | Prevent duplicate task submissions using an idempotency token and an active lease lock (Duplicate Submission Protection). | MUST | Workflow Engine, Persistence Layer |
| **FR-011** | Evaluate conditional transitions (`on_success`, `on_failure`, `on_timeout`, `skip_if`) to determine the next state. | SHOULD | Workflow Engine |

## 3. Prompt Engineering and Agent Integration

| ID | Requirement | Priority | Related Module(s) |
| :--- | :--- | :--- | :--- |
| **FR-012** | Assemble deterministic prompts from task definitions, project rules, prior completed task summaries, and prompt templates. | MUST | Prompt Engine |
| **FR-013** | Trim or summarize lower-priority context by priority tier when the prompt exceeds the configured token budget. | SHOULD | Prompt Engine |
| **FR-014** | Select an appropriate AI coding agent via the `AgentAdapter` interface (`AgentRouter`) and submit the execution request. | MUST | Agent Router |
| **FR-015** | Provide `AntigravityCliAdapter` to execute tasks via `agy` CLI headless mode (`-p`, `--output-format json/stream-json`). | MUST | Antigravity CLI Adapter |
| **FR-016** | Provide an optional `PythonSdkBridgeAdapter` connecting the `google-antigravity` Python SDK over an isolated IPC boundary. | SHOULD | Optional Python SDK Bridge |
| **FR-017** | Define a contract and feature-flagged experimental implementation for Antigravity IDE UI automation (`UNVERIFIED` until verified). | MAY | Antigravity IDE UI Adapter |
| **FR-018** | Cancel active agent sessions (`cancel`) when a task timeout expires and transition the task to `FAILED` / `RETRYING`. | MUST | Workflow Engine, Agent Router |

## 4. Independent Verification, Retry, and Recovery

| ID | Requirement | Priority | Related Module(s) |
| :--- | :--- | :--- | :--- |
| **FR-019** | Never mark a task `COMPLETED` solely on an AI agent's claim; require `VerificationEngine` to pass expected-file, verification-command (exit code `0`), and diff checks first. | MUST | Verification Engine |
| **FR-020** | Execute the `VERIFYING -> FAILED -> RETRYING -> RUNNING` cycle up to `max_retries` with configurable backoff when verification fails. | MUST | Retry & Recovery Engine |
| **FR-021** | Transition to `FAILED -> PAUSED_FOR_INTERVENTION` once retries are exhausted so a developer can remediate and run `resume`. | MUST | Retry & Recovery Engine |
| **FR-022** | Automatically inject previous verification logs and bounded redacted `stderr` summaries into retry prompts. | MUST | Prompt Engine, Retry & Recovery Engine |

## 5. Security, Logging, and CLI

| ID | Requirement | Priority | Related Module(s) |
| :--- | :--- | :--- | :--- |
| **FR-023** | Block dangerous shell commands via allowlist/denylist policies and restrict filesystem writes to the workspace boundary. | MUST | Security Policy (Cross-cutting) |
| **FR-024** | Redact secrets such as API keys and bearer tokens from all agent outputs, verification logs, and audit events. | MUST | Logging & Reporting |
| **FR-025** | Provide CLI commands: `flowpilot init`, `validate`, `plan`, `run`, `status`, `approve`, `pause`, `resume`, `stop`, `verify`, and `report`. | MUST | CLI Interface |
| **FR-026** | Export run history, token usage, duration, and pass/fail metrics as Markdown or JSON reports (`flowpilot report`). | SHOULD | Logging & Reporting |

---

## Acceptance Criteria

- All 26 functional requirements (`FR-001` through `FR-026`) are mapped to the 16 Java modules and Phase 01–10 tasks in the [Requirements Traceability Matrix](05-TRACEABILITY-MATRIX.md).

---

## Related Documents

- [Non-Functional Requirements](02-NON-FUNCTIONAL-REQUIREMENTS.md)
- [User Stories](03-USER-STORIES.md)
- [Use Cases](04-USE-CASES.md)
- [Component Architecture](../02-architecture/02-COMPONENT-ARCHITECTURE.md)
