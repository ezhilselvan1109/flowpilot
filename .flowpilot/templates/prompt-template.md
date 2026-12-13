# FLOWPILOT TASK EXECUTION PROMPT

## 1. Execution Identity
- **Run ID:** `{{run_id}}`
- **Task ID:** `{{task_id}}`
- **Attempt:** `{{attempt_number}}` of `{{max_attempts}}`
- **Workspace Root:** `{{workspace_root}}`

## 2. Objective & Scope
{{task_objective}}

### Scope
{{task_scope}}

## 3. Step-by-Step Instructions
{{task_instructions}}

## 4. Technical Requirements & Constraints
{{task_technical_requirements}}

### Constraints
{{task_constraints}}

## 5. Active Project Rules
{{active_rules}}

## 6. Previous Context & Failure Logs (If Retry)
{{prior_context_and_failures}}

## 7. Expected Files & Verification Commands
### Expected Files
{{expected_files}}

### Verification Commands
{{verification_commands}}

## 8. Mandatory Output Contract
பணியை முடித்த பிறகு:
1. உருவாக்கிய/மாற்றிய கோப்புகளின் துல்லியமான பட்டியலைத் தரவும்.
2. இயக்கிய verification commands மற்றும் அவற்றின் முடிவுகளைப் பகிரவும்.
3. ஏதேனும் சரிபார்க்கப்படாத பகுதிகள் இருந்தால் வெளிப்படையாகக் குறிப்பிடவும்.
(குறிப்பு: `VerificationEngine` சுயாதீனமாகச் சரிபார்த்த பின்பே இப் பணி `COMPLETED` ஆகும்.)
