---
name: task-execution
description: >-
  Use this skill when executing a single focused task within defined scope boundaries, producing only the expected files and running self-checks before handing off to independent verification.
---

# Task Execution Skill

## 1. Skill Name
`task-execution`

## 2. Description
A reusable Agent Skill guiding an AI coding agent to execute one focused task strictly within its declared Scope and Constraints, produce the expected artifacts, and run local self-checks before independent verification.

## 3. When to Use
- Whenever a single `TASK-XXX` is dispatched in `SUBMITTED` / `RUNNING` state.

## 4. When Not to Use
- Never use this skill to skip ahead across multiple phases or modify unrelated project files.

## 5. Required Input
- Rendered execution prompt (`Objective`, `Scope`, `Technical Requirements`, `Constraints`, `Expected Files`, `Verification Commands`).
- Workspace root path.

## 6. Execution Procedure
1. Review task constraints and active workspace rules first (e.g., no `.java` files during a documentation-only phase).
2. Read only the relevant existing files needed for context.
3. Implement or update the expected files cleanly according to coding and documentation standards.
4. Run all verification commands locally and observe exit code `0`.
5. Report exact modified file paths, executed command results, and any unverified areas honestly.

## 7. Expected Output
- Workspace artifacts matching `Expected Files` plus an accurate execution summary.

## 8. Validation Rules
- Do not modify files outside the workspace root.
- Never claim a command passed unless executed after the final edit with exit code `0`.
- Keep changes focused on the assigned task scope.

## 9. Failure Handling
- If ambiguous requirements or missing prerequisites block progress, stop and report the exact blocker rather than guessing.

## 10. Example Usage
```text
Apply the `task-execution` skill to complete TASK-033 (Markdown TaskParser + YAML frontmatter validation) within flowpilot-workspace.
```
