---
id: TASK-071
title: FileExistsVerifier and Workspace Boundary Verifier
phase: PHASE-07
priority: HIGH
status: COMPLETED
dependencies: ["TASK-013", "TASK-031"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `FileExistsVerifier` and `WorkspaceBoundaryVerifier` in `flowpilot-engine` to independently verify expected output files exist, are non-empty, and stay inside workspace boundaries.

# Scope
File-level verification checks implementing `Verifier` SPI.

# Instructions
1. Verify every path in `TaskDefinition.expectedFiles()` exists, is a regular file, and has size > 0 bytes.
2. Normalize paths and reject any path escaping `workspaceRoot`.
3. Check optional phase constraints (e.g., no `.java` files when phase rule forbids code).
4. Write unit tests covering missing, empty, valid, and escaping file paths.

# Technical Requirements
- Return structured `CheckResult` per expected file.

# Constraints
- Never follow symlinks escaping `workspaceRoot`.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/verification/FileExistsVerifier.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/verification/FileExistsVerifierTest.java`

# Acceptance Criteria
- Missing or 0-byte expected file fails verification cleanly.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=FileExistsVerifierTest`

# Failure Conditions
- Missing file marked passed or path traversal permitted.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-072`
