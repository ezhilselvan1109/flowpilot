---
id: TASK-101
title: Shaded Executable JAR and OS Launcher Wrappers
phase: PHASE-10
priority: HIGH
status: COMPLETED
dependencies: ["TASK-091", "TASK-092"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Configure Maven Shade / assembly packaging for `flowpilot-cli` to produce an executable JAR plus `flowpilot` (POSIX) and `flowpilot.cmd` (Windows) launcher scripts.

# Scope
Packaging configuration and smoke execution of packaged artifact (`DOC-901`).

# Instructions
1. Configure `maven-shade-plugin` in `flowpilot-cli/pom.xml` with `Main-Class: dev.flowpilot.cli.FlowpilotCli` and service resource transformer.
2. Add `bin/flowpilot` and `bin/flowpilot.cmd` wrapper scripts.
3. Verify `java -jar flowpilot-cli/target/flowpilot-cli-*.jar --version` and `--help`.

# Technical Requirements
- Ensure SQLite JDBC native binaries extract cleanly from shaded JAR across Windows/Linux/macOS.

# Constraints
- Keep shaded JAR clean of duplicate signature files (`META-INF/*.SF`).

# Expected Files
- `flowpilot-cli/pom.xml`
- `bin/flowpilot`
- `bin/flowpilot.cmd`

# Acceptance Criteria
- Shaded JAR executes `--version` and `validate` cleanly outside Maven.

# Verification Commands
- `mvn -q package -DskipTests=false`
- `java -jar flowpilot-cli/target/flowpilot-cli-0.1.0-SNAPSHOT.jar --help`

# Failure Conditions
- `NoClassDefFoundError` or missing SQLite native driver at runtime.

# Completion Requirements
- Package build and JAR smoke test exit with code `0`.

# Next Task
- `TASK-102`
