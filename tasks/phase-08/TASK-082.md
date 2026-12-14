---
id: TASK-082
title: CLI Execution Commands for run, approve, pause, resume, stop and verify
phase: PHASE-08
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-074", "TASK-081"]
execution_mode: MANUAL
max_retries: 2
---

# Objective
Implement `run`, `approve`, `pause`, `resume`, `stop`, and `verify` CLI subcommands and interactive CLI `ApprovalChannel`.

# Scope
Full workflow execution control commands in `flowpilot-cli`.

# Instructions
1. Implement `CliApprovalChannel` supporting both interactive prompt approval and non-interactive `flowpilot approve --run <id> --task <id>`.
2. Implement `run` (`--workflow`, `--mode`, `--adapter`, `--from-task`), `pause`, `resume` (`--force-claim`), `stop`, and standalone `verify`.
3. Map `PAUSED_FOR_INTERVENTION` / `WAITING_FOR_APPROVAL` to exit code `3`.
4. Add CLI E2E tests using `MockAgentAdapter`.

# Technical Requirements
- Graceful shutdown hook (`Runtime.getRuntime().addShutdownHook`) releasing active lease cleanly on `SIGINT`.

# Constraints
- Respect `--non-interactive` flag so CI runs never block waiting on `stdin`.

# Expected Files
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/RunCommand.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/ApproveCommand.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/commands/ResumeCommand.java`
- `flowpilot-cli/src/main/java/dev/flowpilot/cli/CliApprovalChannel.java`
- `flowpilot-cli/src/test/java/dev/flowpilot/cli/commands/ExecutionCliCommandsTest.java`

# Acceptance Criteria
- Interactive manual, non-interactive automatic, pause/resume, and standalone verify CLI flows pass.

# Verification Commands
- `mvn -pl flowpilot-cli test -Dtest=ExecutionCliCommandsTest`

# Failure Conditions
- Orphaned lease on SIGINT or blocking `stdin` in `--non-interactive` mode.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-092`, `TASK-094`
