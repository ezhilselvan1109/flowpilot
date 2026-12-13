---
name: task-planning
description: >-
  Use this skill to decompose requirements, architecture modules, and implementation phases into small, dependency-aware, testable Markdown task files with YAML frontmatter.
---

# Task Breakdown Skill

## 1. Skill Name
`task-planning`

## 2. Description
A reusable Agent Skill that decomposes project requirements and architecture specifications into small, dependency-aware, testable `TASK-XXX.md` execution units suitable for focused AI agent runs.

## 3. When to Use
- After the phase roadmap and architecture are established, to generate actionable task files (`tasks/phase-XX/*.md`).
- When an oversized task needs to be split into smaller, independently verifiable steps.

## 4. When Not to Use
- Do not over-fragment an already focused, single-outcome task.

## 5. Required Input
- Functional/Non-functional requirements and component architecture.
- Task template (`.flowpilot/templates/task-template.md`).
- Phase breakdown and dependency ordering rules.

## 6. Execution Procedure
1. Split each module and milestone into discrete, single-outcome delivery tasks.
2. Populate YAML frontmatter (`id`, `title`, `phase`, `priority`, `status`, `dependencies`, `execution_mode`, `max_retries`).
3. Fill all 11 standard Markdown sections (`Objective`, `Scope`, `Instructions`, `Technical Requirements`, `Constraints`, `Expected Files`, `Acceptance Criteria`, `Verification Commands`, `Failure Conditions`, `Completion Requirements`, `Next Task`) in clear English.
4. Validate that all `dependencies` reference valid task IDs and the resulting graph is a cycle-free DAG.

## 7. Expected Output
- `tasks/phase-XX/TASK-XXX.md` files forming a valid, topologically sortable DAG.

## 8. Validation Rules
- Every task must specify concrete `Expected Files` and executable `Verification Commands`.
- Zero circular dependencies or missing dependency IDs.
- Every `id` must be unique across the repository.

## 9. Failure Handling
- If a circular dependency is discovered, extract the shared interface/abstraction into an earlier prerequisite task to break the cycle.

## 10. Example Usage
```text
Apply the `task-planning` skill to break Phase 02 Persistence Layer into actionable TASK-021 through TASK-024 markdown files.
```
