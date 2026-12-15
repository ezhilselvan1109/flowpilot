---
id: TASK-022
title: SQLite Repositories for Runs, Tasks, Attempts, Verifications and Audit
phase: PHASE-02
priority: HIGH
status: COMPLETED
dependencies: ["TASK-013", "TASK-021"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement JDBC repositories in `flowpilot-persistence` fulfilling the repository SPI interfaces defined in `flowpilot-domain`.

# Scope
`SqliteRunRepository`, `SqliteTaskExecutionRepository`, `SqliteAuditEventRepository`, and transaction helper.

# Instructions
1. Implement CRUD and query methods using prepared statements only.
2. Support atomic transaction blocks (`TransactionManager`).
3. Ensure `SecretRedactor` runs before persisting audit/log payloads.
4. Write repository integration tests covering save, update, query, and rollback.

# Technical Requirements
- Strict SQL parameterization (zero string concatenation in SQL).

# Constraints
- Always close `Connection`/`PreparedStatement`/`ResultSet` via `try-with-resources`.

# Expected Files
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/sqlite/SqliteRunRepository.java`
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/sqlite/SqliteTaskExecutionRepository.java`
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/sqlite/SqliteAuditEventRepository.java`
- `flowpilot-persistence/src/test/java/dev/flowpilot/persistence/sqlite/SqliteRepositoriesTest.java`

# Acceptance Criteria
- All repository CRUD and rollback tests pass.

# Verification Commands
- `mvn -pl flowpilot-persistence test -Dtest=SqliteRepositoriesTest`

# Failure Conditions
- Resource leak, SQL injection vector, or transaction rollback failure.

# Completion Requirements
- `mvn -pl flowpilot-persistence test` passes.

# Next Task
- `TASK-023`, `TASK-084`
