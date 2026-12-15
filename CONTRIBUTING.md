# Contributing Guidelines

**Document ID:** DOC-005  
**Version:** 1.1.0

## Purpose

This document defines contribution standards for FLOWPILOT documentation, workflow definitions, Agent Skills, task specifications, and future Java 21/Maven implementation.

## Scope

These rules apply to `docs/`, `tasks/`, `workflows/`, `skills/`, `.flowpilot/`, `examples/`, and future source and test directories.

## Language Policy

All human-readable content in this repository must be written in English. This includes Markdown documentation, task descriptions, Agent Skill files, YAML comments and descriptions, examples, generated prompts, reports, commit summaries, and contributor guidance.

Keep code identifiers, package names, class names, API names, command names, schema keys, enum values, and protocol fields unchanged. Do not translate executable values or rename identifiers as part of a language conversion.

## Branching Strategy

| Branch | Purpose |
|---|---|
| `main` | Stable, reviewed releases |
| `dev` | Active integration branch |
| `docs/<topic>` | Documentation changes |
| `feat/<task-id>-<slug>` | Feature implementation |
| `fix/<task-id>-<slug>` | Bug fixes |

## Commit Convention

Use Conventional Commits:

```text
<type>(<scope>): <short summary> [TASK-XXX]
```

Allowed types: `docs`, `feat`, `fix`, `refactor`, `test`, `chore`, `ci`, and `build`.

## Definition of Ready

A task is ready when:
- Its objective, scope, technical requirements, constraints, expected files, acceptance criteria, and verification commands are explicit.
- All dependencies are completed and independently verified.
- Required ADRs are accepted or explicitly identified as unresolved.
- The task execution mode and retry policy are defined.

## Definition of Done

A task is done only when:
- Every acceptance criterion passes.
- Every required verification command exits successfully.
- Required tests pass and are not silently skipped.
- Expected artifacts exist and satisfy the task specification.
- Documentation and changelog entries are updated where applicable.
- An independent verification report is recorded.

An agent's statement that a task is complete is not sufficient evidence.

## Documentation Standards

- Write all prose in English.
- Use stable Document IDs and semantic versions where applicable.
- Include purpose, scope, detailed content, related documents, and acceptance criteria where relevant.
- Use Mermaid for architecture, sequence, state-machine, and data-flow diagrams.
- Preserve relative links and validate them after edits.
- Mark unverified external behavior as `UNVERIFIED`; never invent CLI flags, APIs, SDK methods, or UI selectors.

## Task and Workflow Standards

- Keep each task small enough for one focused agent execution.
- Maintain explicit dependencies and detect cycles before a run.
- Keep task metadata machine-readable.
- Do not modify task IDs or workflow schema keys without an explicit migration plan.
- Never skip a failed task silently.

## Security and Execution

- Keep secrets out of source files, SQLite records, prompts, and logs.
- Restrict filesystem operations to the configured workspace unless explicitly authorized.
- Require human approval for destructive or high-risk operations.
- Preserve audit records for approvals, submissions, state transitions, and verification outcomes.

## Related Documents

- [Development Guidelines](docs/06-development/01-DEVELOPMENT-GUIDELINES.md)
- [Coding Standards](docs/06-development/02-CODING-STANDARDS.md)
- [Testing Strategy](docs/07-testing/01-TESTING-STRATEGY.md)
- [Security Architecture](docs/02-architecture/06-SECURITY-ARCHITECTURE.md)
