# பணியோட்ட வரையறைகள் (Workflow Definitions)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Workflow YAML Schema & Validation Rules  
**ஆவண எண் (Document ID):** DOC-310  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

`workflows/` கோப்புறையில் உள்ள நான்கு நிலையான workflow வரையறைகளின் (`sequential.yaml`, `manual.yaml`, `automatic.yaml`, `hybrid.yaml`) அமைப்பு மற்றும் validation விதிகளை விளக்குவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

FLOWPILOT-இன் `WorkflowParser` மற்றும் `WorkflowEngine`-க்குப் பொருந்தும்.

---

## கட்டாயப் புலங்கள் (Mandatory Workflow Fields)

ஒவ்வொரு workflow YAML கோப்பிலும் கீழ்க்காணும் 9 பிரிவுகள் இருக்க வேண்டும்:
1. `workflow_id`
2. `workflow_name`
3. `execution_strategy`
4. `approval_policy`
5. `retry_policy`
6. `timeout_policy`
7. `task_dependencies` (task source & DAG rules)
8. `completion_conditions`
9. `failure_handling`

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Workflow Engine விவரக்குறிப்பு](../docs/03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [ADR-004: YAML Workflow Definitions](../docs/02-architecture/ADR/ADR-004-yaml-workflow-definitions.md)
