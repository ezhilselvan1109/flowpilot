---
name: final-review
description: >-
  Use this skill at the end of a phase or project release to audit completeness, architectural consistency, traceability, test results, security hygiene, and documentation synchronization.
---

# Final Review Skill

## 1. Skill Name
`final-review`

## 2. Description
ஒரு Phase அல்லது முழுத் திட்டம் முடிந்தபின், அனைத்துத் தேவைகள், கட்டிடக்கலை எல்லைகள், சோதனை முடிவுகள், பாதுகாப்பு மற்றும் ஆவண ஒருமைப்பாட்டை இறுதியாகத் தணிக்கை செய்யும் Agent Skill.

## 3. When to Use
- ஒரு Phase-இன் அனைத்துப் பணிகளும் `COMPLETED` ஆன பிறகு.
- Release candidate (`v1.0.0`) அல்லது Phase 00 governance sign-off-க்கு முன்.

## 4. When Not to Use
- இடைநிலை single-task சரிபார்ப்புக்கு (`task-verification` பயன்படுத்தவும்).

## 5. Required Input
- Project directory (`docs/`, `tasks/`, `workflows/`, `skills/`, `src/`).
- Requirements Traceability Matrix மற்றும் Phase checklist.

## 6. Execution Procedure
1. திட்டமிடப்பட்ட அனைத்துக் கோப்புகளும் உருவாக்கப்பட்டு meaningful content கொண்டுள்ளனவா எனச் சரிபார்க்கவும்.
2. Cross-document references மற்றும் relative Markdown links உடையவில்லை என்பதைச் சரிபார்க்கவும்.
3. Workflow YAML files மற்றும் Task DAG-இல் syntax errors, missing dependencies, circular dependencies இல்லை என்பதைச் சரிபார்க்கவும்.
4. Security hygiene (no hardcoded secrets, no scope/phase violations) உறுதிப்படுத்தவும்.
5. கிடைத்த உண்மையான சோதனை/சரிபார்ப்பு முடிவுகளின் அடிப்படையில் மட்டும் Final Completion Report உருவாக்கவும்.

## 7. Expected Output
- Comprehensive Validation & Completion Report listing verified checks, pass/fail counts, open questions, and recommended next phase.

## 8. Validation Rules
- Never fabricate test results or claim checks ran if they were not executed.
- All gaps and unresolved technical items must be explicitly surfaced.

## 9. Failure Handling
- ஏதேனும் முக்கியக் கோப்பு காணவில்லை, broken link உள்ளது, அல்லது DAG cycle கண்டறியப்பட்டால் sign-off நிறுத்தி சரிசெய்யவும்.

## 10. Example Usage
```text
Apply the `final-review` skill to validate all Phase 00 documentation, task DAGs, workflow YAMLs, and skills before generating PHASE-00-COMPLETION-REPORT.md.
```
