---
name: final-review
description: >-
  Use this skill at the end of a phase or project release to audit completeness, architectural consistency, traceability, test results, security hygiene, and documentation synchronization.
---

# Final Review Skill

## 1. Skill Name
`final-review`

## 2. Description
A reusable Agent Skill for performing an end-of-phase or pre-release audit across deliverables, architectural boundaries, requirements traceability, link integrity, security hygiene, and verified test outcomes.

## 3. When to Use
- After all tasks in a phase reach `COMPLETED` (or at the conclusion of `PHASE-00` documentation).
- Before tagging a release candidate (`v1.0.0`).

## 4. When Not to Use
- For single-task verification during active execution (use `task-verification`).

## 5. Required Input
- Project repository (`docs/`, `tasks/`, `workflows/`, `skills/`, `src/`).
- Requirements Traceability Matrix and phase checklist.

## 6. Execution Procedure
1. Confirm all planned deliverables exist and contain complete, non-placeholder content.
2. Validate all relative Markdown links and cross-document references.
3. Validate YAML syntax, task frontmatter schemas, and DAG acyclicity.
4. Audit security hygiene (no hardcoded secrets, English-only documentation compliance, phase constraint compliance).
5. Generate the completion report strictly from observed tool outputs and verified file counts.

## 7. Expected Output
- Comprehensive validation and completion report listing observed counts, verified check results, open questions, and recommended next steps.

## 8. Validation Rules
- Never fabricate test results or claim checks passed unless executed directly.
- Explicitly report all gaps, `UNVERIFIED` dependencies, and unresolved technical questions.

## 9. Failure Handling
- If any required deliverable is missing, a broken link exists, or a DAG cycle is detected, block sign-off until resolved.

## 10. Example Usage
```text
Apply the `final-review` skill to validate all Phase 00 documentation, task DAGs, workflow YAMLs, and skills before generating PHASE-00-COMPLETION-REPORT.md.
```
