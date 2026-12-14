---
id: TASK-041
title: Workflow YAML Parser and Reference Validator
phase: PHASE-04
priority: HIGH
status: COMPLETED
dependencies: ["TASK-034"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `WorkflowParser` and `WorkflowValidator` in `flowpilot-engine` to load `workflows/*.yaml` and validate policies and task references.

# Scope
YAML parsing of workflow definitions and cross-validation against `TaskGraph`.

# Instructions
1. Model `WorkflowDefinition`, `ApprovalPolicy`, `RetryPolicy`, `TimeoutPolicy`, `FailureHandlingPolicy`.
2. Parse `sequential.yaml`, `manual.yaml`, `automatic.yaml`, and `hybrid.yaml`.
3. Validate referenced phases/tasks exist in `TaskGraph` and `maxRetries >= 0`.
4. Add unit tests covering all 4 repository workflow files.

# Technical Requirements
- Reject unknown execution modes or missing mandatory sections (`DOC-310`).

# Constraints
- Keep `WorkflowParser` stateless and thread-safe.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/WorkflowDefinition.java`
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/WorkflowParser.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/workflow/WorkflowParserTest.java`

# Acceptance Criteria
- All 4 YAML files under `workflows/` parse and validate without errors.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=WorkflowParserTest`

# Failure Conditions
- Missing reference or malformed YAML silently accepted.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-042`, `TASK-081`
