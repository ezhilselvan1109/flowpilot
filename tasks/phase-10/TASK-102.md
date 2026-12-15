---
id: TASK-102
title: CI/CD Build and Release Automation Pipeline
phase: PHASE-10
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-101"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Create GitHub Actions CI and tag-triggered release workflows running `mvn verify`, generating SHA-256 checksums, and publishing release archives.

# Scope
`.github/workflows/ci.yml` and `.github/workflows/release.yml`.

# Instructions
1. Create `ci.yml` running on PR/push (`dev`, `main`) across Java 21 LTS (Ubuntu & Windows matrix).
2. Create `release.yml` triggered on `v*.*.*` tags building shaded JAR, `skills/` archive, and SHA-256 checksums.
3. Validate YAML syntax cleanly.

# Technical Requirements
- Pin GitHub Action versions securely and use `actions/cache` for Maven repository.

# Constraints
- Never embed secrets or deploy tokens in workflow files.

# Expected Files
- `.github/workflows/ci.yml`
- `.github/workflows/release.yml`

# Acceptance Criteria
- Both workflow YAMLs pass schema/syntax validation and cover build + test + artifact checksums.

# Verification Commands
- `python -c "import pathlib; assert pathlib.Path('.github/workflows/ci.yml').exists() and pathlib.Path('.github/workflows/release.yml').exists()"`

# Failure Conditions
- Missing Windows/Linux matrix coverage or hardcoded credentials.

# Completion Requirements
- Workflow files validated cleanly.

# Next Task
- `TASK-104`
