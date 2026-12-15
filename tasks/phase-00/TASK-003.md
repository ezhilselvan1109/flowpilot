---
id: TASK-003
title: Workflows, Reusable Skills and Phase 00-10 Task Breakdown
phase: PHASE-00
priority: HIGH
status: COMPLETED
dependencies: ["TASK-002"]
execution_mode: MANUAL
max_retries: 1
---

# Objective
Create `.flowpilot/` workspace config/rules/templates, 4 workflow YAML definitions, 8 reusable Agent Skills (`SKILL.md`), examples, and actionable task documents for PHASE-00 through PHASE-10.

# Scope
Covers `.flowpilot/`, `workflows/`, `skills/`, `examples/`, and `tasks/phase-00/` through `tasks/phase-10/`.

# Instructions
1. Create `.flowpilot/project.yaml`, `workflow.yaml`, rules, and templates.
2. Create `sequential.yaml`, `manual.yaml`, `automatic.yaml`, and `hybrid.yaml` workflows.
3. Create all 8 `SKILL.md` skills and actionable `TASK-XXX.md` files for all 11 phases.

# Technical Requirements
- Every skill must include all 10 required sections and valid YAML frontmatter.
- Every task must follow the 11-section task template and form a valid acyclic DAG.

# Constraints
- No circular dependencies or missing task dependency IDs.

# Expected Files
- `.flowpilot/project.yaml`
- `workflows/sequential.yaml`
- `workflows/manual.yaml`
- `workflows/automatic.yaml`
- `workflows/hybrid.yaml`
- `skills/project-planning/SKILL.md`

# Acceptance Criteria
- All 4 workflows, 8 skills, and 11 phase task folders populated with meaningful content.

# Verification Commands
- `python -c "import pathlib; assert len(list(pathlib.Path('skills').glob('*/SKILL.md'))) == 8"`

# Failure Conditions
- Missing workflow policies, malformed task frontmatter, or broken DAG references.

# Completion Requirements
- All expected files present and validated.

# Next Task
- `TASK-004`
