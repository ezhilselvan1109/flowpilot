# FLOWPILOT TASK EXECUTION PROMPT

## 1. Execution Identity
- **Run ID:** `{{run_id}}`
- **Task ID:** `{{task_id}}`
- **Attempt:** `{{attempt_number}}` of `{{max_attempts}}`
- **Workspace Root:** `{{workspace_root}}`

## 2. Objective and Scope
{{task_objective}}

### Scope
{{task_scope}}

## 3. Step-by-Step Instructions
{{task_instructions}}

## 4. Technical Requirements and Constraints
{{task_technical_requirements}}

### Constraints
{{task_constraints}}

## 5. Active Project Rules
{{active_rules}}

## 6. Previous Context and Failure Logs (If Retrying)
{{prior_context_and_failures}}

## 7. Expected Files and Verification Commands
### Expected Files
{{expected_files}}

### Verification Commands
{{verification_commands}}

## 8. Mandatory Output Contract

After completing the task:
1. List every created or modified file using its exact relative path.
2. List each verification command executed and its result.
3. Explicitly report any unverified areas, limitations, or blocked work.
4. Do not claim completion if any required acceptance criterion is unmet.

The independent FLOWPILOT Verification Engine determines whether the task can be marked `COMPLETED`.
