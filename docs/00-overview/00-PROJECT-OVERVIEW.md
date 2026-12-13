# Project Overview, Problem Statement, Goals, and Scope

**Document ID:** DOC-001  
**Version:** 1.1.0

## Purpose

This document defines the FLOWPILOT vision, the problems it addresses, its objectives, scope, and non-goals across the planned development lifecycle.

## Project Vision

FLOWPILOT (Sequential AI Task Orchestration Framework) enables developers to define a complete software delivery process using project specifications, architecture documents, Markdown task files, and workflow definitions. FLOWPILOT resolves the task dependency graph, builds prompts from task context and project rules, submits prompts to AI coding agents, verifies the resulting artifacts independently, and advances to the next eligible task.

The developer should not need to manually prepare and submit every subsequent prompt.

## Problem Statement

AI-assisted software development often requires repeated manual work:
- Collecting project context for each task.
- Writing and submitting prompts one at a time.
- Tracking whether an agent is still running.
- Verifying generated files and test results.
- Preparing recovery prompts after failures.
- Reconstructing execution state after a crash or context loss.

These activities make long-running, multi-step projects difficult to operate consistently.

## Goals

1. Define project requirements and constraints in version-controlled documents.
2. Represent implementation work as small, dependency-aware tasks.
3. Generate deterministic prompts from task metadata, project rules, and relevant prior context.
4. Support multiple AI coding-agent providers through an adapter abstraction.
5. Support manual, automatic, and hybrid execution policies.
6. Independently verify task outputs before marking tasks complete.
7. Support bounded retries, pause/resume, checkpoint recovery, and idempotent submission.
8. Provide traceability from requirements to tasks, implementation, and verification evidence.
9. Keep the core framework reusable across software projects.

## Non-Goals for the Initial Release

- Building a general-purpose AI model or hosting model inference.
- Replacing the underlying AI coding agent or IDE.
- Guaranteeing that every IDE offers a stable external automation API.
- Providing a multi-tenant hosted orchestration service.
- Building the future dashboard before the CLI and orchestration core are stable.

## Scope

The product consists of:
- A reusable Java framework.
- A CLI as the primary user interface.
- Markdown task and project-document conventions.
- YAML/JSON workflow configuration.
- Reusable Agent Skills.
- Pluggable agent adapters.
- SQLite-backed execution state and audit history.
- Independent verification and recovery capabilities.

## Core Operating Model

```mermaid
flowchart TD
    A["Project Specifications"] --> B["Document and Task Discovery"]
    B --> C["Dependency Graph Validation"]
    C --> D["Select Next Eligible Task"]
    D --> E["Build Prompt"]
    E --> F{"Approval Policy"}
    F -->|Required| G["Human Review"]
    F -->|Automatic| H["Submit to Agent"]
    G --> H
    H --> I["Monitor Agent Outcome"]
    I --> J["Independent Verification"]
    J -->|Passed| K["Persist COMPLETED"]
    K --> L["Select Next Task"]
    J -->|Failed| M["Retry or Pause for Intervention"]
    M --> D
```

## Success Criteria

- A project can be initialized from documented configuration.
- Invalid task dependencies and cycles are detected before execution.
- The next eligible task is selected deterministically.
- Prompts include the required task context and active rules.
- Manual, automatic, and hybrid modes follow their documented approval policies.
- A task cannot reach `COMPLETED` without independent verification.
- Retries are bounded and failure state is recoverable.
- Previously completed tasks are not submitted again after restart.
- Execution events and verification evidence are auditable.

## Related Documents

- [Functional Requirements](../01-requirements/01-FUNCTIONAL-REQUIREMENTS.md)
- [System Architecture](../02-architecture/01-SYSTEM-ARCHITECTURE.md)
- [Workflow Engine Specification](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
