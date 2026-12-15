---
id: TASK-021
title: SQLite Connection Manager and Schema Migration Runner
phase: PHASE-02
priority: HIGH
status: COMPLETED
dependencies: ["TASK-012"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement SQLite JDBC connection factory with WAL/foreign-key PRAGMAs and versioned SQL migration runner (`V001__initial_schema.sql`) in `flowpilot-persistence`.

# Scope
Connection lifecycle, PRAGMA setup, and SQL schema migration execution.

# Instructions
1. Create `SqliteConnectionManager` enabling `journal_mode=WAL`, `foreign_keys=ON`, `busy_timeout=5000`.
2. Add `V001__initial_schema.sql` matching `DOC-205`.
3. Implement `MigrationRunner` tracking applied versions in `schema_migrations`.
4. Write integration tests against temporary SQLite files.

# Technical Requirements
- Idempotent migration execution (re-running does not fail).

# Constraints
- Never embed credentials or hardcode absolute paths.

# Expected Files
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/sqlite/SqliteConnectionManager.java`
- `flowpilot-persistence/src/main/java/dev/flowpilot/persistence/sqlite/MigrationRunner.java`
- `flowpilot-persistence/src/main/resources/db/migration/V001__initial_schema.sql`
- `flowpilot-persistence/src/test/java/dev/flowpilot/persistence/sqlite/MigrationRunnerTest.java`

# Acceptance Criteria
- All 7 tables and indexes created cleanly; re-running migration is a safe no-op.

# Verification Commands
- `mvn -pl flowpilot-persistence test -Dtest=MigrationRunnerTest`

# Failure Conditions
- Foreign keys disabled or migration fails on clean/existing DB.

# Completion Requirements
- Migration tests pass with exit code `0`.

# Next Task
- `TASK-022`
