---
name: task-planning
description: >-
  Use this skill to decompose requirements, architecture modules, and implementation phases into small, dependency-aware, testable Markdown task files with YAML frontmatter.
---

# Task Breakdown Skill

## 1. Skill Name
`task-planning`

## 2. Description
பெரிய திட்டத் தேவைகள் மற்றும் கட்டிடக்கலை ஆவணங்களை, ஒரு AI agent கவனம் சிதறாமல் செயல்படுத்திச் சரிபார்க்கக்கூடிய சிறிய, dependency-aware `TASK-XXX.md` பணிகளாகப் பிரிக்கும் Agent Skill.

## 3. When to Use
- Phase திட்டம் தயாரான பிறகு செயல்பாட்டுப் பணிகளை (`tasks/phase-XX/*.md`) உருவாக்கும்போது.
- ஒரு பெரிய பணி பல பொறுப்புகளைக் கொண்டிருந்தால் அதைச் சிறிய பணிகளாகப் பிரிக்கும்போது.

## 4. When Not to Use
- ஏற்கனவே தெளிவான single-unit task இருக்கும்போது அதை மீண்டும் தேவையில்லாமல் நுண்ணியத் துண்டுகளாக்கக் கூடாது.

## 5. Required Input
- Functional/Non-functional requirements மற்றும் component architecture.
- Task template (`.flowpilot/templates/task-template.md`).
- Phase breakdown மற்றும் dependency rules.

## 6. Execution Procedure
1. ஒவ்வொரு module மற்றும் milestone-ஐயும் தனித்த delivery units-களாகப் பிரிக்கவும் (1 task = 1 clear outcome).
2. YAML frontmatter-இல் `id`, `title`, `phase`, `priority`, `status`, `dependencies`, `execution_mode`, `max_retries` அமைக்கவும்.
3. Objective, Scope, Instructions, Technical Requirements, Constraints, Expected Files, Acceptance Criteria, Verification Commands, Failure Conditions, Completion Requirements, Next Task ஆகிய 11 பிரிவுகளையும் நிரப்பவும்.
4. அனைத்து `dependencies` ID-களும் செல்லுபடியாகிறதா மற்றும் DAG-இல் circular dependency இல்லையா எனச் சரிபார்க்கவும்.

## 7. Expected Output
- `tasks/phase-XX/TASK-XXX.md` கோப்புகள் மற்றும் சுழற்சியற்ற dependency graph.

## 8. Validation Rules
- Every task must define concrete `Expected Files` and executable `Verification Commands`.
- No circular or dangling `dependencies`.
- Every `id` must be unique across the project.

## 9. Failure Handling
- Circular dependency கண்டறியப்பட்டால் common abstraction/interface task-ஐப் பிரித்து சுழற்சியை உடைக்கவும்.

## 10. Example Usage
```text
Apply the `task-planning` skill to break Phase 02 Persistence Layer into actionable TASK-021 through TASK-024 markdown files.
```
