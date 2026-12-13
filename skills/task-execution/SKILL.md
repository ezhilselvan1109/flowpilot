---
name: task-execution
description: >-
  Use this skill when executing a single focused task within defined scope boundaries, producing only the expected files and running self-checks before handing off to independent verification.
---

# Task Execution Skill

## 1. Skill Name
`task-execution`

## 2. Description
கொடுக்கப்பட்ட ஒரு பணியின் Scope மற்றும் Constraints எல்லைக்குள் நின்று, தேவையான மாற்றங்களை மட்டும் துல்லியமாகச் செயல்படுத்தி self-check உடன் ஒப்படைக்கும் Agent Skill.

## 3. When to Use
- `SUBMITTED` / `RUNNING` நிலையில் ஒரு specific `TASK-XXX` செயல்படுத்தப்படும்போது.

## 4. When Not to Use
- பல கட்டங்களை ஒரே நேரத்தில் தாவவோ, வரம்பிற்கு அப்பாற்பட்ட files-ஐத் திருத்தவோ பயன்படுத்தக் கூடாது.

## 5. Required Input
- Rendered execution prompt (`Objective`, `Scope`, `Technical Requirements`, `Constraints`, `Expected Files`, `Verification Commands`).
- Workspace root path.

## 6. Execution Procedure
1. Task constraints மற்றும் active rules-ஐ முதலில் படிக்கவும் (எ.கா: Phase 00 எனில் code எழுதக் கூடாது).
2. தொடர்புடைய existing files-களை மட்டும் படித்து context புரிந்துகொள்ளவும்.
3. Expected files-களை clean, modular, documented தரத்தில் உருவாக்கவும்/திருத்தவும்.
4. Verification commands-களை இயக்கி அனைத்து checks-களும் exit code `0` தருவதை உறுதிசெய்யவும்.
5. மாற்றப்பட்ட கோப்புகள், இயக்கிய கட்டளைகள் மற்றும் அறியப்பட்ட வரம்புகளைத் துல்லியமாக அறிக்கை செய்யவும்.

## 7. Expected Output
- Updated workspace artifacts matching `Expected Files` + honest execution summary.

## 8. Validation Rules
- No edits outside project workspace root.
- Do not report unexecuted commands as passing.
- Do not modify unrelated existing code unless required by dependencies.

## 9. Failure Handling
- Ambiguous requirement அல்லது missing dependency கண்டறியப்பட்டால் யூகிக்காமல் blocker-ஐ வெளிப்படையாகத் தெரிவிக்கவும்.

## 10. Example Usage
```text
Apply the `task-execution` skill to complete TASK-033 (Markdown TaskParser + YAML frontmatter validation) within flowpilot-workspace.
```
