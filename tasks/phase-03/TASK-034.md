---
id: TASK-034
title: TaskGraph DAG Builder and Cycle Validator
phase: PHASE-03
priority: HIGH
status: COMPLETED
dependencies: ["TASK-033"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `TaskManager` and `TaskGraph` using Kahn's topological sort to validate task dependencies, detect cycles, and return deterministic execution order.

# Scope
DAG construction, duplicate ID check, missing dependency check, and cycle detection in `flowpilot-workspace`.

# Instructions
1. Load all `tasks/phase-*/*.md` files via `TaskParser`.
2. Detect duplicate `TaskId` and missing dependency IDs.
3. Run topological sort with deterministic tie-breaking (`phase`, then `TaskId`).
4. Report exact cycle path on circular dependency (`DagValidationException`).

# Technical Requirements
- Validate 500+ task graph in `< 200 ms` (`NFR-011`).

# Constraints
- Must be deterministic regardless of filesystem listing order.

# Expected Files
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/task/TaskManager.java`
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/task/TaskGraph.java`
- `flowpilot-workspace/src/test/java/dev/flowpilot/workspace/task/TaskGraphTest.java`

# Acceptance Criteria
- Cycles and missing dependencies throw `DagValidationException`; valid graphs produce deterministic topological order.

# Verification Commands
- `mvn -pl flowpilot-workspace test`

# Failure Conditions
- Non-deterministic ordering or undetected cycle.

# Completion Requirements
- All `flowpilot-workspace` tests pass with exit code `0`.

# Next Task
- `TASK-041`, `TASK-093`
