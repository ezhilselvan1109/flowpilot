---
id: TASK-012
title: Core Domain Models and Exception Hierarchy
phase: PHASE-01
priority: HIGH
status: COMPLETED
dependencies: ["TASK-011"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement immutable Java 21 domain records, enums, sealed outcome types, and domain exception classes inside `flowpilot-domain`.

# Scope
Package `dev.flowpilot.domain.model` and `dev.flowpilot.domain.exception` plus unit tests.

# Instructions
1. Implement `ExecutionMode`, `TaskStatus`, `Priority`, `TaskId`, `RunId`, `TaskDefinition`, `RenderedPrompt`, `AgentOutcome` (sealed), `VerificationReport`.
2. Implement `FlowpilotException` base unchecked exception and specific subtypes.
3. Write JUnit 5 tests validating compact constructor invariants and immutability.

# Technical Requirements
- Java 21 `record` and `sealed interface` types matching `DOC-203`.
- Null-safe validation in record constructors.

# Constraints
- Zero third-party runtime dependencies in `flowpilot-domain`.

# Expected Files
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/model/TaskStatus.java`
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/model/TaskDefinition.java`
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/model/AgentOutcome.java`
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/exception/FlowpilotException.java`
- `flowpilot-domain/src/test/java/dev/flowpilot/domain/model/DomainModelsTest.java`

# Acceptance Criteria
- Invalid `TaskId` or negative `maxRetries` throws `IllegalArgumentException`.
- All domain tests pass.

# Verification Commands
- `mvn -pl flowpilot-domain test`

# Failure Conditions
- External dependencies added to `flowpilot-domain` or failing unit tests.

# Completion Requirements
- `mvn -pl flowpilot-domain test` exits with `0`.

# Next Task
- `TASK-013`, `TASK-014`, `TASK-021`, `TASK-031`, `TASK-033`
