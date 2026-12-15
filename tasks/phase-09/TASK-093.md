---
id: TASK-093
title: DAG Performance and Token Budget Benchmarks
phase: PHASE-09
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-053", "TASK-034"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Verify `NFR-011` (>= 500 task DAG validation `< 200 ms`) and `PromptEngine` token-budget trimming performance via automated benchmark/performance assertions.

# Scope
Performance regression tests in `flowpilot-workspace` and `flowpilot-prompt`.

# Instructions
1. Generate an in-memory/temp 500-task DAG fixture and assert parse + topological validation completes within SLA.
2. Benchmark `TokenBudgeter` with large rule/log payloads ensuring `P0` preservation and fast execution.
3. Document measured benchmark baseline in `docs/07-testing/01-TESTING-STRATEGY.md` or test report.

# Technical Requirements
- Warm-up iterations before timing measurement to avoid JIT cold-start skew.

# Constraints
- Keep test execution total runtime under 10 seconds.

# Expected Files
- `flowpilot-workspace/src/test/java/dev/flowpilot/workspace/task/TaskGraphPerformanceTest.java`
- `flowpilot-prompt/src/test/java/dev/flowpilot/prompt/budget/TokenBudgeterPerformanceTest.java`

# Acceptance Criteria
- 500-task DAG validates in `< 200 ms` after warm-up.

# Verification Commands
- `mvn -pl flowpilot-workspace,flowpilot-prompt test -Dtest=*PerformanceTest`

# Failure Conditions
- Quadratic O(V^2) regression exceeding 200 ms threshold.

# Completion Requirements
- Performance tests pass with exit code `0`.

# Next Task
- `TASK-104`
