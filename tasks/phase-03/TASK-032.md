---
id: TASK-032
title: DocumentManager Rules and Templates Catalog
phase: PHASE-03
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-031"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `DocumentManager` to index project docs, compute SHA-256 checksums, and load active rules and templates.

# Scope
`.flowpilot/rules/*.md`, `.flowpilot/templates/*.md`, and `docs/` indexing in `flowpilot-workspace`.

# Instructions
1. Implement UTF-8 file loading and SHA-256 digest computation.
2. Load active rules listed in `ProjectConfig`.
3. Load prompt/task templates by name with clear error on missing template.
4. Test UTF-8 multilingual text round-trip and checksum consistency.

# Technical Requirements
- Explicit `StandardCharsets.UTF_8` for all file I/O.

# Constraints
- No path access outside `workspaceRoot`.

# Expected Files
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/document/DocumentManager.java`
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/document/DocumentRecord.java`
- `flowpilot-workspace/src/test/java/dev/flowpilot/workspace/document/DocumentManagerTest.java`

# Acceptance Criteria
- Rules and templates load accurately with deterministic SHA-256 hashes.

# Verification Commands
- `mvn -pl flowpilot-workspace test -Dtest=DocumentManagerTest`

# Failure Conditions
- Encoding corruption on UTF-8 text or missing template silently ignored.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-051`
