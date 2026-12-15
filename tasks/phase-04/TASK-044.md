---
id: TASK-044
title: ApprovalManager for Manual, Automatic and Hybrid Modes
phase: PHASE-04
priority: HIGH
status: COMPLETED
dependencies: ["TASK-042"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `ApprovalManager` and `ApprovalChannel` SPI supporting `MANUAL`, `AUTOMATIC`, and risk-aware `HYBRID` approval policies.

# Scope
Policy evaluation, `WAITING_FOR_APPROVAL` gating, prompt preview/edit, and audit persistence.

# Instructions
1. Evaluate `ApprovalPolicy` (`MANUAL` always asks; `AUTOMATIC` auto-approves; `HYBRID` checks priority/phase/task mode).
2. Transition task to `WAITING_FOR_APPROVAL` and persist `approval_records` upon decision.
3. Support `APPROVE`, `REJECT` (-> `PAUSED_FOR_INTERVENTION`), and `MODIFY_PROMPT`.
4. Write full mode matrix unit tests.

# Technical Requirements
- UI-agnostic `ApprovalChannel` interface so CLI and future Dashboard both work.

# Constraints
- Audit record mandatory even for `AUTO_APPROVED`.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/ApprovalManager.java`
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/workflow/ApprovalChannel.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/workflow/ApprovalManagerTest.java`

# Acceptance Criteria
- All 3 modes (`MANUAL`, `AUTOMATIC`, `HYBRID`) behave per `ADR-008` and `DOC-301` (`ApprovalManager` and `ApprovalChannel` co-located in `dev.flowpilot.engine.workflow` alongside `DefaultWorkflowEngine` and `WorkflowDefinition`).

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=ApprovalManagerTest`

# Failure Conditions
- Critical/Manual task auto-approved in `HYBRID` mode or missing audit log.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-045`
