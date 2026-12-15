# Workflow Definitions

**Document ID:** DOC-310  
**Version:** 1.1.0

## Purpose

Describe the standard workflow configurations and the common validation requirements used by the FLOWPILOT workflow parser and engine.

## Workflow Files

| File | Behavior |
|---|---|
| `sequential.yaml` | Strict one-at-a-time execution in validated dependency order. |
| `manual.yaml` | Requires explicit human approval before every task submission. |
| `automatic.yaml` | Automatically submits eligible tasks after dependencies and verification gates pass. |
| `hybrid.yaml` | Uses task metadata and policy rules to determine which tasks require approval. |

## Required Workflow Sections

Each workflow definition must provide:
1. `workflow_id`
2. `workflow_name`
3. `execution_strategy`
4. `approval_policy`
5. `retry_policy`
6. `timeout_policy`
7. `task_dependencies`
8. `completion_conditions`
9. `failure_handling`

## Validation Requirements

- Parse YAML using a standards-compliant parser.
- Reject missing required sections and invalid enum values.
- Validate all task references.
- Detect missing dependencies and circular dependencies before starting a run.
- Require explicit policy for retries, timeouts, approval, and failures.
- Do not treat task completion claims as verification evidence.

## Related Documents

- [Workflow Engine Specification](../docs/03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [ADR-004: YAML Workflow Definitions](../docs/02-architecture/ADR/ADR-004-yaml-workflow-definitions.md)
