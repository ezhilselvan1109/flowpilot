---
id: TASK-072
title: CommandVerifier and Composite VerificationEngine
phase: PHASE-07
priority: CRITICAL
status: COMPLETED
dependencies: ["TASK-071", "TASK-042"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `CommandVerifier` and `DefaultVerificationEngine` to independently execute `# Verification Commands` with timeout and security checks before allowing `COMPLETED`.

# Scope
Command execution, exit code validation, output capture/redaction, and composite `VerificationReport` assembly.

# Instructions
1. Execute each command in `TaskDefinition.verificationCommands()` in `workspaceRoot` with `verification_timeout_seconds`.
2. Enforce `SecurityPolicyEnforcer` denylist/allowlist before running any command.
3. Capture redacted stdout/stderr and aggregate all `CheckResult` items into `VerificationReport`.
4. Integrate `VerificationEngine` into `WorkflowEngine` `VERIFYING` state.

# Technical Requirements
- `VerificationReport.passed()` is `true` only if ALL checks pass with exit code `0`.

# Constraints
- Must never execute denylisted commands.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/verification/CommandVerifier.java`
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/verification/DefaultVerificationEngine.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/verification/DefaultVerificationEngineTest.java`

# Acceptance Criteria
- Non-zero exit code or timeout produces `VerificationReport(passed = false)` and blocks `COMPLETED`.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=DefaultVerificationEngineTest`

# Failure Conditions
- Task marked `COMPLETED` when verification command returns non-zero exit code.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-073`, `TASK-083`
