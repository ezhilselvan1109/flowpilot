---
id: TASK-062
title: AntigravityCliAdapter Implementation
phase: PHASE-06
priority: HIGH
status: COMPLETED
dependencies: ["TASK-061"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `AntigravityCliAdapter` in `flowpilot-adapters` executing `agy` headless subprocesses, streaming NDJSON events, and supporting cancellation/timeout.

# Scope
Subprocess invocation, stream-json parser, process-tree cancellation, and stub-script unit/integration tests.

# Instructions
1. Implement `AntigravityCliAdapter` following verified `TASK-061` flags and NDJSON schema.
2. Read `stdout` and `stderr` concurrently using Java 21 virtual threads to prevent pipe deadlocks.
3. Implement `cancel(ExecutionHandle)` terminating child process tree cleanly.
4. Test with deterministic fake CLI script fixtures (Windows `.cmd` / POSIX `.sh` or Java test harness).

# Technical Requirements
- Avoid Windows 32KB command-line length overflow by passing long prompts via stdin or temp prompt file as verified in `TASK-061`.

# Constraints
- Apply `SecretRedactor` to captured stderr/diagnostics.

# Expected Files
- `flowpilot-adapters/src/main/java/dev/flowpilot/adapters/antigravity/cli/AntigravityCliAdapter.java`
- `flowpilot-adapters/src/main/java/dev/flowpilot/adapters/antigravity/cli/StreamJsonParser.java`
- `flowpilot-adapters/src/test/java/dev/flowpilot/adapters/antigravity/cli/AntigravityCliAdapterTest.java`

# Acceptance Criteria
- Streaming, completion, error exit code, and cancellation tests pass without live API calls.

# Verification Commands
- `mvn -pl flowpilot-adapters test -Dtest=AntigravityCliAdapterTest`

# Failure Conditions
- Pipe deadlock on large output or orphaned OS child process on cancel.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-091`
