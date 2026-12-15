---
id: TASK-081
title: CLI Commands for init, validate, plan and status
phase: PHASE-08
priority: HIGH
status: COMPLETED
dependencies: ["TASK-015", "TASK-041"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `flowpilot init`, `flowpilot validate`, `flowpilot plan`, and `flowpilot status` subcommands in `flowpilot-cli`.

# Scope
Read-only/setup CLI commands wired to `ProjectManager`, `TaskManager`, `WorkflowParser`, and `RunRepository`.

# Instructions
1. `init`: scaffold `.flowpilot/` directory, default config, rules, and templates.
2. `validate`: validate `project.yaml`, `workflows/*.yaml`, and Task DAG; print clear errors and exit code `2` on failure.
3. `plan`: display topological task execution order and approval gates for a selected workflow.
4. `status`: query SQLite for latest or specified `runId` and print task-by-task state table (`--json` supported).

# Technical Requirements
- Fast startup and clean tabular / JSON output (`NFR-001`).

# Constraints
- Delegate all logic to core services; keep CLI classes thin (`ADR-012`).

# Expected Files
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/InitCommand.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/ValidateCommand.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/PlanCommand.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/StatusCommand.java`
- `flowpilot-cli/src/test/java/dev/flowpilot/cli/commands/WorkspaceCliCommandsTest.java`

# Acceptance Criteria
- All 4 subcommands pass Picocli integration tests with valid and invalid workspace fixtures.

# Verification Commands
- `mvn -pl flowpilot-cli test -Dtest=WorkspaceCliCommandsTest`

# Failure Conditions
- Missing error exit code `2` on invalid DAG or missing config.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-082`, `TASK-084`
