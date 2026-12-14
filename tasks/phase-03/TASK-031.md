---
id: TASK-031
title: ProjectConfig YAML Loader and ProjectManager
phase: PHASE-03
priority: HIGH
status: COMPLETED
dependencies: ["TASK-012"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `ProjectManager` in `flowpilot-workspace` to load, validate, and initialize `.flowpilot/project.yaml` configurations.

# Scope
YAML parsing, path traversal checks, and project initialization scaffolding.

# Instructions
1. Create `ProjectConfig` model and Jackson YAML parser.
2. Validate that all configured directories resolve safely inside `workspaceRoot`.
3. Implement `initProject(Path root)` generating default `.flowpilot/project.yaml`.
4. Add unit tests for valid, missing, malformed, and path-escaping configs.

# Technical Requirements
- Cross-platform `java.nio.file.Path` normalization.

# Constraints
- Reject paths escaping workspace root (`../`).

# Expected Files
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/project/ProjectConfig.java`
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/project/ProjectManager.java`
- `flowpilot-workspace/src/test/java/dev/flowpilot/workspace/project/ProjectManagerTest.java`

# Acceptance Criteria
- Valid `.flowpilot/project.yaml` loads cleanly; escaping paths throw `ConfigurationException`.

# Verification Commands
- `mvn -pl flowpilot-workspace test -Dtest=ProjectManagerTest`

# Failure Conditions
- Path traversal allowed or unhandled YAML parsing error.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-032`, `TASK-071`
