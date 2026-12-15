---
name: project-planning
description: >-
  Use this skill when starting a new software project or major milestone to transform high-level goals and specifications into a structured project overview, architecture plan, phase roadmap, and governance setup.
---

# Project Planning Skill

## 1. Skill Name
`project-planning`

## 2. Description
A reusable Agent Skill that transforms project goals, technology constraints, and specifications into a structured project overview, modular architecture boundaries, ADR index, and dependency-ordered phase roadmap.

## 3. When to Use
- When starting a new software project (`Phase 00` / discovery).
- Before implementing a complex feature or major refactoring that requires clear module boundaries and milestones.

## 4. When Not to Use
- When an actionable task breakdown already exists and only a targeted bug fix is needed (use `task-execution` or `error-recovery`).
- For trivial single-line configuration edits.

## 5. Required Input
- Project vision and problem statement.
- Confirmed technology stack constraints (language, runtime, persistence, interface).
- Existing workspace files or specification documents (if available).

## 6. Execution Procedure
1. Inspect the workspace to discover existing documentation, repository history, and code.
2. Never fabricate missing specification content; record unavailable or ambiguous details explicitly as `UNVERIFIED` or `OPEN QUESTION`.
3. Document Project Overview, Scope (In-Scope / Out-of-Scope), and Confirmed Architecture Decisions.
4. Define system modules and integration boundaries using Mermaid diagrams.
5. Produce a dependency-ordered phase roadmap from `PHASE-00` through release.

## 7. Expected Output
- `00-PROJECT-OVERVIEW.md`
- `01-SOURCE-SPEC-ANALYSIS.md` (with explicit gaps and open questions)
- Phase roadmap and ADR index.

## 8. Validation Rules
- Out-of-scope items must be separated clearly from initial scope.
- Confirmed user decisions must remain unaltered.
- Phase dependencies must be acyclic.

## 9. Failure Handling
- If a referenced source specification file is missing, report the absence explicitly and proceed only with verified inputs.
- If conflicting technology choices exist, document an ADR proposal and flag it for human review.

## 10. Example Usage
```text
Apply the `project-planning` skill to analyze the workspace specs for an e-commerce inventory service in Java 21 and produce the phase roadmap and ADR index.
```
