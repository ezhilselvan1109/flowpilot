# ADR-004: YAML Workflow Definitions

**Document ID:** ADR-004  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed)

---

## Purpose and Scope

Select the configuration format for defining workflow execution strategies, approval policies, retry rules, timeouts, and completion gates.

## Context

Workflow definitions must be version-controlled in Git, easy for developers to read and edit, and machine-validated prior to execution.

## Decision

Store workflow definitions (`workflows/*.yaml` and `.flowpilot/workflow.yaml`) in **YAML**, parsed via Jackson `jackson-dataformat-yaml` and validated by `WorkflowValidator`.

## Alternatives

1. **JSON Only:** Does not support inline comments and is harder to maintain by hand for multi-section configs.
2. **Java/Groovy DSL:** Introduces compilation and code-execution security risks.

## Advantages

- Supports comments, clean readability, and aligns naturally with developer tooling conventions.

## Disadvantages

- Sensitive to indentation errors (mitigated via strict `flowpilot validate` checks).

## Consequences

- All workflow YAML files must undergo schema and reference validation before any run begins.

## Related Documents

- [Workflow Engine Specification](../../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Workflows README](../../../workflows/README.md)
