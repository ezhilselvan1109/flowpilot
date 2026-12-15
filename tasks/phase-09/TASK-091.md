---
id: TASK-091
title: Reusable AgentAdapter Contract Test Suite
phase: PHASE-09
priority: HIGH
status: COMPLETED
dependencies: ["TASK-055", "TASK-062", "TASK-063"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Create an abstract `AgentAdapterContractTest` suite verifying uniform behavior across `MockAgentAdapter`, `AntigravityCliAdapter` (stub), and `PythonSdkBridgeAdapter` (mock worker).

# Scope
Cross-adapter behavioral compliance testing (`NFR-004`, `DOC-701`).

# Instructions
1. Define shared contract assertions: health check, non-null capabilities, streaming callbacks, error reporting, timeout cancellation.
2. Execute contract tests against all adapter implementations.
3. Ensure `AntigravityIdeUiAdapter` verifies `experimental == true` contract.

# Technical Requirements
- JUnit 5 `@TestInstance` or abstract base test class in `flowpilot-adapters`.

# Constraints
- Must run 100% offline in CI without live API credentials.

# Expected Files
- `flowpilot-adapters/src/test/java/dev/flowpilot/adapters/contract/AgentAdapterContractTest.java`

# Acceptance Criteria
- All adapter implementations pass the shared contract test suite.

# Verification Commands
- `mvn -pl flowpilot-adapters test`

# Failure Conditions
- Behavioral inconsistency across adapters on cancellation or health checks.

# Completion Requirements
- All `flowpilot-adapters` tests pass with exit code `0`.

# Next Task
- `TASK-101`
