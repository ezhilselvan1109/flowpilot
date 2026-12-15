---
id: TASK-015
title: Picocli CLI Entry Skeleton and Exit Code Standards
phase: PHASE-01
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-011", "TASK-014"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Create the `flowpilot-cli` Picocli root command (`FlowpilotCli`) with `--version`, `--help`, and standardized exit codes.

# Scope
Bootstrap entrypoint and help/version subcommand wiring only.

# Instructions
1. Create `FlowpilotCli` annotated with Picocli `@Command(name = "flowpilot", mixinStandardHelpOptions = true)`.
2. Define `ExitCode` constants (`0` OK, `1` FAILURE, `2` CONFIG_ERROR, `3` PAUSED_FOR_INPUT).
3. Write unit tests verifying `--help` and `--version` exit with `0`.

# Technical Requirements
- Picocli `CommandLine.execute(args)` entry pattern.

# Constraints
- No business logic inside CLI classes (`ADR-012`).

# Expected Files
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/FlowpilotCli.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/ExitCode.java`
- `flowpilot-cli/src/test/java/dev/flowpilot/cli/FlowpilotCliTest.java`

# Acceptance Criteria
- `mvn -pl flowpilot-cli test` passes.

# Verification Commands
- `mvn -pl flowpilot-cli test`

# Failure Conditions
- CLI throws unhandled exception on `--help` or invalid args.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-081`
