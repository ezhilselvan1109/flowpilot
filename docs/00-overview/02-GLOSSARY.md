# Glossary

**Document ID:** DOC-003  
**Version:** 1.1.0

## Purpose

Define consistent meanings for the technical terms used throughout FLOWPILOT documentation, task definitions, workflows, and Agent Skills.

## Key Terms

| Term | Definition |
|---|---|
| Agent Adapter | A provider-specific implementation that connects the FLOWPILOT core to an AI coding agent. |
| Agent Skill | A reusable set of agent instructions and procedures, conventionally stored in a `SKILL.md` file. |
| Acceptance Criteria | Measurable conditions that must be satisfied before a task can pass verification. |
| Checkpoint | A persisted snapshot of workflow and task execution state used for recovery. |
| Dependency DAG | A directed acyclic graph representing prerequisite relationships between tasks. |
| Execution Mode | A policy determining whether task submission requires human approval. |
| Hybrid Mode | A policy that automatically executes eligible tasks and gates configured high-risk tasks for approval. |
| Idempotency Key | A stable key used to prevent the same execution attempt from being submitted more than once. |
| Independent Verification | Checks performed separately from the agent's completion claim. |
| Prompt Context | Task details, project rules, prior results, and relevant failure information supplied to prompt generation. |
| Task | A bounded unit of work described by a machine-readable Markdown document. |
| Workflow | A configuration describing task ordering, approvals, retries, timeouts, and completion behavior. |
| Workflow Run | A persisted execution instance of a workflow. |

## State Terms

| State | Meaning |
|---|---|
| `PENDING` | Registered but prerequisites are not complete. |
| `READY` | All prerequisites are satisfied and the task can be considered for execution. |
| `WAITING_FOR_APPROVAL` | Human approval is required before submission. |
| `SUBMITTED` | The request has been durably recorded and submitted to an adapter. |
| `RUNNING` | The agent is actively processing the task. |
| `VERIFYING` | Independent checks are being executed. |
| `COMPLETED` | All required verification checks passed. |
| `FAILED` | The attempt failed or verification did not pass. |
| `RETRYING` | A retry is scheduled or being prepared. |
| `PAUSED_FOR_INTERVENTION` | Execution requires human investigation or repair. |
| `PAUSED` | The workflow was paused by an operator. |
| `STOPPED` | The workflow was explicitly stopped. |
| `SKIPPED` | The task was skipped by an explicit, validated condition. |

## Related Documents

- [Task Lifecycle Specification](../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
- [Workflow Engine Specification](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
