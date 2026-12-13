# ADR-005: Markdown + YAML Frontmatter Task Documents

**Document ID:** ADR-005  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed)

---

## Purpose and Scope

Define the file format and storage convention for FLOWPILOT task specifications.

## Context

Each task must provide rich human- and AI-readable instructions alongside structured machine-readable metadata (ID, phase, priority, dependencies, execution mode, retries).

## Decision

Represent each task as an individual Markdown file (`tasks/phase-XX/TASK-XXX.md`) containing **YAML frontmatter** (`id`, `title`, `phase`, `priority`, `status`, `dependencies`, `execution_mode`, `max_retries`) followed by standardized Markdown sections (`# Objective`, `# Acceptance Criteria`, `# Verification Commands`, etc.).

## Alternatives

1. **Single Monolithic `tasks.yaml`:** Causes frequent Git merge conflicts and makes long prose instructions awkward to edit.
2. **Database-Only Tasks:** Prevents Git history tracking, code review of task plans, and direct text editing.

## Advantages

- One task per file minimizes merge conflicts and simplifies code review.
- Full task breakdown stays version-controlled alongside code.
- `PromptEngine` can extract structured sections directly when rendering prompts.

## Disadvantages

- Task definitions on disk must remain synchronized with SQLite execution records (handled by `TaskManager` and `ExecutionStateManager`).

## Consequences

- Strict frontmatter and section validation is enforced at load time.

## Related Documents

- [Task Template](../../../.flowpilot/templates/task-template.md)
- [Task Lifecycle Specification](../../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
