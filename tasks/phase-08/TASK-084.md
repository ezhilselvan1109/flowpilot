---
id: TASK-084
title: ReportGenerator for Markdown and JSON Run Reports
phase: PHASE-08
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-022", "TASK-081"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `ReportGenerator` and `flowpilot report` CLI command outputting structured Markdown and JSON execution summaries (`FR-026`).

# Scope
Run metrics aggregation (tasks completed/failed/skipped, retry counts, token totals, durations) and file/stdout export.

# Instructions
1. Aggregate run, task attempt, verification, and token usage stats from SQLite repositories.
2. Render clean Markdown report and machine-readable JSON report.
3. Wire `flowpilot report --run <id> --format markdown|json [--out path]`.
4. Add snapshot/format unit tests.

# Technical Requirements
- Redact any error excerpts included in reports.

# Constraints
- Validate `--out` path stays inside workspace or explicit user output path safely.

# Expected Files
- `flowpilot-cli/src/main/java/dev/flowpilot/reporting/ReportGenerator.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/ReportCommand.java`
- `flowpilot-cli/src/test/java/dev/flowpilot/reporting/ReportGeneratorTest.java`

# Acceptance Criteria
- Both Markdown and JSON reports accurately reflect observed run metrics.

# Verification Commands
- `mvn -pl flowpilot-cli test -Dtest=ReportGeneratorTest`

# Failure Conditions
- Incorrect token/retry totals or malformed JSON output.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-094`, `TASK-103`
