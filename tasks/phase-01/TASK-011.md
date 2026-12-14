---
id: TASK-011
title: Maven Multi-Module Project Setup
phase: PHASE-01
priority: HIGH
status: COMPLETED
dependencies: ["TASK-004"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Initialize the Java 21 LTS Maven multi-module build (`pom.xml` parent and 7 module POMs) according to `DOC-201` and `ADR-001`.

# Scope
Parent `pom.xml`, Maven wrapper or build config, and empty module directories (`flowpilot-domain`, `flowpilot-persistence`, `flowpilot-workspace`, `flowpilot-prompt`, `flowpilot-engine`, `flowpilot-adapters`, `flowpilot-cli`).

# Instructions
1. Create parent `pom.xml` targeting Java 21 (`<maven.compiler.release>21</maven.compiler.release>`).
2. Configure `<dependencyManagement>` for JUnit 5, AssertJ, Mockito, Jackson YAML/JSON, `sqlite-jdbc`, Picocli, SLF4J, Logback.
3. Create each submodule `pom.xml` enforcing clean acyclic module dependencies.

# Technical Requirements
- GroupId: `dev.flowpilot`, Version: `0.1.0-SNAPSHOT`.
- Enforcer or Checkstyle plugin configured in parent POM.

# Constraints
- `flowpilot-domain` must declare zero third-party runtime dependencies.

# Expected Files
- `pom.xml`
- `flowpilot-domain/pom.xml`
- `flowpilot-persistence/pom.xml`
- `flowpilot-workspace/pom.xml`
- `flowpilot-prompt/pom.xml`
- `flowpilot-engine/pom.xml`
- `flowpilot-adapters/pom.xml`
- `flowpilot-cli/pom.xml`

# Acceptance Criteria
- `mvn -q validate` and `mvn -q test-compile` succeed cleanly across all 7 modules.

# Verification Commands
- `mvn -q validate`
- `mvn -q test-compile`

# Failure Conditions
- Cyclic module dependencies or Java version mismatch below 21.

# Completion Requirements
- All expected POM files exist and Maven build succeeds with exit code `0`.

# Next Task
- `TASK-012`
