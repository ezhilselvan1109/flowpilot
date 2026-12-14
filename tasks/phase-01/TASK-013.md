---
id: TASK-013
title: Domain SPI Interfaces for Adapters, Verifiers and Repositories
phase: PHASE-01
priority: HIGH
status: COMPLETED
dependencies: ["TASK-012"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Define all core Service Provider Interfaces (SPI) in `flowpilot-domain` (`AgentAdapter`, `Verifier`, `RunRepository`, `TaskExecutionRepository`, `AuditEventRepository`).

# Scope
Package `dev.flowpilot.domain.spi` in `flowpilot-domain`.

# Instructions
1. Create `AgentAdapter`, `AdapterCapabilities`, `ExecutionRequest`, `ExecutionHandle`, `AgentEventListener`, `HealthStatus` matching `DOC-401`.
2. Create `Verifier` and `CheckResult` SPI interfaces for `VerificationEngine`.
3. Create repository port interfaces for persistence decoupling.

# Technical Requirements
- Pure Java 21 interfaces/records with Javadoc comments.

# Constraints
- No JDBC, Jackson, or Picocli types inside `flowpilot-domain`.

# Expected Files
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/spi/AgentAdapter.java`
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/spi/Verifier.java`
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/spi/RunRepository.java`
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/spi/TaskExecutionRepository.java`

# Acceptance Criteria
- All SPI interfaces compile cleanly and match `DOC-401` and `DOC-202`.

# Verification Commands
- `mvn -pl flowpilot-domain test-compile`

# Failure Conditions
- Vendor-specific types leaked into SPI signatures.

# Completion Requirements
- Clean compile of `flowpilot-domain` with zero warnings.

# Next Task
- `TASK-022`, `TASK-054`, `TASK-071`
