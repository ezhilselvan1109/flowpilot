---
id: TASK-103
title: Future Dashboard Read and Control API Contract Stub
phase: PHASE-10
priority: LOW
status: COMPLETED
dependencies: ["TASK-045", "TASK-084"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Define and validate the UI-agnostic `WorkflowDashboardFacade` and OpenAPI/JSON schema contract for the future Dashboard interface (`ADR-012`).

# Scope
Read/control facade DTOs in `flowpilot-engine` and OpenAPI spec in `docs/09-release/` (no web UI implementation).

# Instructions
1. Expose `WorkflowDashboardFacade` with `listRuns()`, `getRunDetails(RunId)`, `getTaskDag(RunId)`, `submitApproval(...)`, `pause(...)`, `resume(...)`.
2. Document OpenAPI 3.1 contract for future REST/WebSocket server (`flowpilot-server`).
3. Add unit tests verifying facade returns redacted, immutable DTO snapshots.

# Technical Requirements
- Zero web framework dependencies (no Spring/Jetty/Netty) added to `flowpilot-engine`.

# Constraints
- Do not build the frontend Dashboard in this task (`ADR-012` scope guard).

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/api/WorkflowDashboardFacade.java`
- `docs/09-release/dashboard-openapi-contract.yaml`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/api/WorkflowDashboardFacadeTest.java`

# Acceptance Criteria
- Facade compiles and passes DTO serialization/redaction tests; OpenAPI YAML is valid.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=WorkflowDashboardFacadeTest`

# Failure Conditions
- Web framework dependency leaked into core engine or unredacted secrets in DTOs.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-104`
